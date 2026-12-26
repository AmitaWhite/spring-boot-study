package com.example.demo.notes.proxy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 일부러 이상하게 끝내는 백엔드. Spring 으로는 "응답 없이 끊기"를 만들기 어려워 소켓으로 직접 짰다.
 *   /close  요청을 다 읽고 아무것도 안 보낸 채 닫는다(FIN)
 *   /reset  요청을 다 읽고 RST 로 끊는다(SO_LINGER 0)
 *   /half   200 과 Content-Length: 100 을 보내고 본문 10바이트만 쓴 뒤 닫는다
 *   /count  요청을 "처리"(카운터 +1)한 뒤 응답 없이 닫는다 — 재시도 장면의 A
 *   /echo   받은 요청 줄 · 헤더를 그대로 본문으로 돌려준다 — 프록시가 무엇을 보냈나
 */
final class RawBackend implements AutoCloseable {

    final int port;
    final ServerSocket server;
    final AtomicInteger count = new AtomicInteger();

    RawBackend(int port) throws IOException {
        this.port = port;
        this.server = new ServerSocket(port, 50, InetAddress.getByName("127.0.0.1"));
        Thread t = new Thread(this::loop, "raw-" + port);
        t.setDaemon(true);
        t.start();
    }

    private void loop() {
        while (!server.isClosed()) {
            try {
                Socket s = server.accept();
                Thread t = new Thread(() -> handle(s), "raw-conn");
                t.setDaemon(true);
                t.start();
            } catch (IOException e) {
                return;
            }
        }
    }

    private void handle(Socket s) {
        try (s) {
            InputStream in = s.getInputStream();
            String head = readHead(in);
            if (head.isEmpty()) return;
            String first = head.substring(0, head.indexOf("\r\n"));
            String[] parts = first.split(" ");
            String method = parts[0];
            String path = parts[1];
            long len = 0;
            for (String line : head.split("\r\n")) {
                if (line.toLowerCase().startsWith("content-length:"))
                    len = Long.parseLong(line.substring(15).trim());
            }
            in.readNBytes((int) len);
            String tag = "raw:" + port;
            switch (path) {
                case "/close" -> ProxyLab.log(tag + " " + method + " " + path + " — 응답 없이 닫음(FIN)");
                case "/reset" -> {
                    ProxyLab.log(tag + " " + method + " " + path + " — RST 로 끊음");
                    s.setSoLinger(true, 0);
                }
                case "/half" -> {
                    ProxyLab.log(tag + " " + method + " " + path + " — 헤더 + 본문 10/100바이트만 쓰고 닫음");
                    OutputStream out = s.getOutputStream();
                    out.write(("HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: 100\r\n\r\n0123456789")
                            .getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                    Thread.sleep(200);
                }
                case "/count" -> {
                    int n = count.incrementAndGet();
                    ProxyLab.log(tag + " " + method + " /count 처리 (이 서버 " + n + "번째) — 응답 없이 닫음");
                }
                case "/echo" -> {
                    byte[] body =
                            head.strip().replace("\r\n", "\n").concat("\n").getBytes(StandardCharsets.US_ASCII);
                    OutputStream out = s.getOutputStream();
                    out.write(("HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: " + body.length
                                    + "\r\nConnection: close\r\n\r\n")
                            .getBytes(StandardCharsets.US_ASCII));
                    out.write(body);
                    out.flush();
                }
                default -> ProxyLab.log(tag + " " + method + " " + path + " — 모르는 경로, 닫음");
            }
        } catch (Exception e) {
            ProxyLab.log("raw:" + port + " 예외 " + e);
        }
    }

    private static String readHead(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) != -1) {
            buf.write(b);
            byte[] a = buf.toByteArray();
            int n = a.length;
            if (n >= 4 && a[n - 4] == '\r' && a[n - 3] == '\n' && a[n - 2] == '\r' && a[n - 1] == '\n') break;
        }
        return buf.toString(StandardCharsets.US_ASCII);
    }

    @Override
    public void close() throws IOException {
        server.close();
    }
}
