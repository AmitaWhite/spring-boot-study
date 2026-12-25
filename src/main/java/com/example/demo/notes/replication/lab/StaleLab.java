package com.example.demo.notes.replication.lab;

import com.example.demo.notes.replication.common.Rig;
import com.example.demo.notes.replication.common.Stats;
import com.example.demo.notes.replication.common.Text;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * 4절 — 방금 쓴 걸 레플리카에서 읽으면 몇 번이나 옛 값인가.
 *
 * (A) 탐침: 원본에 v = k 를 커밋하고(응답 받은 시각 t0), 레플리카를 쉬지 않고 읽어 v ≥ k 가 처음 보인 시각 t1.
 *     t1 − t0 이 "보이기까지 걸린 시간"이다. 두 시각 모두 같은 JVM 의 nanoTime 이라 시계 차이가 없다.
 *     오차는 레플리카 읽기 한 번의 왕복 시간 정도.
 * (B) 옛 값 곡선: 커밋 뒤 Δ ms 를 기다렸다가 레플리카를 딱 한 번 읽는다. v < k 면 옛 값.
 *     판정에 시계가 필요 없다. (A) 의 분포로 예측한 비율과 맞는지 본다.
 *
 * 두 조건: 쉬는 상태 · 배경 쓰기 부하(원본에 4개 스레드가 쉬지 않고 INSERT).
 */
@Component
@Profile("replication")
public class StaleLab {

    static long[] DELTAS_MS = {0, 3, 5, 7, 10, 15, 30};

    private final Rig rig;
    private final DataSource source;
    private final DataSource replica;
    private final int probes;
    private final int perDelta;
    private final int noiseRate;
    private final boolean park;
    private final Environment env;
    private String busyNote = "";

    public StaleLab(
            Rig rig,
            @Qualifier("source") DataSource source,
            @Qualifier("replica") DataSource replica,
            Environment env) {
        this.rig = rig;
        this.source = source;
        this.replica = replica;
        this.probes = env.getProperty("rp.stale.probes", Integer.class, 2000);
        this.perDelta = env.getProperty("rp.stale.per-delta", Integer.class, 1000);
        this.noiseRate = env.getProperty("rp.stale.noise-rate", Integer.class, 150);
        this.env = env;
        this.park = "park".equals(env.getProperty("rp.stale.wait", "spin"));
        String ds = env.getProperty("rp.stale.deltas");
        if (ds != null) {
            DELTAS_MS = java.util.Arrays.stream(ds.split(","))
                    .mapToLong(Long::parseLong)
                    .toArray();
        }
    }

    public void run() throws Exception {
        System.out.println();
        System.out.println("== stale — 원본에 쓰고 레플리카에서 읽으면");
        try (Connection s = source.getConnection();
                Connection r = replica.getConnection()) {
            Probe p = new Probe(s, r);
            p.park = park;
            p.preRead = env.getProperty("rp.stale.preread", Boolean.class, false);
            if (p.preRead) {
                System.out.println("   (커밋 직후에 한 번 먼저 읽고 나서 Δ 까지 기다림)");
            }
            System.out.println(park ? "   (Δ 동안 잠들어 기다림)" : "   (Δ 동안 CPU 를 돌리며 기다림)");
            p.warmUp();
            Result idle = measure(p, "쉬는 상태");
            Result busy;
            long t0 = System.nanoTime();
            long n;
            try (Noise noise = new Noise(source, 4, noiseRate)) {
                busy = measure(p, "쓰기 부하");
                n = noise.count();
            }
            busyNote = String.format(
                    "   쓰기 부하 = 원본에 배경 INSERT 초당 %d건 목표 (실제 %,d건 / %.0f초)",
                    noiseRate, n, (System.nanoTime() - t0) / 1e9);
            print(idle, busy);
        }
    }

    private Result measure(Probe p, String name) throws SQLException {
        Result res = new Result(name);
        // (A) 탐침
        res.visible = new double[probes];
        for (int i = 0; i < probes; i++) {
            Probe.Seen seen = p.writeAndWatch();
            res.visible[i] = seen.ms();
            res.rtt += seen.lastReadMs();
            if (seen.reads() > 1) {
                res.firstStale++;
            }
        }
        res.rtt /= probes;
        // (A') 같은 탐침인데 옛 값이면 1ms 쉬었다가 다시 읽기 — 쉬지 않고 읽는 것이 레플리카를 늦추는지 본다
        res.visibleGap = new double[probes];
        for (int i = 0; i < probes; i++) {
            res.visibleGap[i] = p.writeAndWatch(1000).ms();
        }
        // (B) 곡선: Δ 를 섞은 순서로
        List<Integer> order = new ArrayList<>();
        for (int d = 0; d < DELTAS_MS.length; d++) {
            for (int i = 0; i < perDelta; i++) {
                order.add(d);
            }
        }
        Collections.shuffle(order, new Random(29));
        res.stale = new int[DELTAS_MS.length];
        res.actual = new double[DELTAS_MS.length][perDelta];
        int[] fill = new int[DELTAS_MS.length];
        for (int d : order) {
            Probe.Once once = p.writeWaitRead(DELTAS_MS[d]);
            res.actual[d][fill[d]++] = once.actualMs();
            if (once.stale()) {
                res.stale[d]++;
            }
        }
        return res;
    }

