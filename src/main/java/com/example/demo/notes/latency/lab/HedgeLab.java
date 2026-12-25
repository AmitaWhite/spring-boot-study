package com.example.demo.notes.latency.lab;

import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 5. 꼬리 깎기 — 헤지 요청(hedged request).
 *
 * 하위 서버: 요청의 98%는 1~3ms, 2%는 60ms(드문 지연). 일꾼 c개, 줄 하나.
 * 클라이언트는 포아송 도착으로 요청을 보낸다.
 *
 *  그냥:      한 번 보내고 기다린다.
 *  헤지 10ms: 10ms 안에 답이 없으면 같은 요청을 한 번 더 보내고, 먼저 온 답을 쓴다.
 *  헤지+상한: 헤지 10ms와 같되, 추가 요청이 지금까지 보낸 요청의 5%를 넘지 않게 막는다.
 *  항상 2번:  처음부터 두 번 보내고 먼저 온 답을 쓴다.
 *
 * (가) 하위 서버에 여유가 많을 때(일꾼 64) · (나) 바쁠 때(일꾼 4, 헤지 없이 이용률 60%대).
 * 이용률은 하위 서버 일꾼이 실제로 일한 시간 ÷ (일꾼 수 × 걸린 시간)으로 잰다.
 * 늦게 도착한 쪽 응답은 버린다(취소하지 않는다 — 하위 서버는 그 일도 끝까지 한다).
 */
public final class HedgeLab {

    static final long HEDGE_AFTER = 10_000_000; // 10ms
    static final double BUDGET = 0.05; // 추가 요청 상한 5%
    static final String[] MODES = {"그냥", "헤지 10ms", "헤지+상한", "항상 2번"};

    static long draw() {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        if (r.nextDouble() < 0.02) {
            return 60_000_000;
        }
        return 1_000_000 + (long) (r.nextDouble() * 2_000_000);
    }

    public static void run() throws Exception {
        run(64, 500, 300, "데우기", false);
        System.out.println("하위 서버: 98% 1~3ms · 2% 60ms · 요청 5,000건(포아송 도착)");
        // 평균 일 시간 ≈ 0.98×2 + 0.02×60 = 3.16ms → 일꾼 4개면 초당 약 1,266건까지
        System.out.println();
        System.out.println("(가) 여유 있음 — 일꾼 64 · 초당 500건 (이용률 약 2.5%)");
        header();
        for (String mode : MODES) {
            run(64, 500, 5000, mode, true);
        }
        System.out.println();
        System.out.println("(나) 바쁨 — 일꾼 4 · 초당 700건");
        header();
        for (String mode : MODES) {
            run(4, 700, 5000, mode, true);
        }
    }

    static void header() {
        System.out.println(Lat.pad("", 10)
                + Lat.lpad("p50", 8)
                + Lat.lpad("p99", 9)
                + Lat.lpad("p99.9", 9)
                + Lat.lpad("최대", 9)
                + Lat.lpad("추가", 9)
                + Lat.lpad("이용률", 8));
    }

    static void run(int workers, double ratePerSec, int n, String mode, boolean print) throws Exception {
        ThreadPoolExecutor down =
                new ThreadPoolExecutor(workers, workers, 0, TimeUnit.SECONDS, new LinkedBlockingQueue<>());
        down.prestartAllCoreThreads();
        ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();
        AtomicInteger extra = new AtomicInteger();
        AtomicLong busy = new AtomicLong();
        Lat lat = new Lat(n);
        CountDownLatch all = new CountDownLatch(n);
        Random rnd = new Random(7);
        double perNs = ratePerSec / 1e9;
        long start = System.nanoTime() + 5_000_000;
        long t = 0;
        for (int i = 0; i < n; i++) {
            t += (long) (-Math.log(1 - rnd.nextDouble()) / perNs);
            final long at = start + t;
            Lat.until(at);
            CompletableFuture<Void> first = new CompletableFuture<>();
            first.whenComplete((v, e) -> {
                lat.add(System.nanoTime() - at);
                all.countDown();
            });
            Runnable call = () -> {
                long b0 = System.nanoTime();
                Lat.sleep(draw());
                busy.addAndGet(System.nanoTime() - b0);
                first.complete(null);
            };
            down.execute(call);
            switch (mode) {
                case "항상 2번" -> {
                    extra.incrementAndGet();
                    down.execute(call);
                }
                case "헤지 10ms", "헤지+상한" -> {
                    final int sentSoFar = i + 1;
                    final boolean capped = mode.equals("헤지+상한");
                    timer.schedule(
                            () -> {
                                if (first.isDone()) {
                                    return;
                                }
                                if (capped && extra.get() >= BUDGET * sentSoFar) {
                                    return; // 상한에 걸리면 헤지하지 않는다
                                }
                                extra.incrementAndGet();
                                down.execute(call);
                            },
                            HEDGE_AFTER,
                            TimeUnit.NANOSECONDS);
                }
                default -> {}
            }
        }
        all.await(2, TimeUnit.MINUTES);
        long wall = System.nanoTime() - start;
        timer.shutdownNow();
        down.shutdown();
        down.awaitTermination(1, TimeUnit.MINUTES); // 늦게 온 쪽 일까지 끝나야 이용률이 맞다
        wall = Math.max(wall, System.nanoTime() - start);
        if (print) {
            System.out.printf(
                    "%s%8s %8s %8s %8s %8.1f%% %6.0f%%%n",
                    Lat.pad(mode, 10),
                    Lat.ms(lat.pct(50)),
                    Lat.ms(lat.pct(99)),
                    Lat.ms(lat.pct(99.9)),
                    Lat.ms(lat.max()),
                    100.0 * extra.get() / n,
                    100.0 * busy.get() / ((double) workers * wall));
        }
    }

    private HedgeLab() {}
}
