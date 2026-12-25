package com.example.demo.notes.resilience.lab;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManagerFactory;

/**
 * 실험 3 — 연결을 매번 새로 맺으면 얼마나 손해인가 (keep-alive · TLS · TIME_WAIT)
 *
 * HTTP 클라이언트 라이브러리를 쓰지 않고 소켓에 HTTP 요청 문자열을 직접 쓴다.
 * 그래야 "연결 맺기"와 "요청 한 번"의 비용만 깨끗하게 보인다.
 *
 *  - 새 연결: 요청마다 TCP 연결(+ TLS 핸드셰이크)을 새로 맺고 Connection: close
 *  - keep-alive: 연결 하나를 맺어 두고 요청 N 개를 그 위로 보낸다
 */
public final class KeepAliveLab {

    private KeepAliveLab() {}

    private static final int N = 2000;
    private static final int WARMUP = 1000;

    public static void run() throws Exception {
        SSLContext tls = selfSignedContext();
        try (Downstream http = new Downstream();
                Downstream https = new Downstream(tls)) {
            SSLSocketFactory sf = tls.getSocketFactory();
            System.out.println("요청 " + N + "번씩, 순서대로 (앞에 같은 방식으로 " + WARMUP + "번 워밍업). 서버는 같은 JVM 의 127.0.0.1");
            System.out.println("TLS: 자체 서명 인증서 (EC P-256), 프로토콜 " + protocolOf(sf, https.port()));
            System.out.println();
            System.out.println(Stats.pad("방식", 36) + Stats.pad("평균", 10) + Stats.pad("p99", 10) + "서버가 본 연결 수");

            measure("HTTP  · 요청마다 새 연결", http, () -> new Conn(http.port(), null, null), true);
            measure("HTTP  · keep-alive (연결 1개)", http, () -> new Conn(http.port(), null, null), false);
            // host 를 안 넘기면 JDK 가 세션을 재개(resumption)하지 않는다 → 매번 전체 핸드셰이크
            measure("HTTPS · 새 연결, 전체 핸드셰이크", https, () -> new Conn(https.port(), sf, null), true);
            // host:port 를 넘기면 지난 세션 티켓으로 핸드셰이크를 줄인다 (TLS 1.3 PSK 재개)
            measure("HTTPS · 새 연결, 세션 재개", https, () -> new Conn(https.port(), sf, "127.0.0.1"), true);
            measure("HTTPS · keep-alive (연결 1개)", https, () -> new Conn(https.port(), sf, null), false);
        }
        System.out.println();
        timeWaitDecay();
    }

    /**
     * TIME_WAIT 는 얼마나 남아 있나 — 클라이언트가 먼저 끊는 연결 1000개를 만들고 5초마다 센다.
     * (keep-alive 로 받은 다음 클라이언트가 close → 먼저 끊은 쪽 = 클라이언트에 TIME_WAIT)
     */
    private static void timeWaitDecay() throws Exception {
        try (Downstream http = new Downstream()) {
            for (int i = 0; i < 1000; i++) {
                try (Conn c = new Conn(http.port(), null, null)) {
                    c.get(false);
                }
            }
            long t0 = System.nanoTime();
            System.out.println("클라이언트가 먼저 끊은 연결 1000개 → 클라이언트 쪽 TIME_WAIT 개수");
            StringBuilder sb = new StringBuilder("  ");
            for (int sec = 0; sec <= 40; sec += 5) {
                long wait = t0 + sec * 1_000_000_000L - System.nanoTime();
                if (wait > 0) {
                    Thread.sleep(wait / 1_000_000);
                }
                sb.append(sec).append("초:").append(timeWait(http.port())[1]).append("  ");
                if (sec == 20) {
                    System.out.println(sb);
                    sb = new StringBuilder("  ");
                }
            }
            System.out.println(sb);
        }
    }

    interface ConnFactory {
        Conn open() throws IOException;
    }

    private static void measure(String label, Downstream server, ConnFactory f, boolean fresh) throws IOException {
        for (int round = 0; round < 2; round++) {
            boolean warm = round == 0;
            int n = warm ? WARMUP : N;
            server.resetCounters();
            Stats st = new Stats();
            Conn shared = fresh ? null : f.open();
            for (int i = 0; i < n; i++) {
                long t0 = System.nanoTime();
                if (fresh) {
                    try (Conn c = f.open()) {
                        c.get(true);
                    }
                } else {
                    shared.get(false);
                }
                st.ok(System.nanoTime() - t0);
            }
            if (shared != null) {
                shared.close();
            }
            if (!warm) {
                System.out.println(Stats.pad(label, 36)
                        + Stats.pad(Stats.ms(st.avg()), 10)
                        + Stats.pad(Stats.ms(st.pct(0.99)), 10)
                        + server.connections());
            }
        }
    }