    private void print(Result... rs) {
        System.out.println();
        System.out.printf("   (A) 탐침 — 커밋 응답 → 레플리카에서 처음 보일 때까지 (쓰기 %,d번, ms)%n", probes);
        System.out.println("   조건      읽는 간격      p50     p90     p99   p99.9    최대");
        for (Result r : rs) {
            double[] v = Stats.sorted(r.visible);
            double[] g = Stats.sorted(r.visibleGap);
            System.out.printf(
                    "   %s 쉬지 않고  %6.2f  %6.2f  %6.2f  %6.2f  %6.1f%n",
                    Text.pad(r.name, 9),
                    Stats.pct(v, 50),
                    Stats.pct(v, 90),
                    Stats.pct(v, 99),
                    Stats.pct(v, 99.9),
                    v[v.length - 1]);
            System.out.printf(
                    "   %s 1ms 쉬며   %6.2f  %6.2f  %6.2f  %6.2f  %6.1f%n",
                    Text.pad("", 9),
                    Stats.pct(g, 50),
                    Stats.pct(g, 90),
                    Stats.pct(g, 99),
                    Stats.pct(g, 99.9),
                    g[g.length - 1]);
        }
        for (Result r : rs) {
            System.out.printf("   첫 읽기가 옛 값 — %s %s%n", Text.pad(r.name, 9), Stats.ratio(r.firstStale, probes));
        }
        System.out.printf("   (레플리카 읽기 한 번 왕복: 쉬는 상태 %.2f ms · 쓰기 부하 %.2f ms)%n", rs[0].rtt, rs[1].rtt);
        System.out.println(busyNote);
        System.out.println();
        System.out.printf("   (B) 커밋 뒤 Δ 만큼 기다렸다가 한 번 읽기 (Δ 마다 %,d번, 순서 섞음)%n", perDelta);
        System.out.println("   조건      Δ(ms)  실제 Δ  옛 값 (95% 구간)              예측  예측(1ms 쉼)");
        for (Result r : rs) {
            double[] vis = Stats.sorted(r.visible);
            for (int d = 0; d < DELTAS_MS.length; d++) {
                double[] a = Stats.sorted(r.actual[d]);
                // 예측: 시도마다 "탐침 지연 > 그 시도의 실제 Δ" 일 확률의 평균
                double[] gap = Stats.sorted(r.visibleGap);
                double pred = 0;
                double predGap = 0;
                for (double x : r.actual[d]) {
                    pred += fractionAbove(vis, x);
                    predGap += fractionAbove(gap, x);
                }
                pred = 100 * pred / perDelta;
                predGap = 100 * predGap / perDelta;
                System.out.printf(
                        "   %s %5d  %6.2f   %s %5.1f%%  %5.1f%%%n",
                        Text.pad(d == 0 ? r.name : "", 9),
                        DELTAS_MS[d],
                        Stats.pct(a, 50),
                        Text.pad(Stats.ratio(r.stale[d], perDelta), 28),
                        pred,
                        predGap);
            }
        }
    }

    /** 정렬된 배열에서 x 보다 큰 값의 비율. */
    static double fractionAbove(double[] sorted, double x) {
        int lo = 0;
        int hi = sorted.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (sorted[mid] <= x) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return (double) (sorted.length - lo) / sorted.length;
    }

    static final class Result {
        final String name;
        double[] visible;
        double[] visibleGap;
        int firstStale;
        double rtt;
        int[] stale;
        double[][] actual;

        Result(String name) {
            this.name = name;
        }
    }

    /** 원본 커넥션 하나 · 레플리카 커넥션 하나로 쓰고 읽는 손잡이. 자동 커밋. */
    static final class Probe {

        record Seen(double ms, int reads, double lastReadMs) {}

        record Once(double actualMs, boolean stale) {}

