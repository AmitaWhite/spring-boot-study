// 5절 끝 — HttpClient 를 요청마다 새로 만들면 세션 재개가 될까. 다섯 번 GET 한다.
//   java $JT -Djavax.net.debug=ssl:handshake NewClient.java       기본 SSLContext 공유
//   java $JT -Djavax.net.debug=ssl:handshake NewClient.java new   SSLContext 도 매번 새로
// 로그의 "Resuming session" · "No session to resume" 줄 수를 센다(런북 5).
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import javax.net.ssl.SSLContext;

public class NewClient {
    public static void main(String[] args) throws Exception {
        boolean freshContext = args.length > 0 && args[0].equals("new");
        HttpRequest req = HttpRequest.newBuilder(URI.create("https://api.lab.test/")).build();
        for (int i = 0; i < 5; i++) {
            HttpClient.Builder b = HttpClient.newBuilder();
            if (freshContext) {
                SSLContext ctx = SSLContext.getInstance("TLS");
                ctx.init(null, null, null); // 기본 신뢰 저장소, 세션 캐시는 새것
                b.sslContext(ctx);
            }
            try (HttpClient client = b.build()) {
                client.send(req, HttpResponse.BodyHandlers.discarding());
            }
        }
    }
}
