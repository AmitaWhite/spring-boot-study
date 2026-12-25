package com.example.demo.notes.resilience.cascade;

import com.example.demo.notes.resilience.lab.Downstream;
import com.example.demo.notes.resilience.lab.Stats;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * 실험 7 — 장애 전파: 느린 외부 API 하나가 상관없는 API 까지 멈추게 하는 과정
 *
 * 우리 앱 = Tomcat 워커 스레드 20개 (기본 200개를 일부러 줄였다 — 작은 숫자로 같은 현상을 보려고)
 * 외부 서버가 느려졌다: 요청 하나에 3초.
 * /dep 에 초당 40건을 8초 동안 보내면서, 0.1초마다 /local 을 한 번씩 찔러 본다.
 *
 * 리틀의 법칙: 동시에 붙잡힌 요청 수 L = 도착률 λ × 머무는 시간 W
 *   타임아웃 없음  : 40/s × 3s   = 120개가 필요한데 스레드는 20개 → 줄이 끝없이 길어진다
 *   타임아웃 300ms : 40/s × 0.3s = 12개 → 20개 안에 들어온다
 */
public final class CascadeLab {

    private CascadeLab() {}

    private static final int THREADS = 20;
    private static final int DEP_RPS = 40;
    private static final int SECONDS = 8;
    private static final int SLOW_MS = 3000;

    public static void run(boolean virtual) throws Exception {
        try (Downstream ds = new Downstream()) {
            SpringApplication app = new SpringApplication(CascadeApp.class);
            app.setAdditionalProfiles("net");
            app.setDefaultProperties(Map.of(
                    "server.port",
                    "0",
                    "server.tomcat.threads.max",
                    String.valueOf(THREADS),
                    "server.tomcat.threads.min-spare",
                    String.valueOf(THREADS),
                    "spring.threads.virtual.enabled",
                    String.valueOf(virtual),
                    "spring.main.banner-mode",
                    "off",
                    "logging.level.root",
                    "WARN"));
            // application.properties 의 학습용 로그(DispatcherServlet TRACE · show-sql)를 덮어쓴다.
            // 명령줄 인자는 application.properties 보다 우선순위가 높다.
            try (ConfigurableApplicationContext ctx = app.run(
                    "--logging.level.org.springframework.web.servlet.DispatcherServlet=WARN",
                    "--logging.level.org.apache.tomcat.util.net.Acceptor=OFF",
                    "--spring.jpa.show-sql=false",
                    "--spring.h2.console.enabled=false",
                    "--management.endpoints.web.exposure.include=health")) {
                int port = ((WebServerApplicationContext) ctx).getWebServer().getPort();
                CascadeController.SETTINGS.downstreamUrl = ds.url("/work");
                System.out.println("우리 앱: Tomcat " + (virtual ? "가상 스레드" : "워커 스레드 " + THREADS + "개") + " · 외부 서버 응답 "
                        + SLOW_MS + "ms");
                System.out.println(
                        "/dep 초당 " + DEP_RPS + "건 × " + SECONDS + "초, 그동안 0.1초마다 /local 1건" + " (클라이언트는 5초까지 기다림)");
                System.out.println();
                System.out.println("  " + Stats.pad("설정", 28) + Stats.pad("/local p50", 12)
                        + Stats.pad("/local p99", 12) + Stats.pad("/local 실패", 12)
                        + Stats.pad("/dep 결과", 26) + "외부 동시 최대");
                if (virtual) {
                    variant("타임아웃 없음", 0, null, port, ds);
                } else {
                    variant("타임아웃 없음", 0, null, port, ds);
                    variant("타임아웃 300ms", 300, null, port, ds);
                    variant("벌크헤드 5 (타임아웃 없음)", 0, new Semaphore(5), port, ds);
                }
            }
        }
    }

