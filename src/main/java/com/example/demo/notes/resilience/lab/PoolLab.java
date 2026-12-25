package com.example.demo.notes.resilience.lab;

import java.net.HttpURLConnection;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Function;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.netty.resources.ConnectionProvider;

/**
 * 실험 4 — 커넥션 풀: 동시에 200개를 보내면 연결은 몇 개 생기나
 *
 * 외부 서버는 요청 하나에 200ms 걸린다. 200개를 "동시에" 보낸다 (가상 스레드 200개).
 *  - 풀에 상한이 없으면 → 연결 200개가 한꺼번에 생긴다 (상대 서버에 200개를 들이민다)
 *  - 상한이 있으면     → 그 수만큼만 연결하고 나머지는 풀 앞에서 줄을 선다
 * 같은 일을 한 번 더 해서, 두 번째에는 연결을 몇 개 재사용하는지도 본다.
 */
public final class PoolLab {

    private PoolLab() {}

    private static final int CONCURRENCY = 200;
    private static final int DELAY_MS = 200;

    public static void run() throws Exception {
        System.out.println("외부 서버: 요청당 " + DELAY_MS + "ms · 동시 요청 " + CONCURRENCY + "개를 두 번");
        System.out.println("(클라이언트마다 외부 서버를 새로 띄운다 — 앞 실험의 유휴 연결이 섞이지 않게)");
        System.out.println();
        System.out.println(Stats.pad("클라이언트", 30) + Stats.pad("1회차 시간", 12) + Stats.pad("새 연결", 9)
                + Stats.pad("2회차 시간", 12) + "새 연결");

        try (HttpClient jdk = HttpClient.newHttpClient()) {
            burstTwice(
                    "JDK HttpClient",
                    u -> () -> jdk.send(
                                    HttpRequest.newBuilder(URI.create(u)).build(), HttpResponse.BodyHandlers.ofString())
                            .statusCode());
        }
        burstTwice("HttpURLConnection", u -> () -> {
            HttpURLConnection c = (HttpURLConnection) URI.create(u).toURL().openConnection();
            c.getInputStream().readAllBytes();
            return c.getResponseCode();
        });
        WebClient wc = WebClient.create();
        burstTwice(
                "WebClient.create()",
                u -> () -> wc.get().uri(u).retrieve().bodyToMono(String.class).block());

        System.out.println();
        System.out.println("풀 크기 10 · 대기열 50 · 대기 1초로 제한한 WebClient");
        try (Downstream ds = new Downstream()) {
            ds.delayMs = DELAY_MS;
            String u = ds.url("/work");
            ConnectionProvider small = ConnectionProvider.builder("small")
                    .maxConnections(10)
                    .pendingAcquireMaxCount(50)
                    .pendingAcquireTimeout(Duration.ofSeconds(1))
                    .build();
            WebClient limited = WebClient.builder()
                    .clientConnector(new ReactorClientHttpConnector(reactor.netty.http.client.HttpClient.create(small)))
                    .build();
            Map<String, Integer> outcomes = new TreeMap<>();
            long t0 = System.nanoTime();
            List<String> results = burst(() ->
                    limited.get().uri(u).retrieve().bodyToMono(String.class).block());
            double sec = (System.nanoTime() - t0) / 1e9;
            for (String r : results) {
                outcomes.merge(r, 1, Integer::sum);
            }
            System.out.printf(
                    "  %.2f초 · 서버가 본 연결 %d개 · 서버 동시 처리 최대 %d%n", sec, ds.connections(), ds.peakInFlight.get());
            outcomes.forEach((k, v) -> System.out.println("  " + Stats.pad(v + "개", 6) + k));
            small.disposeLater().block();
        }
    }

    private static void burstTwice(String label, Function<String, Callable<?>> mk) throws Exception {
        StringBuilder line = new StringBuilder(Stats.pad(label, 30));
        try (Downstream ds = new Downstream()) {
            ds.delayMs = DELAY_MS;
            Callable<?> call = mk.apply(ds.url("/work"));
            for (int round = 1; round <= 2; round++) {
                // 연결 수 = 서로 다른 클라이언트 포트 수. 2회차에 늘어난 만큼이 2회차의 새 연결
                int before = ds.connections();
                long t0 = System.nanoTime();
                List<String> r = burst(call);
                double sec = (System.nanoTime() - t0) / 1e9;
                long fails = r.stream().filter(x -> !x.equals("성공")).count();
                String time = String.format("%.2f초", sec) + (fails > 0 ? " 실패" + fails : "");
                line.append(Stats.pad(time, 12)).append(Stats.pad(String.valueOf(ds.connections() - before), 9));
                Thread.sleep(300);
            }
        }
        System.out.println(line.toString().stripTrailing());
    }

    /** CONCURRENCY 개를 동시에 출발시키고 결과(성공 또는 예외 이름)를 모은다 */
    private static List<String> burst(Callable<?> call) throws InterruptedException {
        List<Future<String>> fs = new ArrayList<>();
        try (ExecutorService ex = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < CONCURRENCY; i++) {
                fs.add(ex.submit(() -> {
                    try {
                        call.call();
                        return "성공";
                    } catch (Exception e) {
                        return Probe.describe(e);
                    }
                }));
            }
        }
        List<String> out = new ArrayList<>();
        for (Future<String> f : fs) {
            try {
                out.add(f.get());
            } catch (Exception e) {
                out.add(Probe.describe(e));
            }
        }
        return out;
    }
}
