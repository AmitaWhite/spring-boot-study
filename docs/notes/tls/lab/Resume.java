// 5절 — 외부 호출 노트 5절(KeepAliveLab)과 같은 조건에서 세션 재개가 실제로 일어나는지 센다.
//   서버: 같은 JVM 의 com.sun.net.httpserver.HttpsServer (KeepAliveLab 의 Downstream 과 같은 것)
//   클라이언트: 소켓을 열고 SSLSocketFactory.createSocket(plain, host, port, true)
//     host 를 null 로 주는 것   = KeepAliveLab "새 연결, 전체 핸드셰이크"
//     host 를 "127.0.0.1" 로 = KeepAliveLab "새 연결, 세션 재개"
//     host 를 연결마다 다르게(h0, h1, …) = 캐시에 없는 이름이라 늘 전체 핸드셰이크(비교용)
//   java Resume.java [TLSv1.3|TLSv1.2] [연결 수] [워밍업 수]
// 재개 판정: 클라이언트 TrustManager 가 서버 인증서를 검사한 횟수를 센다.
//   전체 핸드셰이크는 인증서를 받아 검사하고, 재개는 인증서를 받지 않는다.
// -Djavax.net.debug=ssl:handshake 로그로 같은 판정을 따로 확인한다(런북 5절).
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Arrays;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509ExtendedTrustManager;
import java.security.cert.X509Certificate;

public class Resume {
    static final AtomicInteger checks = new AtomicInteger(); // 서버 인증서 검사 횟수
    public static void main(String[] args) throws Exception {
        String proto = args.length > 0 ? args[0] : "TLSv1.3";
        int n = args.length > 1 ? Integer.parseInt(args[1]) : 2000;
        int warm = args.length > 2 ? Integer.parseInt(args[2]) : 1000;
        SSLContext ctx = context(proto);
        HttpsServer server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setHttpsConfigurator(new HttpsConfigurator(ctx));
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", ex -> {
            byte[] b = "ok".getBytes();
            ex.sendResponseHeaders(200, b.length);
            try (OutputStream o = ex.getResponseBody()) {
                o.write(b);
            }
        });
        server.start();
        int port = server.getAddress().getPort();
        SSLSocketFactory sf = ctx.getSocketFactory();
        System.out.println(System.getProperty("java.vm.version") + " " + proto + " 연결 " + n + "번 (워밍업 " + warm + ")");
        for (String mode : new String[] {"매번 다른 이름", "null", "127.0.0.1"}) {
            run(sf, port, mode, warm); // 워밍업
            long[] t = new long[n];
            checks.set(0);
            for (int i = 0; i < n; i++) {
                long s = System.nanoTime();
                once(sf, port, host(mode, i + warm));
                t[i] = System.nanoTime() - s;
            }
            int full = checks.get();
            Arrays.sort(t);
            double avg = Arrays.stream(t).average().orElse(0) / 1e6;
            System.out.printf(
                    "host=%-8s 평균 %.2fms  p50 %.2fms  p99 %.2fms  인증서 검사 %d번 → 재개 %d/%d%n",
                    mode, avg, t[n / 2] / 1e6, t[(int) (n * 0.99)] / 1e6, full, n - full, n);
        }
        server.stop(0);
    }

    static void run(SSLSocketFactory sf, int port, String mode, int k) throws Exception {
        for (int i = 0; i < k; i++) {
            once(sf, port, host(mode, i));
        }
    }

    static String host(String mode, int i) {
        return switch (mode) {
            case "null" -> null;
            case "127.0.0.1" -> "127.0.0.1";
            default -> "h" + i;
        };
    }

    // 새 TCP 연결 → TLS 핸드셰이크 → GET 하나 → 닫기
    static void once(SSLSocketFactory sf, int port, String host) throws Exception {
        Socket plain = new Socket();
        plain.setTcpNoDelay(true);
        plain.connect(new InetSocketAddress("127.0.0.1", port));
        try (SSLSocket ssl = (SSLSocket) sf.createSocket(plain, host, port, true)) {
            ssl.startHandshake();
            OutputStream out = ssl.getOutputStream();
            out.write("GET / HTTP/1.1\r\nHost: 127.0.0.1\r\nConnection: close\r\n\r\n"
                    .getBytes(StandardCharsets.US_ASCII));
            out.flush();
            InputStream in = ssl.getInputStream();
            in.readAllBytes();
        }
    }

    // make-certs.sh 가 만든 api.p12(EC P-256) 로 서버 키, trust.p12 로 신뢰. 서버 · 클라이언트가 같이 쓴다
    static SSLContext context(String proto) throws Exception {
        char[] pw = "changeit".toCharArray();
        KeyStore ks = KeyStore.getInstance("PKCS12");
        try (InputStream in = new FileInputStream("out/api.p12")) {
            ks.load(in, pw);
        }
        KeyStore ts = KeyStore.getInstance("PKCS12");
        try (InputStream in = new FileInputStream("out/trust.p12")) {
            ts.load(in, pw);
        }
        KeyManagerFactory kmf = KeyManagerFactory.getInstance("SunX509");
        kmf.init(ks, pw);
        TrustManagerFactory tmf = TrustManagerFactory.getInstance("PKIX");
        tmf.init(ts);
        SSLContext ctx = SSLContext.getInstance(proto);
        X509ExtendedTrustManager real = (X509ExtendedTrustManager) tmf.getTrustManagers()[0];
        ctx.init(kmf.getKeyManagers(), new TrustManager[] {new Counting(real)}, null);
        return ctx;
    }

    // 검사는 진짜 TrustManager 에 맡기고, 서버 인증서를 검사한 횟수만 센다
    static final class Counting extends X509ExtendedTrustManager {
        final X509ExtendedTrustManager d;

        Counting(X509ExtendedTrustManager d) {
            this.d = d;
        }

        public void checkServerTrusted(X509Certificate[] c, String a, Socket s)
                throws java.security.cert.CertificateException {
            checks.incrementAndGet();
            d.checkServerTrusted(c, a, s);
        }

        public void checkServerTrusted(X509Certificate[] c, String a, SSLEngine e)
                throws java.security.cert.CertificateException {
            checks.incrementAndGet();
            d.checkServerTrusted(c, a, e);
        }

        public void checkServerTrusted(X509Certificate[] c, String a)
                throws java.security.cert.CertificateException {
            checks.incrementAndGet();
            d.checkServerTrusted(c, a);
        }

        public void checkClientTrusted(X509Certificate[] c, String a, Socket s)
                throws java.security.cert.CertificateException {
            d.checkClientTrusted(c, a, s);
        }

        public void checkClientTrusted(X509Certificate[] c, String a, SSLEngine e)
                throws java.security.cert.CertificateException {
            d.checkClientTrusted(c, a, e);
        }

        public void checkClientTrusted(X509Certificate[] c, String a)
                throws java.security.cert.CertificateException {
            d.checkClientTrusted(c, a);
        }

        public X509Certificate[] getAcceptedIssuers() {
            return d.getAcceptedIssuers();
        }
    }
}
