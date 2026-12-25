package com.example.demo.notes.replication.lab;

import com.example.demo.notes.replication.common.Heartbeat;
import com.example.demo.notes.replication.common.Rig;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * 5절 — 지연을 재는 계기는 믿을 만한가.
 *
 * 정답: 탐침. 원본에 20ms 마다 probe.v 를 올리며 커밋 시각(JVM nanoTime)을 적어 둔다.
 * 레플리카에서 읽은 v 다음 번호의 커밋 시각부터 지금까지가 "아직 못 본 가장 오래된 쓰기의 나이" = 진짜 지연.
 * 이것과 나란히 계기 넷을 250ms 마다 읽는다.
 *   SBS        SHOW REPLICA STATUS 의 Seconds_Behind_Source (초, 정수)
 *   하트비트    원본이 100ms 마다 쓰는 시각을 레플리카에서 읽어 "레플리카 지금 − 그 시각"
 *   PS 적용 중  performance_schema: 적용 중인 트랜잭션의 원본 커밋 시각부터 지금까지
 *   PS 대기     performance_schema: 받아 놓고 못 적용한 게 있으면 마지막 적용분의 원본 커밋 시각부터 지금까지
 *
 * 장면 A: 적용 스레드를 5초 멈췄다가 다시 돌린다.
 * 장면 B: 큰 트랜잭션 하나(20만 행 UPDATE) vs 1,000행씩 나눠 커밋. 탐침 표는 그 표와 아무 관계가 없다.
 * 장면 C: 원본이 레플리카가 따라갈 수 있는 것보다 빨리 쓰면 (4 스레드가 쉬지 않고 INSERT, 15초).
 */
@Component
@Profile("replication")
public class GaugeLab {

    static final int BIG_ROWS = 200_000;

    private final Rig rig;
    private final DataSource source;
    private final DataSource replica;

    public GaugeLab(Rig rig, @Qualifier("source") DataSource source, @Qualifier("replica") DataSource replica) {
        this.rig = rig;
        this.source = source;
        this.replica = replica;
    }

    public void run() throws Exception {
        System.out.println();
        System.out.println("== gauge — 지연 계기 넷 vs 정답(탐침)");
        sceneA();
        sceneB();
        sceneC();
    }

    // ---- 장면 A ---------------------------------------------------------------

    private void sceneA() throws Exception {
        System.out.println();
        System.out.println("   (A) 적용 스레드를 2초 시점에 멈추고 7초 시점에 다시 돌림 (ms, SBS 만 초)");
        header();
        try (Heartbeat hb = new Heartbeat(rig.src(), 100);
                Truth truth = new Truth(source)) {
            Thread.sleep(500);
            Sampler s = new Sampler(truth);
            s.runFor(2000, 500);
            rig.stopApplier();
            s.runFor(5000, 500);
            rig.startApplier();
            s.runFor(3000, 500);
            s.print();
        }
        rig.awaitCaughtUp(30);
    }

    // ---- 장면 B ---------------------------------------------------------------

    private void sceneB() throws Exception {
        rig.src().execute((Connection c) -> {
            try (var st = c.createStatement()) {
                st.execute("SET SESSION cte_max_recursion_depth = " + BIG_ROWS);
                st.executeUpdate("""
                        INSERT INTO big (id, pad, filler)
                        WITH RECURSIVE seq (n) AS (SELECT 1 UNION ALL SELECT n + 1 FROM seq WHERE n < %d)
                        SELECT n, 0, REPEAT('x', 100) FROM seq""".formatted(BIG_ROWS));
                st.execute("SET SESSION cte_max_recursion_depth = DEFAULT");
            }
            return null;
        });
        rig.awaitCaughtUp(120);
        System.out.println();
        System.out.printf("   (B) 1초 시점에 원본에서 big 표 %,d행 UPDATE — 탐침 표와는 관계없는 표%n", BIG_ROWS);
        for (boolean chunked : new boolean[] {false, true}) {
            try (Heartbeat hb = new Heartbeat(rig.src(), 100);
                    Truth truth = new Truth(source)) {
                Thread.sleep(500);
                Sampler s = new Sampler(truth);
                s.runFor(1000, 500);
                AtomicLong srcMs = new AtomicLong(-1);
                Thread big = Thread.ofPlatform().start(() -> srcMs.set(bigUpdate(chunked)));
                // 원본 UPDATE 가 끝나고, 레플리카가 다 따라잡은 뒤 2초 더 본다
                while (big.isAlive()) {
                    s.runFor(500, 500);
                }
                long caught = System.nanoTime() + 120_000_000_000L;
                while (System.nanoTime() < caught && s.lastTruthMs() > 0) {
                    s.runFor(500, 500);
                }
                s.runFor(2000, 500);
                System.out.printf("   %s: 원본 실행 %,d ms%n", chunked ? "1,000행씩 커밋 (200번)" : "한 트랜잭션", srcMs.get());
                if (!chunked) {
                    header();
                    s.print();
                }
                s.summary();
            }
            rig.awaitCaughtUp(120);
        }
    }

    private long bigUpdate(boolean chunked) {
        long t0 = System.nanoTime();
        if (chunked) {
            for (int from = 1; from <= BIG_ROWS; from += 1000) {
                rig.src().update("UPDATE big SET pad = pad + 1 WHERE id BETWEEN ? AND ?", from, from + 999);
            }
        } else {
            rig.src().update("UPDATE big SET pad = pad + 1");
        }
        return (System.nanoTime() - t0) / 1_000_000;
    }

    // ---- 장면 C ---------------------------------------------------------------

