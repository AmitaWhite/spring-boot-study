package com.example.demo.notes.resilience.lab;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 실험 6 — 서킷 브레이커: 죽은 서버를 계속 두드리지 않기
 *
 * 외부 서버가 2~7초 동안 "응답 없이 멈춘다"(HANG). 클라이언트 타임아웃은 500ms.
 * 초당 50건 × 10초를 보내고, 1초 단위로 무슨 일이 있었는지 본다.
 *
 * 브레이커 설정: 최근 20건 중 실패 50% 이상(최소 10건)이면 열림 → 1초 뒤 시험 호출 3건
 */
public final class BreakerLab {

    private BreakerLab() {}

    private static final int RPS = 50;
    private static final int SECONDS = 10;
    private static final int TIMEOUT_MS = 500;

    private static final HttpClient CLIENT = HttpClient.newHttpClient();

    /** 1초 칸 하나에 모으는 숫자들 */
    static final class Bucket {
        final AtomicInteger sent = new AtomicInteger(); // 외부 서버까지 간 호출
        final AtomicInteger ok = new AtomicInteger();
        final AtomicInteger timeout = new AtomicInteger(); // 기다리다 실패
        final AtomicInteger blocked = new AtomicInteger(); // 브레이커가 막아서 바로 실패
        final Stats latency = new Stats();
    }

    public static void run() throws Exception {
        System.out.println("외부 서버: 2~7초 구간에 응답 없이 멈춤 · 클라이언트 타임아웃 " + TIMEOUT_MS + "ms");
        System.out.println(
                "초당 " + RPS + "건 × " + SECONDS + "초. 브레이커: 최근 20건 중 실패 ≥50%" + "(최소 10건) → 열림 1초 → 시험 호출 3건");
        for (boolean useBreaker : new boolean[] {false, true}) {
            System.out.println();
            System.out.println(useBreaker ? "[서킷 브레이커 있음]" : "[서킷 브레이커 없음]");
            System.out.println("  " + Stats.pad("구간", 8) + Stats.pad("외부 호출", 10)
                    + Stats.pad("성공", 6) + Stats.pad("타임아웃", 10) + Stats.pad("즉시 차단", 10)
                    + Stats.pad("평균 지연", 11) + "동시에 기다린 최대");
            runOnce(useBreaker ? new CircuitBreaker(20, 10, 0.5, 1000, 3) : null);
        }
    }

    private static void runOnce(CircuitBreaker cb) throws Exception {
        try (Downstream ds = new Downstream()) {
            Bucket[] b = new Bucket[SECONDS];
            for (int i = 0; i < SECONDS; i++) {
                b[i] = new Bucket();
            }
            AtomicInteger waiting = new AtomicInteger();
            int[] peakWaiting = new int[SECONDS];
            long startMs = System.currentTimeMillis() + 100;
            Thread toggler = Thread.ofVirtual().start(() -> {
                sleepUntil(startMs + 2_000);
                ds.mode = Downstream.Mode.HANG;
                sleepUntil(startMs + 7_000);
                ds.mode = Downstream.Mode.OK;
            });
            sleepUntil(startMs);
            long start = System.nanoTime();
            long interval = 1_000_000_000L / RPS;
            List<Thread> ts = new ArrayList<>();
            for (int i = 0; i < RPS * SECONDS; i++) {
                long wait = start + i * interval - System.nanoTime();
                if (wait > 0) {
                    Thread.sleep(wait / 1_000_000, (int) (wait % 1_000_000));
                }
                int sec = i / RPS;
                Bucket k = b[sec];
                ts.add(Thread.ofVirtual().start(() -> {
                    long t0 = System.nanoTime();
                    if (cb != null && !cb.tryAcquire()) {
                        k.blocked.incrementAndGet();
                        k.latency.fail(System.nanoTime() - t0);
                        return;
                    }
                    k.sent.incrementAndGet();
                    int w = waiting.incrementAndGet();
                    synchronized (peakWaiting) {
                        peakWaiting[sec] = Math.max(peakWaiting[sec], w);
                    }
                    boolean ok = false;
                    try {
                        ok = CLIENT.send(
                                                HttpRequest.newBuilder(URI.create(ds.url("/work")))
                                                        .timeout(Duration.ofMillis(TIMEOUT_MS))
                                                        .build(),
                                                HttpResponse.BodyHandlers.ofString())
                                        .statusCode()
                                == 200;
                    } catch (Exception e) {
                        // 타임아웃
                    } finally {
                        waiting.decrementAndGet();
                    }
                    if (cb != null) {
                        cb.onResult(ok);
                    }
                    (ok ? k.ok : k.timeout).incrementAndGet();
                    k.latency.ok(System.nanoTime() - t0);
                }));
            }
            for (Thread t : ts) {
                t.join();
            }
            toggler.join();
            int sent = 0;
            for (int i = 0; i < SECONDS; i++) {
                Bucket k = b[i];
                sent += k.sent.get();
                String mark = (i >= 2 && i < 7) ? " ✕" : "";
                System.out.println("  " + Stats.pad(i + "~" + (i + 1) + "초" + mark, 8)
                        + Stats.pad(String.valueOf(k.sent.get()), 10)
                        + Stats.pad(String.valueOf(k.ok.get()), 6)
                        + Stats.pad(String.valueOf(k.timeout.get()), 10)
                        + Stats.pad(String.valueOf(k.blocked.get()), 10)
                        + Stats.pad(Stats.ms(k.latency.avg()), 11)
                        + peakWaiting[i]);
            }
            System.out.println("  외부 서버까지 간 호출 합계: " + sent + " / " + (RPS * SECONDS));
        }
    }

    private static void sleepUntil(long epochMs) {
        long d = epochMs - System.currentTimeMillis();
        if (d > 0) {
            try {
                Thread.sleep(d);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
