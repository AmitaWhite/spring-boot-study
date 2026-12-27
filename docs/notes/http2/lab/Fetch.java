// docs/notes/http2 실험 클라이언트. JDK 21 HttpClient 만 쓴다(의존성 없음).
// 컨테이너 안에서 `java Fetch.java <모드> ...` 로 돈다(run.sh 가 부른다).
//
//   get   <url> <h1|h2>                  요청 하나, 응답 버전 · 상태 · 본문 첫 줄
//   many  <url({i} 자리)> <h1|h2> <n> <동시 상한, 0=없음>
//                                          n 개를 동시에, 전체 시간 · p50 · p99 · 최대
//   hol   <base> <h1|h2> <느린 수> <동시 상한, 0=없음>
//                                          느린 요청(2초) 여럿 + 0.2초 뒤 빠른 요청 1개
//   multi <base> <h1|h2> <n> <ms> <cut>   느린 요청 n 개(+ cut=1 이면 끊기는 요청 1개)를
//                                          동시에, 요청마다 결과 · 예외
//   hdr   <url> <h1|h2>                  요청에 Connection 헤더를 넣어 보기
//   맨 끝에 warm 을 붙이면 먼저 같은 서버의 "/" 를 한 번 받고(연결을 하나 맺어 두고) 시작한다.
//
// 인증서: /certs/cert.pem(실험용 자체 서명)을 신뢰 목록에 넣는다. 검증은 끄지 않는다.
import java.io.FileInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

public class Fetch {
    static final long T0 = System.nanoTime();
    // 공용 풀(코어 수 - 1)에 막히지 않게, 기다리는 요청마다 스레드 하나
    static final ExecutorService POOL = Executors.newCachedThreadPool();

    public static void main(String[] a) throws Exception {
        HttpClient.Version v = a[2].equals("h2") ? HttpClient.Version.HTTP_2 : HttpClient.Version.HTTP_1_1;
        HttpClient c = HttpClient.newBuilder()
                .version(v)
                .sslContext(trustLabCert())
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        if (a[a.length - 1].equals("warm")) {
            URI u = URI.create(a[1].replace("{i}", "0"));
            c.send(req(u.getScheme() + "://" + u.getAuthority() + "/"), HttpResponse.BodyHandlers.discarding());
            System.out.print("(warm) ");
        }
        switch (a[0]) {
            case "get" -> get(c, a[1]);
            case "hdr" -> {
                try {
                    HttpRequest.newBuilder(URI.create(a[1])).header("Connection", "keep-alive");
                    System.out.println("넣어짐");
                } catch (IllegalArgumentException e) {
                    System.out.println(e);
                }
            }
            case "many" -> many(c, a[1], Integer.parseInt(a[3]), Integer.parseInt(a[4]));
            case "hol" -> hol(c, a[1], Integer.parseInt(a[3]), Integer.parseInt(a[4]));
            case "multi" -> multi(c, a[1], Integer.parseInt(a[3]), Integer.parseInt(a[4]), a.length > 5 && a[5].equals("1"));
            default -> throw new IllegalArgumentException(a[0]);
        }
        POOL.shutdown();
    }

    static SSLContext trustLabCert() throws Exception {
        KeyStore ks = KeyStore.getInstance(KeyStore.getDefaultType());
        ks.load(null, null);
        try (var in = new FileInputStream("/certs/cert.pem")) {
            ks.setCertificateEntry("lab", CertificateFactory.getInstance("X.509").generateCertificate(in));
        }
        TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tmf.init(ks);
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(null, tmf.getTrustManagers(), null);
        return ctx;
    }

