package com.example.demo.notes.commit;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.DefaultTransactionDefinition;

/**
 * 4절 — 한 트랜잭션이 커지면 COMMIT 한 번이 얼마나 걸리나.
 *
 * (가) 큰 트랜잭션을 혼자 돌려 INSERT 시간 · COMMIT 시간 · binlog 바이트를 잰다.
 * (나) 같은 것을, 옆에서 다른 스레드가 한 행짜리 커밋을 계속하는 동안 돌린다.
 *      옆 커밋 한 번이 걸린 시간을 구간별로 센다:
 *      큰 트랜잭션 전 2초(조용할 때) · INSERT 하는 동안 · COMMIT 과 겹친 것(n = 겹친 개수).
 * 크기마다 앞 크기의 뒷정리(더티 페이지 flush)가 끝나기를 기다린 뒤 시작한다(Lab.settle).
 * "캐시 넘침"은 binlog 캐시(binlog_cache_size)를 넘어 임시 파일을 쓴 트랜잭션 수다.
 */
final class BigTxLab {

    private BigTxLab() {}

    static final int[] SIZES = {1_000, 10_000, 100_000, 1_000_000};

    static void run(Lab lab) throws InterruptedException {
        alone(lab, 10_000); // 예열
        System.out.println("## 4절 · 한 트랜잭션에 넣는 행 수를 늘리면 (JDBC 배치 1,000행씩)");
        System.out.println("(가) 혼자 돌릴 때");
        System.out.println("         행 수  INSERT ms  COMMIT ms  binlog에 쓴 바이트  캐시 넘침");
        for (int rows : SIZES) {
            lab.truncate();
            lab.settle();
            Map<String, Long> before = lab.counters();
            long[] t = alone(lab, rows);
            Map<String, Long> d = Lab.diff(before, lab.counters());
            System.out.printf(
                    "  %,12d %10s %10s %19s %9d%n",
                    rows,
                    Lab.ms(t[0]),
                    Lab.ms(t[1]),
                    String.format("%,d", d.get("binlog_bytes")),
                    d.get("Binlog_cache_disk_use"));
        }
        System.out.println("(나) 옆 스레드가 한 행짜리 커밋을 계속할 때 — 옆 커밋 한 번(ms)");
        System.out.println("       행 수  COMMIT  조용할 때 가운데 · p99  INSERT 중 p99  겹친 것 최대(n)");
        for (int rows : SIZES) {
            lab.truncate();
            lab.settle();
            double[] r = withNeighbor(lab, rows);
            System.out.printf(
                    "  %,10d %7.0f %16.1f · %-6.1f %10.1f %10.1f (%d)%n",
                    rows, r[0], r[1], r[2], r[3], r[4], (int) r[5]);
        }
    }

    /** @return {INSERT ns, COMMIT ns} */
    static long[] alone(Lab lab, int rows) {
        TransactionStatus st = lab.tm.getTransaction(new DefaultTransactionDefinition());
        long t0 = System.nanoTime();
        insertAll(lab, rows);
        long t1 = System.nanoTime();
        lab.tm.commit(st);
        return new long[] {t1 - t0, System.nanoTime() - t1};
    }

    static void insertAll(Lab lab, int rows) {
        List<Object[]> args = new ArrayList<>(1000);
        for (int i = 0; i < rows; i++) {
            args.add(new Object[] {"item-" + i, i % 10 + 1, Lab.NOTE});
            if (args.size() == 1000) {
                lab.jdbc.batchUpdate("INSERT INTO orders (item, qty, note) VALUES (?, ?, ?)", args);
                args.clear();
            }
        }
        if (!args.isEmpty()) {
            lab.jdbc.batchUpdate("INSERT INTO orders (item, qty, note) VALUES (?, ?, ?)", args);
        }
    }

    /** @return {COMMIT ms, 조용 중앙값, 조용 p99, INSERT 중 p99, COMMIT 겹침 최대} (ms) */
    static double[] withNeighbor(Lab lab, int rows) throws InterruptedException {
        AtomicBoolean stop = new AtomicBoolean();
        ConcurrentLinkedQueue<long[]> side = new ConcurrentLinkedQueue<>();
        Thread neighbor = new Thread(() -> {
            int i = 50_000_000;
            while (!stop.get()) {
                long s = System.nanoTime();
                lab.insert(i++);
                side.add(new long[] {s, System.nanoTime()});
            }
        });
        neighbor.start();
        Thread.sleep(2000);

        TransactionStatus st = lab.tm.getTransaction(new DefaultTransactionDefinition());
        long t0 = System.nanoTime();
        insertAll(lab, rows);
        long t1 = System.nanoTime();
        lab.tm.commit(st);
        long t2 = System.nanoTime();

        Thread.sleep(300);
        stop.set(true);
        neighbor.join();
        List<Long> quiet = new ArrayList<>();
        List<Long> inserting = new ArrayList<>();
        long commitMax = 0;
        int overlapN = 0;
        for (long[] x : side) {
            long took = x[1] - x[0];
            if (x[1] < t0) {
                quiet.add(took);
            } else if (x[0] < t2 && x[1] > t1) {
                commitMax = Math.max(commitMax, took);
                overlapN++;
            } else if (x[0] < t1) {
                inserting.add(took);
            }
        }
        return new double[] {
            (t2 - t1) / 1e6, pct(quiet, 50), pct(quiet, 99), pct(inserting, 99), commitMax / 1e6, overlapN
        };
    }

    static double pct(List<Long> xs, int p) {
        if (xs.isEmpty()) {
            return 0;
        }
        long[] a = xs.stream().mapToLong(Long::longValue).toArray();
        Arrays.sort(a);
        int idx = (int) Math.ceil(p / 100.0 * a.length) - 1;
        return a[Math.max(0, Math.min(a.length - 1, idx))] / 1e6;
    }
}
