package com.example.demo.notes.replication.lab;

import com.example.demo.notes.replication.common.Rig;
import com.example.demo.notes.replication.common.Stats;
import com.example.demo.notes.replication.common.Text;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 8절 — 옛 값을 막는 방법과 그 값.
 *
 * 사용자 20명이 각자 자기 줄을 고치고(쓰기 1번), 커밋 뒤 0 · 0.3 · 0.7 · 1.5초에 자기 줄을 읽는다(읽기 4번).
 * 방법마다 10바퀴 = 쓰기 200번 · 읽기 800번. 읽기마다 옛 값인지 · 걸린 시간 · 원본으로 갔는지를 센다.
 *
 *   레플리카만       언제나 레플리카
 *   원본만           언제나 원본
 *   원본 고정 N초    내가 쓴 뒤 N초 동안은 원본 (쿠키 · 세션에 쓴 시각을 들고 다니는 방식)
 *   GTID 대기        쓴 커밋의 GTID 를 받아 두고, 레플리카에서 그 GTID 가 적용될 때까지 최대 1초 기다렸다가 읽기
 *                    (1초 안에 안 되면 원본에서 읽기)
 *   버전 비교        쓴 버전 번호를 들고 다니다가, 레플리카에서 읽은 것이 더 작으면 원본에서 다시 읽기
 *
 * 두 조건: 쉬는 상태(지연 수 ms) · SOURCE_DELAY = 1 (레플리카가 언제나 1초 이상 늦음).
 */
@Component
@Profile("replication")
public class MitigateLab {

    static final long[] READ_AT_MS = {0, 300, 700, 1500};

    private final Rig rig;
    private final int users;
    private final int rounds;

    public MitigateLab(Rig rig, Environment env) {
        this.rig = rig;
        this.users = env.getProperty("rp.mitigate.users", Integer.class, 20);
        this.rounds = env.getProperty("rp.mitigate.rounds", Integer.class, 10);
    }

    enum Way {
        REPLICA("레플리카만"),
        SOURCE("원본만"),
        STICKY_05("원본 고정 0.5초"),
        STICKY_2("원본 고정 2초"),
        GTID("GTID 대기"),
        VERSION("버전 비교");

        final String label;

        Way(String label) {
            this.label = label;
        }
    }

    public void run() throws Exception {
        for (int u = 0; u < users; u++) {
            rig.src().update("INSERT INTO probe VALUES (?, 0)", 100 + u);
        }
        rig.awaitCaughtUp(10);
        System.out.println();
        System.out.printf(
                "== mitigate — 쓰고 0 · 0.3 · 0.7 · 1.5초에 읽기 (%d명 × %d바퀴, 방법마다 %d번)%n",
                users, rounds, users * rounds * READ_AT_MS.length);
        condition("쉬는 상태 (지연 수 ms)", 0);
        condition("SOURCE_DELAY = 1초", 1);
    }

    private void condition(String name, int delaySec) throws Exception {
        System.out.println();
        System.out.println("   " + name);
        System.out.println("   방법             옛 값          시점별 옛 값     p50(ms)   p99  원본행  초과");
        if (delaySec > 0) {
            rig.sourceDelay(delaySec);
        }
        try {
            for (Way w : Way.values()) {
                print(w, measure(w));
                rig.awaitCaughtUp(10 + delaySec);
            }
        } finally {
            if (delaySec > 0) {
                rig.sourceDelay(0);
                rig.awaitCaughtUp(30);
            }
        }
    }

    record Read(int at, boolean stale, double ms, boolean source, boolean timeout) {}

    private List<Read> measure(Way way) throws InterruptedException {
        ConcurrentLinkedQueue<Read> reads = new ConcurrentLinkedQueue<>();
        List<Thread> ts = new ArrayList<>();
        AtomicInteger failures = new AtomicInteger();
        for (int u = 0; u < users; u++) {
            int id = 100 + u;
            ts.add(Thread.ofVirtual().start(() -> {
                try {
                    long v = rig.src().queryForObject("SELECT v FROM probe WHERE id = ?", Long.class, id);
                    for (int r = 0; r < rounds; r++) {
                        v++;
                        String gtid = rig.writeWithGtid("UPDATE probe SET v = ? WHERE id = ?", v, id);
                        long wrote = System.nanoTime();
                        for (int i = 0; i < READ_AT_MS.length; i++) {
                            long at = wrote + READ_AT_MS[i] * 1_000_000;
                            long wait = at - System.nanoTime();
                            if (wait > 0) {
                                Thread.sleep(wait / 1_000_000, (int) (wait % 1_000_000));
                            }
                            reads.add(read(way, id, v, gtid, wrote, i));
                        }
                    }
                } catch (Exception e) {
                    failures.incrementAndGet();
                    e.printStackTrace();
                }
            }));
        }
        for (Thread t : ts) {
            t.join();
        }
        if (failures.get() > 0) {
            System.out.println("   (실패한 사용자 " + failures.get() + "명)");
        }
        return new ArrayList<>(reads);
    }

    private Read read(Way way, int id, long expected, String gtid, long wrote, int at) {
        JdbcTemplate src = rig.src();
        JdbcTemplate rep = rig.rep();
        String q = "SELECT v FROM probe WHERE id = ?";
        long t0 = System.nanoTime();
        long got;
        boolean fromSource = false;
        boolean timeout = false;
        switch (way) {
            case REPLICA -> got = rep.queryForObject(q, Long.class, id);
            case SOURCE -> {
                got = src.queryForObject(q, Long.class, id);
                fromSource = true;
            }
            case STICKY_05, STICKY_2 -> {
                long window = way == Way.STICKY_05 ? 500 : 2000;
                fromSource = (t0 - wrote) / 1_000_000 < window;
                got = (fromSource ? src : rep).queryForObject(q, Long.class, id);
            }
            case GTID -> {
                Integer w = rep.queryForObject("SELECT WAIT_FOR_EXECUTED_GTID_SET(?, 1)", Integer.class, gtid);
                timeout = w != null && w == 1;
                fromSource = timeout;
                got = (fromSource ? src : rep).queryForObject(q, Long.class, id);
            }
            default -> {
                got = rep.queryForObject(q, Long.class, id);
                if (got < expected) {
                    fromSource = true;
                    got = src.queryForObject(q, Long.class, id);
                }
            }
        }
        return new Read(at, got < expected, (System.nanoTime() - t0) / 1e6, fromSource, timeout);
    }

    private void print(Way w, List<Read> reads) {
        int n = reads.size();
        int stale = 0;
        int src = 0;
        int timeouts = 0;
        int[] staleAt = new int[READ_AT_MS.length];
        double[] ms = new double[n];
        int i = 0;
        for (Read r : reads) {
            ms[i++] = r.ms();
            if (r.stale()) {
                stale++;
                staleAt[r.at()]++;
            }
            src += r.source() ? 1 : 0;
            timeouts += r.timeout() ? 1 : 0;
        }
        double[] s = Stats.sorted(ms);
        StringBuilder at = new StringBuilder();
        for (int k = 0; k < staleAt.length; k++) {
            at.append(k == 0 ? "" : "·").append(staleAt[k]);
        }
        System.out.printf(
                "   %s %s %s %7.1f %6.0f %5.0f%% %5d%n",
                Text.pad(w.label, 16),
                Text.pad(String.format("%d/%d (%.0f%%)", stale, n, 100.0 * stale / n), 14),
                Text.pad(at.toString(), 16),
                Stats.pct(s, 50),
                Stats.pct(s, 99),
                100.0 * src / n,
                timeouts);
    }
}