    static HttpRequest req(String url) {
        return HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(60))
                .build();
    }

    static long ms() {
        return (System.nanoTime() - T0) / 1_000_000;
    }

    static void get(HttpClient c, String url) throws Exception {
        HttpResponse<String> r = c.send(req(url), HttpResponse.BodyHandlers.ofString());
        String first = r.body().lines().findFirst().orElse("");
        System.out.println("version=" + r.version() + " status=" + r.statusCode() + " body=" + first);
    }

    static void many(HttpClient c, String pattern, int n, int limit) {
        Semaphore gate = new Semaphore(limit == 0 ? Integer.MAX_VALUE : limit);
        List<Long> took = Collections.synchronizedList(new ArrayList<>());
        Map<String, Integer> versions = Collections.synchronizedMap(new TreeMap<>());
        List<CompletableFuture<Void>> all = new ArrayList<>();
        long start = System.nanoTime();
        for (int i = 0; i < n; i++) {
            String url = pattern.replace("{i}", String.valueOf(i));
            gate.acquireUninterruptibly();
            long s = System.nanoTime();
            all.add(c.sendAsync(req(url), HttpResponse.BodyHandlers.ofByteArray())
                    .handle((r, e) -> {
                        if (e == null) {
                            took.add((System.nanoTime() - s) / 1_000_000);
                            versions.merge(r.version() + "/" + r.statusCode(), 1, Integer::sum);
                        } else { // 실패는 예외 메시지별로 센다
                            Throwable t = e.getCause() == null ? e : e.getCause();
                            versions.merge("예외 " + t.getMessage(), 1, Integer::sum);
                        }
                        gate.release();
                        return null;
                    }));
        }
        CompletableFuture.allOf(all.toArray(CompletableFuture[]::new)).join();
        long total = (System.nanoTime() - start) / 1_000_000;
        List<Long> s = new ArrayList<>(took);
        Collections.sort(s);
        System.out.printf(
                "n=%d limit=%d total=%dms p50=%dms p99=%dms max=%dms %s%n",
                n,
                limit,
                total,
                s.get(s.size() / 2),
                s.get((int) Math.ceil(s.size() * 0.99) - 1),
                s.get(s.size() - 1),
                versions);
    }

    static void hol(HttpClient c, String base, int slow, int limit) throws Exception {
        Semaphore gate = new Semaphore(limit == 0 ? Integer.MAX_VALUE : limit);
        List<CompletableFuture<?>> all = new ArrayList<>();
        for (int i = 0; i < slow; i++) {
            all.add(timed(c, gate, base + "/slow?ms=2000", "slow" + i));
        }
        Thread.sleep(200);
        all.add(timed(c, gate, base + "/fast", "fast"));
        CompletableFuture.allOf(all.toArray(CompletableFuture[]::new)).join();
    }

    static CompletableFuture<?> timed(HttpClient c, Semaphore gate, String url, String name) {
        return CompletableFuture.runAsync(() -> {
            long s = ms(); // 줄 선 시간도 넣는다
            gate.acquireUninterruptibly();
            try {
                HttpResponse<String> r = c.send(req(url), HttpResponse.BodyHandlers.ofString());
                System.out.printf("%-6s %s %dms (보낸 시각 %dms)%n", name, r.version(), ms() - s, s);
            } catch (Exception e) {
                System.out.printf("%-6s 예외 %s%n", name, e);
            } finally {
                gate.release();
            }
        }, POOL);
    }

    static void multi(HttpClient c, String base, int n, int slowMs, boolean cut) {
        List<String> urls = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            urls.add(base + "/slow?ms=" + slowMs);
        }
        if (cut) {
            urls.add(base + "/cut");
        }
        List<CompletableFuture<?>> all = new ArrayList<>();
        for (int i = 0; i < urls.size(); i++) {
            String url = urls.get(i);
            String name = url.contains("/cut") ? "cut" : "slow" + i;
            long s = ms();
            all.add(c.sendAsync(req(url), HttpResponse.BodyHandlers.ofString())
                    .whenComplete((r, e) -> {
                        if (e == null) {
                            System.out.printf("%-6s %s %d %dms%n", name, r.version(), r.statusCode(), ms() - s);
                        } else {
                            Throwable t = e.getCause() == null ? e : e.getCause();
                            String why = t.getCause() == null ? "" : " <- " + t.getCause();
                            System.out.printf("%-6s 예외 %dms %s%s%n", name, ms() - s, t, why);
                        }
                    }));
        }
        try {
            CompletableFuture.allOf(all.toArray(CompletableFuture[]::new)).join();
        } catch (Exception ignored) {
            // 예외는 위에서 찍었다
        }
    }
}