    private void sceneC() throws Exception {
        System.out.println();
        System.out.println("   (C) 원본에 4개 스레드가 쉬지 않고 INSERT (15초) — 그동안 · 그 뒤의 진짜 지연");
        System.out.println("       시각(초)   진짜 지연(ms)   원본 INSERT 누계   레플리카 적용 누계");
        try (Truth truth = new Truth(source);
                Connection r = replica.getConnection()) {
            Sampler s = new Sampler(truth);
            long t0 = System.nanoTime();
            long stopAt = t0 + 15_000_000_000L;
            try (StaleLab.Noise noise = new StaleLab.Noise(source, 4, 0)) {
                while (System.nanoTime() < stopAt) {
                    Thread.sleep(3000);
                    printC(s, t0, noise.count(), r);
                }
            }
            long deadline = System.nanoTime() + 300_000_000_000L;
            while (System.nanoTime() < deadline) {
                Thread.sleep(3000);
                long lag = printC(s, t0, -1, r);
                if (lag == 0) {
                    break;
                }
            }
        }
        rig.awaitCaughtUp(300);
    }

    private long printC(Sampler s, long t0, long inserted, Connection r) throws SQLException {
        long lag = Math.round(s.truthMs());
        long applied;
        try (var st = r.createStatement();
                ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM noise")) {
            rs.next();
            applied = rs.getLong(1);
        }
        System.out.printf(
                "       %6.0f   %12s   %16s   %16s%n",
                (System.nanoTime() - t0) / 1e9,
                String.format("%,d", lag),
                inserted < 0 ? "(멈춤)" : String.format("%,d", inserted),
                String.format("%,d", applied));
        return lag;
    }

    // ---- 공통 -----------------------------------------------------------------

    private static void header() {
        System.out.println("       시각(초)  진짜 지연   SBS(초)   하트비트   PS 적용 중   PS 대기");
    }

    /** 원본에 20ms 마다 probe.v 를 올리고, 번호마다 커밋 응답 시각을 적는 스레드. */
    static final class Truth implements AutoCloseable {

        final long[] committedAt = new long[1 << 20];
        volatile long latest;
        final long base;
        private final Thread thread;
        private volatile boolean running = true;

        Truth(DataSource src) throws SQLException {
            Connection c = src.getConnection();
            c.setAutoCommit(true);
            PreparedStatement read = c.prepareStatement("SELECT v FROM probe WHERE id = 1");
            try (ResultSet rs = read.executeQuery()) {
                rs.next();
                base = rs.getLong(1);
            }
            latest = base;
            PreparedStatement ps = c.prepareStatement("UPDATE probe SET v = ? WHERE id = 1");
            thread = Thread.ofPlatform().daemon().name("truth").start(() -> {
                try (c) {
                    while (running) {
                        long v = latest + 1;
                        ps.setLong(1, v);
                        ps.executeUpdate();
                        committedAt[(int) (v - base)] = System.nanoTime();
                        latest = v;
                        Thread.sleep(20);
                    }
                } catch (SQLException | InterruptedException e) {
                    if (running) {
                        throw new IllegalStateException(e);
                    }
                }
            });
        }

        /** 레플리카에서 v 를 봤을 때의 진짜 지연(ms): 아직 못 본 가장 오래된 쓰기의 나이. */
        double lagMs(long seen, long now) {
            long last = latest;
            if (seen >= last) {
                return 0;
            }
            long t = committedAt[(int) (seen + 1 - base)];
            return t == 0 ? 0 : (now - t) / 1e6;
        }

        @Override
        public void close() throws InterruptedException {
            running = false;
            thread.join();
        }
    }

    /** 250ms 마다 정답과 계기 넷을 읽고, 0.5초 칸마다 한 줄씩 모은다. */
    final class Sampler {

        private final Truth truth;
        private final long t0 = System.nanoTime();
        private final List<String> rows = new ArrayList<>();
        private double maxTruth;
        private long maxSbs;
        private double maxHb;
        private double lastTruth;

        Sampler(Truth truth) {
            this.truth = truth;
        }

        double truthMs() throws SQLException {
            long v = rig.rep().queryForObject("SELECT v FROM probe WHERE id = 1", Long.class);
            lastTruth = truth.lagMs(v, System.nanoTime());
            return lastTruth;
        }

        double lastTruthMs() {
            return lastTruth;
        }

        void runFor(long ms, long rowEveryMs) throws Exception {
            long end = System.nanoTime() + ms * 1_000_000;
            long nextRow = System.nanoTime();
            while (System.nanoTime() < end) {
                double tr = truthMs();
                Long sbs = rig.secondsBehindSource();
                double hb = rig.heartbeatLagMicros() / 1000.0;
                double ap = rig.applyingLagMicros() / 1000.0;
                double qu = rig.queuedLagMicros() / 1000.0;
                maxTruth = Math.max(maxTruth, tr);
                maxSbs = Math.max(maxSbs, sbs == null ? 0 : sbs);
                maxHb = Math.max(maxHb, hb);
                if (System.nanoTime() >= nextRow) {
                    rows.add(String.format(
                            "       %6.1f  %9s   %7s   %8s   %10s   %7s",
                            (System.nanoTime() - t0) / 1e9,
                            f(tr),
                            sbs == null ? "NULL" : sbs.toString(),
                            f(hb),
                            f(ap),
                            f(qu)));
                    nextRow += rowEveryMs * 1_000_000;
                }
                Thread.sleep(250);
            }
        }

        void print() {
            rows.forEach(System.out::println);
        }

        void summary() {
            System.out.printf("     최댓값 — 진짜 지연 %s ms · SBS %d초 · 하트비트 %s ms%n", f(maxTruth), maxSbs, f(maxHb));
        }

        private String f(double ms) {
            return String.format("%,.0f", ms);
        }
    }
}