    private static void variant(String label, int timeoutMs, Semaphore bulkhead, int port, Downstream ds)
            throws Exception {
        CascadeController.SETTINGS.timeoutMs = timeoutMs;
        CascadeController.SETTINGS.bulkhead = bulkhead;
        CascadeController.PEAK_IN_FLIGHT.set(0);
        // 앞 실험이 외부 서버에 남긴 요청(우리는 타임아웃으로 떠났지만 상대는 아직 처리 중)이 끝나길 기다린다
        while (ds.inFlight.get() > 0) {
            sleep(100);
        }
        ds.resetCounters();
        ds.delayMs = SLOW_MS;

        HttpClient client = HttpClient.newHttpClient();
        String base = "http://127.0.0.1:" + port;
        Stats local = new Stats();
        Map<String, Integer> depOutcomes = new ConcurrentHashMap<>();
        List<Thread> ts = new ArrayList<>();

        // /local 탐침: 0.1초마다 하나씩 "출발"시킨다 (앞 탐침이 안 끝났어도 — 열린 루프)
        List<Thread> probes = new ArrayList<>();
        Thread prober = Thread.ofVirtual().start(() -> {
            long p0 = System.nanoTime();
            for (int i = 0; i < SECONDS * 10; i++) {
                long wait = p0 + i * 100_000_000L - System.nanoTime();
                if (wait > 0) {
                    sleep(wait / 1_000_000);
                }
                probes.add(Thread.ofVirtual().start(() -> {
                    long t0 = System.nanoTime();
                    try {
                        int code = client.send(get(base + "/local"), HttpResponse.BodyHandlers.ofString())
                                .statusCode();
                        if (code == 200) {
                            local.ok(System.nanoTime() - t0);
                        } else {
                            local.fail(System.nanoTime() - t0);
                        }
                    } catch (Exception e) {
                        local.fail(System.nanoTime() - t0);
                    }
                }));
            }
        });

        // /dep 부하: 열린 루프로 초당 DEP_RPS 건
        long start = System.nanoTime();
        long interval = 1_000_000_000L / DEP_RPS;
        for (int i = 0; i < DEP_RPS * SECONDS; i++) {
            long wait = start + i * interval - System.nanoTime();
            if (wait > 0) {
                Thread.sleep(wait / 1_000_000, (int) (wait % 1_000_000));
            }
            ts.add(Thread.ofVirtual().start(() -> {
                String key;
                try {
                    int code = client.send(get(base + "/dep"), HttpResponse.BodyHandlers.ofString())
                            .statusCode();
                    key = String.valueOf(code);
                } catch (Exception e) {
                    key = "5초 초과";
                }
                depOutcomes.merge(key, 1, Integer::sum);
            }));
        }
        prober.join();
        for (Thread t : probes) {
            t.join();
        }
        for (Thread t : ts) {
            t.join();
        }
        int peak = ds.peakInFlight.get();

        // 다음 실험을 위해 밀린 요청을 빨리 비운다 (외부 서버를 다시 빠르게)
        ds.delayMs = 0;
        // IN_FLIGHT 는 컨트롤러 안에 들어온 요청만 센다. Tomcat 대기열에 남은 요청은
        // 지연을 0으로 돌린 뒤 금방 빠지므로 1.5초 더 기다리는 것으로 충분하다고 가정한다.
        while (CascadeController.IN_FLIGHT.get() > 0) {
            sleep(100);
        }
        sleep(1500);

        String dep = summarize(depOutcomes);
        System.out.println("  " + Stats.pad(label, 28)
                + Stats.pad(Stats.ms(local.pct(0.5)), 12)
                + Stats.pad(Stats.ms(local.pct(0.99)), 12)
                + Stats.pad(local.fail() + "/" + local.total(), 12)
                + Stats.pad(dep, 26) + peak);
    }

    private static String summarize(Map<String, Integer> m) {
        StringBuilder sb = new StringBuilder();
        new TreeMap<>(m).forEach((k, v) -> {
            String name = switch (k) {
                case "200" -> "성공";
                case "503" -> "503";
                case "504" -> "504";
                default -> k;
            };
            if (!sb.isEmpty()) {
                sb.append(" · ");
            }
            sb.append(name).append(' ').append(v);
        });
        return sb.toString();
    }

    private static HttpRequest get(String url) {
        return HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(5))
                .build();
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
