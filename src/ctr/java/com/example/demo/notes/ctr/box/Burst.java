package com.example.demo.notes.ctr.box;

import com.example.demo.notes.ctr.common.Cg;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.Arrays;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 짧은 폭주(burst)를 되풀이해서, 한 번의 폭주가 끝나기까지 걸린 벽시계 시간을 잰다 (6절).
 * <p>
 * 폭주 하나 = 스레드 k개가 각자 CPU 시간으로 w ms 만큼 계산한다. 다 끝나면 다음 폭주까지 쉰다.
 * 쉬는 간격은 300ms에 0~99ms를 무작위로 더한다: 100ms 쿼터 주기와 박자가 맞물려 늘 같은 위치에서
 * 시작하지 않도록.
 * <p>
 * 인자: k w(ms) 횟수 [버릴 앞 횟수]. 결과 KV 한 줄: 벽시계 p50 · p90 · 최대, cpu.stat 의 증가분.
 */
public final class Burst {

    public static void main(String[] args) throws Exception {
        int k = Integer.parseInt(args[0]);
        double wMs = Double.parseDouble(args[1]);
        int n = Integer.parseInt(args[2]);
        int warm = args.length > 3 ? Integer.parseInt(args[3]) : 10;
        long wNs = (long) (wMs * 1_000_000);
        ThreadMXBean tm = ManagementFactory.getThreadMXBean();
        ExecutorService pool = Executors.newFixedThreadPool(k);
        SplittableRandom rnd = new SplittableRandom(29);
        double[] wall = new double[n];
        Map<String, Long> s0 = null;
        long t0All = 0;
        for (int i = -warm; i < n; i++) {
            if (i == 0) {
                s0 = Cg.kv("cpu.stat");
                t0All = System.nanoTime();
            }
            CountDownLatch done = new CountDownLatch(k);
            long t0 = System.nanoTime();
            for (int j = 0; j < k; j++) {
                pool.execute(() -> {
                    long c0 = tm.getCurrentThreadCpuTime();
                    long x = 1;
                    while (tm.getCurrentThreadCpuTime() - c0 < wNs) {
                        for (int q = 0; q < 2000; q++) {
                            x ^= x << 13;
                            x ^= x >>> 7;
                            x ^= x << 17;
                        }
                    }
                    if (x == 42) {
                        System.out.print("");
                    }
                    done.countDown();
                });
            }
            done.await();
            if (i >= 0) {
                wall[i] = (System.nanoTime() - t0) / 1e6;
            }
            Thread.sleep(300 + rnd.nextInt(100));
        }
        double secs = (System.nanoTime() - t0All) / 1e9;
        Map<String, Long> s1 = Cg.kv("cpu.stat");
        pool.shutdownNow();
        Arrays.sort(wall);
        long periods = s1.getOrDefault("nr_periods", 0L) - s0.getOrDefault("nr_periods", 0L);
        long thr = s1.getOrDefault("nr_throttled", 0L) - s0.getOrDefault("nr_throttled", 0L);
        long thrUs = s1.getOrDefault("throttled_usec", 0L) - s0.getOrDefault("throttled_usec", 0L);
        long useUs = s1.getOrDefault("usage_usec", 0L) - s0.getOrDefault("usage_usec", 0L);
        System.out.printf(
                "KV k=%d;w=%.0f;n=%d;p50=%.1f;p90=%.1f;p99=%.1f;max=%.1f;min=%.1f;periods=%d;throttled=%d;"
                        + "throttledMsPerBurst=%.1f;cpuMsPerBurst=%.1f;secs=%.1f;cpus=%d%n",
                k,
                wMs,
                n,
                wall[n / 2],
                wall[(int) (n * 0.9)],
                wall[Math.min(n - 1, (int) (n * 0.99))],
                wall[n - 1],
                wall[0],
                periods,
                thr,
                thrUs / 1000.0 / n,
                useUs / 1000.0 / n,
                secs,
                Runtime.getRuntime().availableProcessors());
    }
}
