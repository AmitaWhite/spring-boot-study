package com.example.demo.notes.resilience.lab;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 실험 5 — 재시도는 언제 돕고, 언제 불을 키우나
 *
 *  (가) 잠깐 끊김: 외부 서버가 1초 동안만 503 → 재시도가 빛나는 경우
 *  (나) 과부하: 외부 서버 처리량보다 20% 많이(1.2배) 보낸다 → 재시도는 처리량을 늘려 주지 않는다
 *  (다) 중복: 응답이 늦어 타임아웃 → 재시도 → 같은 주문이 두 번 만들어진다
 *
 * 요청은 "열린 루프"로 보낸다: 앞 요청이 끝났든 말든 정해진 간격으로 새 요청이 들어온다.
 * (실제 서비스에서 사용자들이 그러듯이)
 */
public final class RetryLab {

    private RetryLab() {}

    /** 재시도 정책: attempt 번째 재시도 전에 몇 ms 쉴지. -1 이면 포기 */
    interface Policy {
        long delayBefore(int retry);

        /** 첫 시도마다 불린다 (예산 정책이 토큰을 모으는 데 쓴다) */
        default void onFirstAttempt() {}
    }

    static Policy none() {
        return r -> -1;
    }

    static Policy immediate(int max) {
        return r -> r <= max ? 0 : -1;
    }

    /**
     * 지수 백오프 + 전체 지터(full jitter): 0 ~ min(cap, base·2^(r-1)) 사이에서 무작위.
     * 다 같이 실패한 요청들이 다 같이 다시 몰려오지 않게 흩어 놓는 것이 지터의 역할이다.
     */
    static Policy backoffJitter(int max, long baseMs, long capMs) {
        return r -> {
            if (r > max) {
                return -1;
            }
            long ceiling = Math.min(capMs, baseMs << (r - 1));
            return ThreadLocalRandom.current().nextLong(ceiling + 1);
        };
    }

    /**
     * 재시도 예산: 재시도 횟수를 "첫 시도 수의 ratio 배"까지만 허용한다 (토큰 통).
     * 첫 시도 하나마다 ratio 개의 토큰이 쌓이고, 재시도 하나에 토큰 1개를 쓴다.
     */
    static Policy budget(double ratio, Policy inner) {
        return new Policy() {
            private double tokens = 0;

            @Override
            public synchronized void onFirstAttempt() {
                tokens = Math.min(tokens + ratio, 100);
            }

            @Override
            public synchronized long delayBefore(int retry) {
                long d = inner.delayBefore(retry);
                if (d < 0 || tokens < 1) {
                    return -1;
                }
                tokens -= 1;
                return d;
            }
        };
    }

    record Outcome(Stats stats, int attempts) {}

    private static final HttpClient CLIENT =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build();

    public static void run() throws Exception {
        blip();
        System.out.println();
        overload();
        System.out.println();
        duplicate();
    }

    // ------------------------------------------------------------------ (가)

    private static void blip() throws Exception {
        System.out.println("(가) 잠깐 끊김 — 초당 100건 × 5초, 2.0~3.0초 사이에만 외부 서버가 503");
        System.out.println("    요청 타임아웃 1초 · 백오프 상한 = 1초(×3) / 2초(×5)");
        header("외부 서버가 받은 요청", "그중 끊긴 1초 동안");
        String[] names = {"재시도 없음", "즉시 재시도 ×3", "백오프+지터 ×3 (100ms부터)", "백오프+지터 ×5 (200ms부터)"};
        Policy[] ps = {none(), immediate(3), backoffJitter(3, 100, 1000), backoffJitter(5, 200, 2000)};
        for (int i = 0; i < ps.length; i++) {
            try (Downstream ds = new Downstream()) {
                AtomicInteger duringBlip = new AtomicInteger();
                long startMs = System.currentTimeMillis() + 200;
                Thread toggler = Thread.ofVirtual().start(() -> {
                    sleepUntil(startMs + 2_000);
                    int a = ds.requests.get();
                    ds.mode = Downstream.Mode.FAIL;
                    sleepUntil(startMs + 3_000);
                    ds.mode = Downstream.Mode.OK;
                    duringBlip.set(ds.requests.get() - a);
                });
                Outcome o = openLoop(ds, startMs, 100, 5, ps[i], 1000);
                toggler.join();
                row(names[i], o, String.valueOf(duringBlip.get()));
            }
        }
    }

    // ------------------------------------------------------------------ (나)

    private static void overload() throws Exception {
        System.out.println("(나) 과부하 — 외부 서버는 동시에 10개 · 건당 100ms (= 초당 100건이 한계)");
        System.out.println("    못 받은 요청은 줄을 세운다(최대 2초). 클라이언트 타임아웃 500ms");
        System.out.println("    여기에 초당 120건(한계의 1.2배) × 6초 = 720건을 보낸다");
        System.out.println();
        System.out.println("  " + Stats.pad("정책", 30) + Stats.pad("사용자 성공", 12) + Stats.pad("서버가 받은", 12)
                + Stats.pad("서버가 처리", 12) + "그중 헛일");
        String[] names = {
            "재시도 없음", "즉시 재시도 ×3", "백오프+지터 ×3", "백오프+지터 ×3, 예산 10%", "서버 대기 300ms · 재시도 없음", "서버 대기 300ms · 예산 10%"
        };
        Policy[] ps = {
            none(),
            immediate(3),
            backoffJitter(3, 100, 1000),
            budget(0.1, backoffJitter(3, 100, 1000)),
            none(),
            budget(0.1, backoffJitter(3, 100, 1000))
        };
        // 마지막 두 줄: 서버가 "클라이언트가 어차피 떠났을" 요청은 줄에서 빨리 빼고 503 (부하 차단)
        int[] queueWait = {2000, 2000, 2000, 2000, 300, 300};
        for (int i = 0; i < ps.length; i++) {
            try (Downstream ds = new Downstream()) {
                ds.delayMs = 100;
                ds.capacity = new Semaphore(10);
                ds.queueWaitMs = queueWait[i];
                Outcome o = openLoop(ds, System.currentTimeMillis(), 120, 6, ps[i], 500);
                Thread.sleep(2500); // 줄 서 있던 요청이 다 처리(또는 거절)될 때까지
                int ok = o.stats.ok();
                int served = ds.served.get();
                // 서버는 처리했는데 클라이언트는 이미 타임아웃으로 떠난 요청 = 헛일
                int wasted = served - ok;
                System.out.println("  " + Stats.pad(names[i], 30)
                        + Stats.pad(ok + "/720", 12)
                        + Stats.pad(String.valueOf(ds.requests.get()), 12)
                        + Stats.pad(String.valueOf(served), 12)
                        + String.format("%d (%.0f%%)", wasted, 100.0 * wasted / Math.max(1, served)));
            }
        }
    }

