// 패킷 노트 실험 클라이언트. `java Call.java <장면> [서버]` (서버 기본값 pkt-lab-srv)
//
//   ok          18410에 GET 한 번, Connection: close
//   keep        18410에 연결 하나로 GET 두 번, 끝나면 클라이언트가 close()
//   refused     18411(아무도 없음)에 connect
//   unread      18412(JDK 서버)에 GET을 보내고 바로 응답을 읽는다
//   unread-late 18412에 GET을 보내고 0.5초 뒤에 읽는다
//   unread-perl 18416(perl 서버, 대조군)에 GET을 보내고 바로 읽는다
//   unread-perl-late 18416에 GET을 보내고 0.5초 뒤에 읽는다
//   abort       18415에 GET을 보내고 응답을 읽는다
//   silent      18413에 GET을 보내고 읽기 타임아웃 1초로 기다린다
//   stale       18414에 GET 한 번 → 3초 쉼 → 같은 연결로 GET 한 번 더
//   hold        18410에 연결 하나로 0.2초마다 GET, 50번(10초) — ss로 들여다볼 연결
//   ctimeout    18410에 connect 타임아웃 3초 (서버 쪽에 netem loss 100%를 걸고)
//   cnotimeout  18410에 connect 타임아웃 없이 (같은 조건)
//
// 시각은 프로그램이 시작한 때부터의 ms다.
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;

public class Call {
    static final long T0 = System.nanoTime();
    static String host = "pkt-lab-srv";

    static void log(String msg) {
        System.out.printf("%,8dms  %s%n", (System.nanoTime() - T0) / 1_000_000, msg);
    }

    public static void main(String[] args) throws Exception {
        String scene = args.length > 0 ? args[0] : "ok";
        if (args.length > 1) host = args[1];
        InetAddress.getByName(host); // 이름 풀이를 먼저 끝내 둔다
        try {
            switch (scene) {
                case "ok" -> once(18410, true, 0);
                case "keep" -> {
                    Socket s = connect(18410, 0);
                    get(s, false);
                    get(s, false);
                    s.close();
                    log("close()");
                }
                case "refused" -> connect(18411, 0);
                case "unread" -> once(18412, false, 0);
                case "unread-perl" -> once(18416, false, 0);
                case "unread-late", "unread-perl-late" -> {
                    Socket s = connect(scene.contains("perl") ? 18416 : 18412, 0);
                    send(s, false);
                    Thread.sleep(500);
                    log("0.5초 뒤 읽는다");
                    read(s);
                }
                case "abort" -> once(18415, false, 0);
                case "silent" -> once(18413, false, 1000);
                case "stale" -> {
                    Socket s = connect(18414, 0);
                    get(s, false);
                    log("3초 쉰다 (서버는 2초 뒤 닫는다)");
                    Thread.sleep(3000);
                    get(s, false);
                }
                case "hold" -> {
                    Socket s = connect(18410, 0);
                    byte[] req = ("GET / HTTP/1.1\r\nHost: " + host + "\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1);
                    for (int i = 0; i < 50; i++) {
                        s.getOutputStream().write(req);
                        s.getInputStream().read(new byte[4096]);
                        Thread.sleep(200);
                    }
                    s.close();
                    log("GET 50번 끝, close()");
                }
                case "ctimeout" -> connect(18410, 3000);
                case "cnotimeout" -> connect(18410, 0);
                default -> throw new IllegalArgumentException(scene);
            }
        } catch (Exception e) {
            log(e.getClass().getName() + ": " + e.getMessage());
        }
    }

    static Socket connect(int port, int timeoutMs) throws IOException {
        Socket s = new Socket();
        log("connect " + host + ":" + port + (timeoutMs > 0 ? " (타임아웃 " + timeoutMs + "ms)" : ""));
        s.connect(new InetSocketAddress(host, port), timeoutMs);
        log("연결됨 (내 포트 " + s.getLocalPort() + ")");
        return s;
    }

    static void once(int port, boolean close, int readTimeoutMs) throws IOException {
        try (Socket s = connect(port, 0)) {
            if (readTimeoutMs > 0) s.setSoTimeout(readTimeoutMs);
            get(s, close);
        }
    }

    static void get(Socket s, boolean close) throws IOException {
        send(s, close);
        read(s);
    }

    static void send(Socket s, boolean close) throws IOException {
        String req = "GET / HTTP/1.1\r\nHost: " + host + "\r\n" + (close ? "Connection: close\r\n" : "") + "\r\n";
        s.getOutputStream().write(req.getBytes(StandardCharsets.ISO_8859_1));
        log("요청 보냄 (" + req.length() + "바이트)");
    }

    static void read(Socket s) throws IOException {
        InputStream in = s.getInputStream();
        byte[] buf = new byte[4096];
        int n = in.read(buf);
        if (n < 0) {
            log("read() = -1 (상대가 닫았다)");
            return;
        }
        String first = new String(buf, 0, n, StandardCharsets.ISO_8859_1).split("\r\n")[0];
        log("응답 " + n + "바이트: " + first);
    }
}