        private final PreparedStatement write;
        private final PreparedStatement read;
        private long k;
        boolean park;
        boolean preRead;

        Probe(Connection s, Connection r) throws SQLException {
            s.setAutoCommit(true);
            r.setAutoCommit(true);
            write = s.prepareStatement("UPDATE probe SET v = ? WHERE id = 1");
            read = r.prepareStatement("SELECT v FROM probe WHERE id = 1");
            try (ResultSet rs = read.executeQuery()) {
                rs.next();
                k = rs.getLong(1);
            }
        }

        void warmUp() throws SQLException {
            for (int i = 0; i < 300; i++) {
                writeAndWatch();
            }
        }

        long readV() throws SQLException {
            try (ResultSet rs = read.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }

        Seen writeAndWatch() throws SQLException {
            return writeAndWatch(0);
        }

        /** 쓰고, 보일 때까지 레플리카를 읽는다. 옛 값이면 gapMicros 만큼 쉬었다가 다시 읽는다. */
        Seen writeAndWatch(long gapMicros) throws SQLException {
            long target = ++k;
            write.setLong(1, target);
            write.executeUpdate();
            long t0 = System.nanoTime();
            int reads = 0;
            long before;
            long after;
            do {
                before = System.nanoTime();
                reads++;
                long v = readV();
                after = System.nanoTime();
                if (v >= target) {
                    break;
                }
                if (gapMicros > 0) {
                    java.util.concurrent.locks.LockSupport.parkNanos(gapMicros * 1000);
                }
            } while (true);
            return new Seen((after - t0) / 1e6, reads, (after - before) / 1e6);
        }

        /** 쓰고, Δ ms 를 기다렸다가 한 번 읽는다. 그다음 보일 때까지 기다려 다음 시도를 깨끗하게 시작한다. */
        Once writeWaitRead(long deltaMs) throws SQLException {
            long target = ++k;
            write.setLong(1, target);
            write.executeUpdate();
            long t0 = System.nanoTime();
            long until = t0 + deltaMs * 1_000_000;
            if (preRead) {
                readV(); // 커밋 직후에 한 번 먼저 읽어 본다 (결과는 버림)
            }
            if (park) {
                // 잠들어 기다리기: 이 스레드는 CPU 를 내려놓는다
                for (long left; (left = until - System.nanoTime()) > 0; ) {
                    java.util.concurrent.locks.LockSupport.parkNanos(left);
                }
            } else {
                // 돌며 기다리기: CPU 하나를 계속 쓴다
                while (System.nanoTime() < until) {
                    Thread.onSpinWait();
                }
            }
            long tRead = System.nanoTime();
            boolean stale = readV() < target;
            while (readV() < target) {
                Thread.onSpinWait();
            }
            return new Once((tRead - t0) / 1e6, stale);
        }
    }

    /**
     * 원본에 초당 perSec 건을 INSERT 하는 배경 부하 (n 개 스레드가 나눠서, 정해진 시각표대로).
     * perSec ≤ 0 이면 쉬지 않고 INSERT 한다(닫힌 루프) — 이 장치에서는 레플리카가 못 따라가서 지연이 끝없이 자란다.
     */
    static final class Noise implements AutoCloseable {

        private final List<Thread> threads = new ArrayList<>();
        private volatile boolean running = true;
        private final java.util.concurrent.atomic.LongAdder count = new java.util.concurrent.atomic.LongAdder();

        Noise(DataSource ds, int n, int perSec) {
            long interval = perSec > 0 ? 1_000_000_000L * n / perSec : 0;
            long start = System.nanoTime();
            for (int i = 0; i < n; i++) {
                long offset = interval * i / n;
                threads.add(Thread.ofPlatform().daemon().name("noise-" + i).start(() -> {
                    try (Connection c = ds.getConnection();
                            PreparedStatement ps = c.prepareStatement("INSERT INTO noise (v) VALUES (?)")) {
                        c.setAutoCommit(true);
                        int x = 0;
                        long next = start + offset;
                        while (running) {
                            if (interval > 0) {
                                long wait = next - System.nanoTime();
                                if (wait > 0) {
                                    java.util.concurrent.locks.LockSupport.parkNanos(wait);
                                }
                                next += interval;
                            }
                            ps.setInt(1, x++);
                            ps.executeUpdate();
                            count.increment();
                        }
                    } catch (SQLException e) {
                        throw new IllegalStateException(e);
                    }
                }));
            }
        }

        long count() {
            return count.sum();
        }

        @Override
        public void close() throws InterruptedException {
            running = false;
            for (Thread t : threads) {
                t.join();
            }
        }
    }
}
