package com.example.demo.notes.deploy.common;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;

/**
 * 재시도가 전혀 없는 HTTP/1.1 클라이언트 (소켓 직접).
 *
 * 라이브러리 클라이언트는 연결이 닫히면 몰래 한 번 더 보내기도 한다(JDK HttpClient 의 GET).
 * 서버가 실제로 무엇을 돌려줬는지 보려면 이렇게 소켓으로 직접 보내야 한다.
 */
public final class Raw {

    private Raw() {
    }

    /** 결과 · 상태 코드(없으면 0) · 본문 · 걸린 시간(ns). */
    public record Reply(Res res, int status, String body, long nanos, String note) {
    }

    private static final class Eof extends IOException {
        Eof() {
            super("EOF");
        }
    }

    /** 요청마다 새 연결 (Connection: close). */
    public static Reply once(int port, String method, String path, int timeoutMs) {
        long t0 = System.nanoTime();
        try (Socket s = new Socket()) {
            s.setTcpNoDelay(true);
            s.connect(new InetSocketAddress("127.0.0.1", port), timeoutMs);
            s.setSoTimeout(timeoutMs);
            write(s.getOutputStream(), method, path, false);
            return read(s.getInputStream(), t0, new boolean[1]);
        } catch (IOException e) {
            return fail(e, t0);
        }
    }

    /** 포트가 열렸는지만 본다 (connect 성공 여부). */
    public static boolean canConnect(int port, int timeoutMs) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("127.0.0.1", port), timeoutMs);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /** keep-alive 로 다시 쓰는 연결 하나. 실패하면 닫고, 다음 요청 때 새로 연다 (재시도는 안 함). */
    public static final class Conn {
        private final int port;
        private Socket s;

        public Conn(int port) {
            this.port = port;
        }

        public Reply send(String method, String path, int timeoutMs) {
            long t0 = System.nanoTime();
            boolean fresh = s == null;
            try {
                if (s == null) {
                    s = new Socket();
                    s.setTcpNoDelay(true);
                    s.connect(new InetSocketAddress("127.0.0.1", port), timeoutMs);
                }
                s.setSoTimeout(timeoutMs);
                write(s.getOutputStream(), method, path, true);
                boolean[] close = new boolean[1];
                Reply r = read(s.getInputStream(), t0, close);
                if (close[0]) {
                    close();
                }
                return new Reply(r.res, r.status, r.body, r.nanos, fresh ? "새 연결" : "재사용");
            } catch (IOException e) {
                close();
                Reply r = fail(e, t0);
                return new Reply(r.res, r.status, r.body, r.nanos, fresh ? "새 연결" : "재사용");
            }
        }

        public void close() {
            if (s != null) {
                try {
                    s.close();
                } catch (IOException ignored) {
                    // 이미 닫힘
                }
                s = null;
            }
        }
    }

    private static void write(OutputStream out, String method, String path, boolean keepAlive) throws IOException {
        String req = method + " " + path + " HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Length: 0\r\n"
                + "Connection: " + (keepAlive ? "keep-alive" : "close") + "\r\n\r\n";
        out.write(req.getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    private static String line(InputStream in, boolean first) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') {
                break;
            }
            if (c != '\r') {
                b.write(c);
            }
        }
        if (c == -1 && b.size() == 0) {
            // 응답 첫 줄 전에 닫힘 = EOF. 헤더 도중에 닫혀도 같은 것으로 센다(드묾)
            throw new Eof();
        }
        return b.toString(StandardCharsets.US_ASCII);
    }

    private static Reply read(InputStream in, long t0, boolean[] close) throws IOException {
        String statusLine = line(in, true);
        int status = Integer.parseInt(statusLine.split(" ")[1]);
        int len = -1;
        boolean chunked = false;
        String h;
        while (!(h = line(in, false)).isEmpty()) {
            String l = h.toLowerCase();
            if (l.startsWith("content-length:")) {
                len = Integer.parseInt(l.substring(15).trim());
            } else if (l.startsWith("transfer-encoding:") && l.contains("chunked")) {
                chunked = true;
            } else if (l.startsWith("connection:") && l.contains("close")) {
                close[0] = true;
            }
        }
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        if (chunked) {
            while (true) {
                int n = Integer.parseInt(line(in, false).trim(), 16);
                if (n == 0) {
                    line(in, false);
                    break;
                }
                body.write(in.readNBytes(n));
                line(in, false);
            }
        } else if (len > 0) {
            body.write(in.readNBytes(len));
        }
        Res res = status / 100 == 2 ? Res.OK : status == 503 ? Res.S503 : status / 100 == 5 ? Res.S5XX : Res.ERROR;
        return new Reply(res, status, body.toString(StandardCharsets.UTF_8), System.nanoTime() - t0, "");
    }

    private static Reply fail(IOException e, long t0) {
        long dt = System.nanoTime() - t0;
        String m = String.valueOf(e.getMessage());
        Res r;
        if (e instanceof ConnectException) {
            r = Res.REFUSED;
        } else if (e instanceof SocketTimeoutException) {
            r = Res.TIMEOUT;
        } else if (e instanceof Eof) {
            r = Res.EOF;
        } else if (e instanceof SocketException && (m.contains("reset") || m.contains("Broken pipe"))) {
            r = Res.RESET;
        } else {
            r = Res.ERROR;
        }
        return new Reply(r, 0, "", dt, e.getClass().getSimpleName() + ": " + m);
    }
}
