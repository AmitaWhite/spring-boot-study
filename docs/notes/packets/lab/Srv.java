// 패킷 노트 실험 서버. 컨테이너 안에서 `java Srv.java`로 띄운다.
//
// 포트마다 하는 일이 다르다.
//   18410  HTTP/1.1. keep-alive. 쉬는 연결은 30초 뒤 닫는다
//          GET /          → "hello\n" (6바이트)
//          GET /big?kb=N  → N KB 본문
//   18411  (아무도 듣지 않는다 — connection refused 장면)
//   18412  연결을 받고 요청을 읽지 않은 채 0.2초 뒤 close() — unread 장면
//   18413  요청을 읽기만 하고 대답하지 않는다 — 읽기 타임아웃 장면
//   18414  18410과 같지만 쉬는 연결을 2초 뒤 닫는다 — 낡은 연결 장면
//   18415  요청을 읽은 뒤 SO_LINGER 0으로 close() — RST만 보내는 장면
//
// 응답은 머리와 몸을 한 배열로 합쳐 write 한 번에 보낸다(TCP 심화 2절의 Nagle을 피한다).
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;

public class Srv {
    public static void main(String[] args) throws Exception {
        http(18410, 30_000);
        http(18414, 2_000);
        loop(18412, s -> {
            Thread.sleep(200); // 요청이 수신 버퍼에 들어올 시간
            s.close(); // 읽지 않은 데이터가 남은 채 닫는다
        });
        loop(18413, s -> {
            s.getInputStream().read(new byte[4096]); // 읽기만 한다
            Thread.sleep(Long.MAX_VALUE);
        });
        loop(18415, s -> {
            s.getInputStream().read(new byte[4096]);
            s.setSoLinger(true, 0); // 닫을 때 FIN 대신 RST
            s.close();
        });
        System.out.println("Srv: 18410 18412 18413 18414 18415 듣는 중");
        Thread.currentThread().join();
    }

    interface Handler {
        void handle(Socket s) throws Exception;
    }

    static void loop(int port, Handler h) throws IOException {
        ServerSocket ss = new ServerSocket(port, 128);
        Thread.ofPlatform().daemon().start(() -> {
            while (true) {
                try {
                    Socket s = ss.accept();
                    Thread.ofPlatform().daemon().start(() -> {
                        try (s) {
                            h.handle(s);
                        } catch (Exception ignored) {
                        }
                    });
                } catch (IOException e) {
                    return;
                }
            }
        });
    }

    static void http(int port, int idleMs) throws IOException {
        loop(port, s -> {
            s.setSoTimeout(idleMs);
            BufferedReader in =
                    new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.ISO_8859_1));
            OutputStream out = s.getOutputStream();
            while (true) {
                String line;
                try {
                    line = in.readLine();
                } catch (SocketTimeoutException idle) {
                    return; // 쉬는 시간이 다 됐다 → close() → FIN
                }
                if (line == null) return; // 상대가 FIN
                String path = line.split(" ")[1];
                boolean close = false;
                for (String h; (h = in.readLine()) != null && !h.isEmpty(); ) {
                    if (h.equalsIgnoreCase("Connection: close")) close = true;
                }
                byte[] body = body(path);
                String head = "HTTP/1.1 200 OK\r\nContent-Length: " + body.length + "\r\n"
                        + (close ? "Connection: close\r\n" : "") + "\r\n";
                byte[] h = head.getBytes(StandardCharsets.ISO_8859_1);
                byte[] all = new byte[h.length + body.length];
                System.arraycopy(h, 0, all, 0, h.length);
                System.arraycopy(body, 0, all, h.length, body.length);
                out.write(all);
                out.flush();
                if (close) return;
            }
        });
    }

    static byte[] body(String path) {
        if (path.startsWith("/big?kb=")) {
            byte[] b = new byte[Integer.parseInt(path.substring(8)) * 1024];
            java.util.Arrays.fill(b, (byte) 'x');
            return b;
        }
        return "hello\n".getBytes(StandardCharsets.ISO_8859_1);
    }
}
