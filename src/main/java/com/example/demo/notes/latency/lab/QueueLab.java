package com.example.demo.notes.latency.lab;

import java.util.Random;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 4. 이용률의 벽 — 바쁠수록 기다림은 직선이 아니라 곡선으로 늘어난다.
 *
 * 일꾼 c개(스레드)와 줄(큐) 하나. 요청은 "무작위로" 도착한다(포아송 도착: 간격이 지수분포).
 * 일 하나에 평균 S = 0.2ms. 이용률 ρ = 도착률 × S / c.
 * 도착 시각은 미리 정해 두고 그 시각에 맞춰 넣는다(열린 루프). 지연 = 끝난 시각 - 도착 시각.
 *
 *  M/M/1: 일꾼 1, 일 시간도 지수분포(들쭉날쭉)  → 평균 S/(1-ρ), p99 = ln(100)·S/(1-ρ)
 *  M/D/1: 일꾼 1, 일 시간이 늘 같음             → 평균 S + ρS/(2(1-ρ))  (기다림이 M/M/1의 절반)
 *  M/M/2: 일꾼 2, 줄 하나를 같이 씀              → 평균 S + P(대기)·S/(2(1-ρ)),  P(대기) = 2ρ²/(1+ρ)
 *
 * 일 시간은 CPU 를 돌려(spin) 정확히 맞춘다. 일꾼도 잠들지 않고 돌면서 줄을 본다
 * (스레드가 잠들었다 깨는 데 드는 수십 µs 가 결과에 섞이지 않게). 이 맥은 4코어라
 * 동시에 도는 스레드(넣는 쪽 1 + 일꾼 최대 2)를 3개 이하로 둔다.
 * 줄이 비어 있는 상태에서 시작하므로 앞쪽 10% 요청은 버리고 센다(데우기 구간).
 */
public final class QueueLab {

    static final long S = 200_000;                  // 0.2ms
    static int n(double rho) {                      // 점 하나당 요청 수: 바쁠수록 많이
        return rho >= 0.9 ? 60_000 : rho >= 0.7 ? 20_000 : 8_000;
    }
    static final double[] RHOS = {0.1, 0.3, 0.5, 0.7, 0.8, 0.9, 0.95};

    public static void run() throws Exception {
        measure(1, true, 500);                      // 데우기
        System.out.println("일 시간 평균 0.2ms · 점마다 요청 8천~6만 건(앞 10% 버림) · 포아송 도착");
        series("M/M/1 (일꾼 1 · 일 시간 들쭉날쭉)", 1, true);
        series("M/D/1 (일꾼 1 · 일 시간 일정)", 1, false);
        series("M/M/2 (일꾼 2 · 줄 하나)", 2, true);
    }

    static void series(String title, int c, boolean expService) throws Exception {
        System.out.println();
        System.out.println(title);
        System.out.println(Lat.lpad("ρ", 5) + Lat.lpad("p50", 9) + Lat.lpad("평균", 9)
                + Lat.lpad("p99", 9) + Lat.lpad("평균(식)", 11) + Lat.lpad("p99(식)", 10));
        for (double rho : RHOS) {
            Lat lat = measure(c, expService, rho);
            double theoMean = theoryMean(c, expService, rho);
            String theoP99 = (c == 1 && expService)
                    ? Lat.ms(Math.log(100) * S / (1 - rho)) : "-";
            System.out.printf("%5.2f %8s %8s %8s %10s %9s%n", rho,
                    Lat.ms(lat.pct(50)), Lat.ms(lat.mean()), Lat.ms(lat.pct(99)),
                    Lat.ms(theoMean), theoP99);
        }
    }

    static double theoryMean(int c, boolean exp, double rho) {
        if (c == 1 && exp) {
            return S / (1 - rho);
        }
        if (c == 1) {
            return S + rho * S / (2 * (1 - rho));
        }
        double pWait = 2 * rho * rho / (1 + rho);    // Erlang C, c=2
        return S + pWait * S / (2 * (1 - rho));
    }

    /** rho 가 1보다 크면 그 개수만큼 요청을 보내는 데우기로 쓴다. */
    static Lat measure(int c, boolean expService, double rho) throws Exception {
        int n = rho > 1 ? (int) rho : n(rho);
        double r = rho > 1 ? 0.5 : rho;
        Random rnd = new Random(42);
        double lambdaPerNs = r * c / S;              // 도착률(건/ns)
        long[] arrival = new long[n];
        long[] service = new long[n];
        long t = 0;
        for (int i = 0; i < n; i++) {
            t += (long) (-Math.log(1 - rnd.nextDouble()) / lambdaPerNs);
            arrival[i] = t;
            service[i] = expService ? (long) (-Math.log(1 - rnd.nextDouble()) * S) : S;
        }
        long[] done = new long[n];
        long start = System.nanoTime() + 20_000_000;
        ConcurrentLinkedQueue<Integer> queue = new ConcurrentLinkedQueue<>();
        AtomicInteger finished = new AtomicInteger();
        Thread[] workers = new Thread[c];
        for (int w = 0; w < c; w++) {
            workers[w] = new Thread(() -> {
                while (finished.get() < n) {
                    Integer k = queue.poll();
                    if (k == null) {
                        Thread.onSpinWait();         // 잠들지 않고 줄을 다시 본다
                        continue;
                    }
                    Lat.spin(service[k]);
                    done[k] = System.nanoTime() - (start + arrival[k]);
                    finished.incrementAndGet();
                }
            });
            workers[w].start();
        }
        for (int i = 0; i < n; i++) {
            Lat.until(start + arrival[i]);
            queue.add(i);
        }
        for (Thread w : workers) {
            w.join();
        }
        Lat lat = new Lat(n);
        for (int i = n / 10; i < n; i++) {           // 앞 10% 는 데우기라 버린다
            lat.add(done[i]);
        }
        return lat;
    }

    private QueueLab() {
    }
}