    /** 연결 하나. HTTP/1.1 요청을 직접 쓰고 응답을 Content-Length 만큼 읽는다. */
    static final class Conn implements AutoCloseable {
        final Socket s;
        final InputStream in;
        final OutputStream out;

        Conn(int port, SSLSocketFactory tls, String resumeHost) throws IOException {
            Socket plain = new Socket();
            plain.setTcpNoDelay(true);
            plain.connect(new InetSocketAddress("127.0.0.1", port));
            if (tls != null) {
                SSLSocket ssl = (SSLSocket) tls.createSocket(plain, resumeHost, port, true);
                ssl.startHandshake();
                s = ssl;
            } else {
                s = plain;
            }
            in = new BufferedInputStream(s.getInputStream());
            out = s.getOutputStream();
        }

        void get(boolean close) throws IOException {
            String req =
                    "GET / HTTP/1.1\r\nHost: 127.0.0.1\r\nConnection: " + (close ? "close" : "keep-alive") + "\r\n\r\n";
            out.write(req.getBytes(StandardCharsets.US_ASCII));
            out.flush();
            int len = -1;
            String line;
            while (!(line = readLine()).isEmpty()) {
                if (line.regionMatches(true, 0, "Content-Length:", 0, 15)) {
                    len = Integer.parseInt(line.substring(15).trim());
                }
            }
            in.readNBytes(len);
        }

        private String readLine() throws IOException {
            StringBuilder sb = new StringBuilder();
            int c;
            while ((c = in.read()) >= 0 && c != '\n') {
                if (c != '\r') {
                    sb.append((char) c);
                }
            }
            if (c < 0 && sb.isEmpty()) {
                throw new IOException("연결이 끊겼다");
            }
            return sb.toString();
        }

        @Override
        public void close() throws IOException {
            s.close();
        }
    }

    /** netstat 으로 TIME_WAIT 상태의 연결을 서버 쪽 / 클라이언트 쪽으로 나눠 센다 */
    static int[] timeWait(int... serverPorts) throws Exception {
        Process p = new ProcessBuilder("netstat", "-an", "-p", "tcp").start();
        int serverSide = 0;
        int clientSide = 0;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (!line.contains("TIME_WAIT")) {
                    continue;
                }
                String[] f = line.trim().split("\\s+");
                // Proto Recv-Q Send-Q Local Foreign State
                for (int port : serverPorts) {
                    if (f[3].endsWith("." + port)) {
                        serverSide++;
                    } else if (f[4].endsWith("." + port)) {
                        clientSide++;
                    }
                }
            }
        }
        p.waitFor();
        return new int[] {serverSide, clientSide};
    }

    private static String protocolOf(SSLSocketFactory sf, int port) throws IOException {
        try (Conn c = new Conn(port, sf, null)) {
            return ((SSLSocket) c.s).getSession().getProtocol();
        }
    }

    /**
     * JDK 의 keytool 로 실험용 자체 서명 인증서를 만들고, 서버 · 클라이언트가 같이 쓰는 SSLContext 를 만든다.
     * 파일은 임시 디렉터리에 만들고, 키스토어를 읽은 즉시 지운다.
     */
    static SSLContext selfSignedContext() throws Exception {
        Path dir = Files.createTempDirectory("netlab-tls");
        Path ks = dir.resolve("lab.p12");
        String keytool =
                Path.of(System.getProperty("java.home"), "bin", "keytool").toString();
        Process p = new ProcessBuilder(
                        keytool,
                        "-genkeypair",
                        "-alias",
                        "lab",
                        "-keyalg",
                        "EC",
                        "-groupname",
                        "secp256r1",
                        "-dname",
                        "CN=localhost",
                        "-ext",
                        "san=dns:localhost,ip:127.0.0.1",
                        "-validity",
                        "2",
                        "-storetype",
                        "PKCS12",
                        "-keystore",
                        ks.toString(),
                        "-storepass",
                        "changeit",
                        "-keypass",
                        "changeit")
                .redirectErrorStream(true)
                .start();
        p.getInputStream().readAllBytes();
        if (p.waitFor() != 0) {
            throw new IllegalStateException("keytool 실패");
        }
        char[] pw = "changeit".toCharArray();
        KeyStore store = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(ks)) {
            store.load(in, pw);
        }
        Files.delete(ks);
        Files.delete(dir);
        KeyManagerFactory kmf = KeyManagerFactory.getInstance("SunX509");
        kmf.init(store, pw);
        TrustManagerFactory tmf = TrustManagerFactory.getInstance("PKIX");
        tmf.init(store);
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(kmf.getKeyManagers(), tmf.getTrustManagers(), null);
        return ctx;
    }
}
