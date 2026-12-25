package com.example.demo.notes.commit;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 5절 — 여럿이 동시에 커밋하면. 스레드마다 autocommit INSERT 를 5초 동안 반복한다.
 */
final class ThreadsLab {

    private ThreadsLab() {}

    static final int SECONDS = 5;

    static void run(Lab lab) throws InterruptedException {
        once(lab, 4, 2); // 예열
        System.out.printf("## 5절 · 스레드 N개가 %d초 동안 커밋 (스레드마다 autocommit INSERT 반복)%n", SECONDS);
        System.out.println("  스레드  커밋 수  초당 커밋  커밋 1번(ms)  커밋당 redo fsync · binlog sync");
        for (int n : new int[] {1, 4, 16}) {
            lab.truncate();
            Map<String, Long> before = lab.counters();
            long[] r = once(lab, n, SECONDS);
            Map<String, Long> d = Lab.diff(before, lab.counters());
            long commits = r[0];
            double avgMs = r[1] / 1e6 / commits;
            System.out.printf(
                    "  %6d %8s %10s %13.2f %19.2f · %.2f%n",
                    n,
                    String.format("%,d", commits),
                    String.format("%,d", commits / SECONDS),
                    avgMs,
                    (double) d.get("Innodb_os_log_fsyncs") / commits,
                    (double) d.get("binlog_sync") / commits);
        }
    }

    /** @return {커밋 수, 모든 스레드의 INSERT 대기 시간 합(나노초)} */
    static long[] once(Lab lab, int threads, int seconds) throws InterruptedException {
        AtomicBoolean stop = new AtomicBoolean();
        AtomicLong commits = new AtomicLong();
        AtomicLong waited = new AtomicLong();
        List<Thread> ts = new ArrayList<>();
        for (int k = 0; k < threads; k++) {
            int base = k * 10_000_000;
            Thread t = new Thread(() -> {
                int i = base;
                while (!stop.get()) {
                    long t0 = System.nanoTime();
                    lab.insert(i++);
                    waited.addAndGet(System.nanoTime() - t0);
                    commits.incrementAndGet();
                }
            });
            ts.add(t);
            t.start();
        }
        Thread.sleep(seconds * 1000L);
        stop.set(true);
        for (Thread t : ts) {
            t.join();
        }
        return new long[] {commits.get(), waited.get()};
    }
}