    // ------------------------------------------------------------------ (다)

    private static void duplicate() throws Exception {
        System.out.println("(다) 중복 — POST /orders 는 처리에 800ms, 클라이언트 타임아웃은 500ms");
        System.out.println("    사용자가 '주문' 버튼을 10번(서로 다른 주문 10건) 누른다. 재시도 최대 2번");
        System.out.println();
        for (boolean useKey : new boolean[] {false, true}) {
            try (Downstream ds = new Downstream()) {
                ds.delayMs = 800;
                int userSeen = 0;
                for (int click = 0; click < 10; click++) {
                    // 키는 "주문 한 건"마다 하나 — 재시도할 때는 같은 키를 다시 보낸다
                    String key = UUID.randomUUID().toString();
                    boolean ok = false;
                    for (int attempt = 0; attempt <= 2 && !ok; attempt++) {
                        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(ds.url("/orders")))
                                .timeout(Duration.ofMillis(500))
                                .POST(HttpRequest.BodyPublishers.ofString("{\"item\":\"coffee\"}"));
                        if (useKey) {
                            b.header("Idempotency-Key", key);
                        }
                        try {
                            ok = CLIENT.send(b.build(), HttpResponse.BodyHandlers.ofString())
                                            .statusCode()
                                    == 200;
                        } catch (Exception e) {
                            // 타임아웃 → 재시도
                        }
                    }
                    if (ok) {
                        userSeen++;
                    }
                }
                Thread.sleep(1000); // 늦게 끝나는 요청까지 서버에서 마무리되게
                System.out.printf(
                        "  %s 사용자가 본 성공 %d건 · 서버가 받은 요청 %d번 · 만들어진 주문 %d건%n",
                        Stats.pad(useKey ? "Idempotency-Key 있음" : "키 없음", 22),
                        userSeen,
                        ds.requests.get(),
                        ds.orders.get());
            }
        }
    }

    // ------------------------------------------------------------------ 공통

    /** 초당 rps 건을 seconds 초 동안, 앞 요청과 상관없이 보낸다 */
    private static Outcome openLoop(Downstream ds, long startMs, int rps, int seconds, Policy p, int timeoutMs)
            throws InterruptedException {
        sleepUntil(startMs);
        Stats st = new Stats();
        int n = rps * seconds;
        long intervalNanos = 1_000_000_000L / rps;
        List<Thread> ts = new ArrayList<>(n);
        long start = System.nanoTime();
        for (int i = 0; i < n; i++) {
            long due = start + i * intervalNanos;
            long wait = due - System.nanoTime();
            if (wait > 0) {
                Thread.sleep(wait / 1_000_000, (int) (wait % 1_000_000));
            }
            ts.add(Thread.ofVirtual().start(() -> call(ds, p, timeoutMs, st)));
        }
        for (Thread t : ts) {
            t.join();
        }
        return new Outcome(st, ds.requests.get());
    }

    private static void call(Downstream ds, Policy p, int timeoutMs, Stats st) {
        long t0 = System.nanoTime();
        p.onFirstAttempt();
        HttpRequest req = HttpRequest.newBuilder(URI.create(ds.url("/work")))
                .timeout(Duration.ofMillis(timeoutMs))
                .build();
        for (int retry = 0; ; retry++) {
            if (retry > 0) {
                long d = p.delayBefore(retry);
                if (d < 0) {
                    st.fail(System.nanoTime() - t0);
                    return;
                }
                sleep(d);
            }
            try {
                int code =
                        CLIENT.send(req, HttpResponse.BodyHandlers.ofString()).statusCode();
                if (code == 200) {
                    st.ok(System.nanoTime() - t0);
                    return;
                }
            } catch (Exception e) {
                // 타임아웃 · 연결 실패 → 재시도 대상
            }
        }
    }

    private static void header(String c3, String c4) {
        System.out.println();
        System.out.println(
                "  " + Stats.pad("정책", 28) + Stats.pad("사용자 실패", 13) + Stats.pad("p99", 9) + Stats.pad(c3, 22) + c4);
    }

    private static void row(String name, Outcome o, String last) {
        Stats s = o.stats;
        String failPct = String.format("%d (%.1f%%)", s.fail(), 100.0 * s.fail() / s.total());
        System.out.println("  " + Stats.pad(name, 28) + Stats.pad(failPct, 13)
                + Stats.pad(Stats.ms(s.pct(0.99)), 9) + Stats.pad(String.valueOf(o.attempts), 22)
                + last);
    }

    private static void sleep(long ms) {
        if (ms <= 0) {
            return;
        }
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void sleepUntil(long epochMs) {
        sleep(epochMs - System.currentTimeMillis());
    }
}
