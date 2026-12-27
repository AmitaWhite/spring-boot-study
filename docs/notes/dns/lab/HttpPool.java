import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.Security;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * java.net.http.HttpClient 하나로 http://db.lab.test:8000/ 을 일정 간격으로 부르고, 1초마다 어느 서버가 몇 번
 * 답했는지 찍는다. 연결은 HttpClient가 keep-alive로 다시 쓴다.
 *
 * <p>java HttpPool.java [--interval=ms] [--seconds=N]
 */
public class HttpPool {
    static final DateTimeFormatter HMS = DateTimeFormatter.ofPattern("HH:mm:ss");

    public static void main(String[] args) throws Exception {
        int interval = 200;
        int seconds = 40;
        for (String a : args) {
            String v = a.contains("=") ? a.split("=")[1] : "";
            if (a.startsWith("--interval=")) interval = Integer.parseInt(v);
            else if (a.startsWith("--seconds=")) seconds = Integer.parseInt(v);
        }
        // DNS 캐시가 원인이 아니게: JVM은 이름을 1초만 기억한다.
        Security.setProperty("networkaddress.cache.ttl", "1");
        System.out.printf("HttpClient 하나 · 간격 %dms · %d초 · JVM DNS 캐시 1초%n", interval, seconds);

        HttpClient client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .build();
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://db.lab.test:8000/")).build();
        long t0 = System.nanoTime();
        int sec = 0;
        Map<String, Integer> count = new TreeMap<>();
        TreeSet<String> ports = new TreeSet<>();
        List<String> errors = new ArrayList<>();
        for (long n = 0; ; n++) {
            long wait = t0 + n * interval * 1_000_000L - System.nanoTime();
            if (wait > 0) Thread.sleep(wait / 1_000_000);
            int now = (int) ((System.nanoTime() - t0) / 1_000_000_000L);
            while (now > sec) {
                print(sec, count, ports, errors);
                sec++;
                count.clear();
                ports.clear();
                errors.clear();
            }
            if (now >= seconds) break;
            try {
                String[] p = client.send(req, HttpResponse.BodyHandlers.ofString())
                        .body()
                        .trim()
                        .split(" ");
                count.merge(p[0], 1, Integer::sum);
                ports.add(p[1].substring(p[1].lastIndexOf(':') + 1));
            } catch (IOException e) {
                errors.add(e.getClass().getSimpleName());
            }
        }
    }

    static void print(int sec, Map<String, Integer> count, TreeSet<String> ports, List<String> errors) {
        StringBuilder sb = new StringBuilder();
        count.forEach((k, v) -> sb.append(k).append("×").append(v).append(' '));
        if (!ports.isEmpty()) sb.append("(손님 포트 ").append(String.join(",", ports)).append(") ");
        if (!errors.isEmpty()) sb.append("오류 ").append(errors);
        System.out.printf("%s %3ds  %s%n", LocalTime.now().format(HMS), sec, sb.toString().trim());
    }
}
