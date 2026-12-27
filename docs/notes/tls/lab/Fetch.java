// 자바 HttpClient 로 GET 한 번. 성공이면 상태 · 프로토콜, 실패면 예외 사슬을 한 줄씩 찍는다.
//   java Fetch.java https://api.lab.test/
//   java Fetch.java https://api.lab.test:4434/ trust-all   ← 4절의 위험한 고치기
// 신뢰 저장소는 JVM 옵션으로 바꾼다: -Djavax.net.ssl.trustStore=out/trust.p12
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.cert.X509Certificate;
import java.time.Duration;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

public class Fetch {
    public static void main(String[] args) throws Exception {
        HttpClient.Builder b = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3));
        if (args.length > 1 && args[1].equals("trust-all")) {
            b.sslContext(trustAll());
        }
        HttpRequest req = HttpRequest.newBuilder(URI.create(args[0])).build();
        try (HttpClient client = b.build()) {
            HttpResponse<String> res = client.send(req, HttpResponse.BodyHandlers.ofString());
            String proto = res.sslSession().map(s -> s.getProtocol()).orElse("-");
            System.out.println("OK " + res.statusCode() + " " + proto + " " + res.body().strip());
        } catch (Exception e) {
            for (Throwable t = e; t != null; t = t.getCause()) {
                System.out.println("  " + t.getClass().getName() + ": " + t.getMessage());
            }
        }
    }

    // 모든 인증서를 믿는 TrustManager. 실습에서 "왜 위험한가"를 보이려고만 쓴다
    static SSLContext trustAll() throws Exception {
        TrustManager tm = new X509TrustManager() {
            public void checkClientTrusted(X509Certificate[] c, String a) {}

            public void checkServerTrusted(X509Certificate[] c, String a) {}

            public X509Certificate[] getAcceptedIssuers() {
                return new X509Certificate[0];
            }
        };
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(null, new TrustManager[] {tm}, null);
        return ctx;
    }
}
