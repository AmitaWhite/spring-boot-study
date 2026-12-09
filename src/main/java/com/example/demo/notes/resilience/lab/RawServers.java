package com.example.demo.notes.resilience.lab;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * HTTP 서버 라이브러리로는 만들기 어려운 "고장 난 서버"들을 소켓으로 직접 만든다.
 *
 * - blackHole : 연결은 받고 요청도 읽는데, 응답을 영영 안 보낸다
 * - drip      : 응답을 아주 조금씩(500ms마다 1바이트) 흘려 보낸다
 * - backlogFull : 연결 대기열(backlog)을 꽉 채워서 새 연결 시도(SYN)가 무시되게 한다
 */
public final class RawServers {

    private RawServers() {
    }

    /** 응답을 안 보내는 서버. 받은 소켓은 닫지 않고 쥐고 있는다. */
    public static ServerSocket blackHole() throws IOException {
        ServerSocket ss = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        List<Socket> held = new ArrayList<>();
        Thread.ofVirtual().start(() -> {
            while (!ss.isClosed()) {
                try {
                    Socket s = ss.accept();
                    synchronized (held) {
                        held.add(s);
                    }
                    // 요청은 읽어 준다 (읽지 않으면 클라이언트 쓰기가 막힐 수도 있어서)
                    Thread.ofVirtual().start(() -> drain(s));
                } catch (IOException e) {
                    return;
                }
            }
        });
        return ss;
    }

    /**
     * 조금씩 흘리는 서버.
     *
     * @param dripHeaders true 면 상태줄·헤더부터 1바이트씩, false 면 헤더는 바로 보내고 본문만 1바이트씩
     * @param bodyBytes   본문 길이 (= 몇 번 흘릴지)
     * @param everyMs     몇 ms 마다 1바이트
     */
    public static ServerSocket drip(boolean dripHeaders, int bodyBytes, int everyMs)
            throws IOException {
        ServerSocket ss = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        Thread.ofVirtual().start(() -> {
            while (!ss.isClosed()) {
                try {
                    Socket s = ss.accept();
                    Thread.ofVirtual().start(() -> serveDrip(s, dripHeaders, bodyBytes, everyMs));
                } catch (IOException e) {
                    return;
                }
            }
        });
        return ss;
    }

    private static void serveDrip(Socket s, boolean dripHeaders, int bodyBytes, int everyMs) {
        try (s) {
            readRequestHead(s.getInputStream());
            OutputStream out = s.getOutputStream();
            String head = "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\n"
                    + "Content-Length: " + bodyBytes + "\r\nConnection: close\r\n\r\n";
            byte[] h = head.getBytes(StandardCharsets.US_ASCII);
            if (dripHeaders) {
                for (byte b : h) {
                    out.write(b);
                    out.flush();
                    Thread.sleep(everyMs);
                }
            } else {
                out.write(h);
                out.flush();
            }
            for (int i = 0; i < bodyBytes; i++) {
                Thread.sleep(everyMs);
                out.write('.');
                out.flush();
            }
        } catch (IOException | InterruptedException ignored) {
            // 클라이언트가 먼저 끊으면 여기로 온다
        }
    }

    /**
     * 연결 대기열이 꽉 찬 서버를 만든다. accept() 를 절대 부르지 않는다.
     *
     * backlog 를 1로 잡고, 연결이 더 이상 안 붙을 때까지 채운다.
     * 이 상태에서 새 연결을 시도하면 커널이 SYN 을 조용히 버린다 (macOS · Linux 기본 동작).
     * 클라이언트는 "거절"(RST)도 못 받고 SYN 을 다시 보내며 기다린다.
     */
    public static final class Full implements AutoCloseable {
        public final ServerSocket server;
        public final List<Socket> fillers = new ArrayList<>();

        public Full() throws IOException {
            server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
            InetSocketAddress addr = new InetSocketAddress(
                    InetAddress.getLoopbackAddress(), server.getLocalPort());
            for (int i = 0; i < 64; i++) {
                Socket s = new Socket();
                try {
                    s.connect(addr, 300);
                    fillers.add(s);
                } catch (IOException e) {
                    s.close();
                    break; // 꽉 찼다
                }
            }
        }

        public int port() {
            return server.getLocalPort();
        }

        @Override
        public void close() throws IOException {
            for (Socket s : fillers) {
                s.close();
            }
            server.close();
        }
    }

    static void drain(Socket s) {
        try {
            InputStream in = s.getInputStream();
            byte[] buf = new byte[4096];
            while (in.read(buf) >= 0) {
                // 버린다
            }
        } catch (IOException ignored) {
            // 끊김
        }
    }

    /** 빈 줄(\r\n\r\n)까지 읽는다 = 요청 헤더 끝 */
    static void readRequestHead(InputStream in) throws IOException {
        int state = 0;
        int c;
        while ((c = in.read()) >= 0) {
            state = switch (state) {
                case 0, 2 -> c == '\r' ? state + 1 : 0;
                case 1 -> c == '\n' ? 2 : 0;
                case 3 -> c == '\n' ? 4 : 0;
                default -> 0;
            };
            if (state == 4) {
                return;
            }
        }
    }
}
