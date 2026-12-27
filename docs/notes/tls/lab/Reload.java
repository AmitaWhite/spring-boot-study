// 8절 — 실행 중에 신뢰 저장소 파일을 바꾸면, 이미 떠 있는 JVM의 새 연결은 새 파일을 쓸까.
// reload.sh 가 부른다: -Djavax.net.ssl.trustStore=/tmp/ts.p12 (처음엔 실습 루트만)
//   1) 바꾸기 전에 api.lab.test(실습 루트) 에 GET
//   2) /tmp/swapped 가 생길 때까지 기다린다 (그사이 reload.sh 가 ts.p12 를 Other 루트만 든 것으로 바꾼다)
//   3) 새 HttpClient(기본 SSLContext) · 새 SSLContext 로 실습 서버(443) · Other CA 서버(4436)에 GET
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.net.ssl.SSLContext;

public class Reload {
    public static void main(String[] args) throws Exception {
        get("바꾸기 전 · 기본 SSLContext · 443", null, "https://api.lab.test/");
        while (!Files.exists(Path.of("/tmp/swapped"))) {
            Thread.sleep(200);
        }
        get("바꾼 뒤 · 기본 SSLContext · 443", null, "https://api.lab.test/");
        get("바꾼 뒤 · 기본 SSLContext · 4436", null, "https://api.lab.test:4436/");
        SSLContext fresh = SSLContext.getInstance("TLS");
        fresh.init(null, null, null); // 기본 TrustManagerFactory 를 새로 만든다
        get("바꾼 뒤 · 새 SSLContext · 443", fresh, "https://api.lab.test/");
        get("바꾼 뒤 · 새 SSLContext · 4436", fresh, "https://api.lab.test:4436/");
    }

    static void get(String label, SSLContext ctx, String url) {
        HttpClient.Builder b = HttpClient.newBuilder();
        if (ctx != null) {
            b.sslContext(ctx);
        }
        try (HttpClient c = b.build()) {
            HttpResponse<String> r =
                    c.send(HttpRequest.newBuilder(URI.create(url)).build(), HttpResponse.BodyHandlers.ofString());
            System.out.println(label + " → OK " + r.statusCode());
        } catch (Exception e) {
            Throwable t = e;
            while (t.getCause() != null) {
                t = t.getCause();
            }
            System.out.println(label + " → " + t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }
}
