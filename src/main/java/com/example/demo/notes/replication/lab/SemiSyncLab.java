package com.example.demo.notes.replication.lab;

import com.example.demo.notes.replication.common.Rig;
import com.example.demo.notes.replication.common.Stats;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 9절 — 세미 동기(반동기) 복제를 켜면 방금 쓴 걸 읽을 수 있나.
 *
 * 세미 동기: 원본이 커밋을 마치기 전에 레플리카 하나가 "받았다"(relay log 에 썼다)고 답할 때까지 기다린다.
 * "적용했다"까지 기다리는 것은 아니다. 그래서
 *   (A) 비동기 vs 세미 동기: 커밋 시간 · 바로 읽기에서 옛 값 비율
 *   (B) 세미 동기 + 레플리카 적용 스레드 멈춤: 커밋은 그대로 되고, 레플리카는 계속 옛 값
 *   (C) 세미 동기 + 레플리카 받는 스레드(IO) 멈춤: 아무도 "받았다"고 답하지 않으면 원본 커밋이 기다린다
 * 플러그인은 mysql:8.0 이미지에 들어 있다(다운로드 없음). 끝나면 끄고 지운다.
 */
@Component
@Profile("replication")
public class SemiSyncLab {

    static final int N = 2000;

    private final Rig rig;
    private final DataSource source;
    private final DataSource replica;

    public SemiSyncLab(Rig rig, @Qualifier("source") DataSource source, @Qualifier("replica") DataSource replica) {
        this.rig = rig;
        this.source = source;
        this.replica = replica;
    }

    public void run() throws Exception {
        System.out.println();
        System.out.println("== semisync — 세미 동기 복제는 무엇을 기다리나");
        System.out.printf("   (A) 커밋 %,d번 · 커밋 직후 레플리카를 한 번 읽기%n", N);
        System.out.println("   방식           커밋 p50   p99 (ms)   바로 읽기에서 옛 값");
        measure("비동기");
        enable();
        try {
            measure("세미 동기");
            System.out.printf(
                    "       세미 동기 상태: %s · 세미 동기로 붙은 레플리카 %s대%n",
                    status("Rpl_semi_sync_source_status"), status("Rpl_semi_sync_source_clients"));
            stalledApplier();
            stalledReceiver();
        } finally {
            disable();
        }
    }

    private void measure(String name) throws SQLException {
        try (Connection s = source.getConnection();
                Connection r = replica.getConnection();
                PreparedStatement w = s.prepareStatement("UPDATE probe SET v = ? WHERE id = 1");
                PreparedStatement q = r.prepareStatement("SELECT v FROM probe WHERE id = 1")) {
            long v = readV(q);
            double[] ms = new double[N];
            int stale = 0;
            for (int i = 0; i < N; i++) {
                w.setLong(1, ++v);
                long t0 = System.nanoTime();
                w.executeUpdate();
                ms[i] = (System.nanoTime() - t0) / 1e6;
                if (readV(q) < v) {
                    stale++;
                }
                while (readV(q) < v) {
                    Thread.onSpinWait();
                }
            }
            double[] sorted = Stats.sorted(ms);
            System.out.printf(
                    "   %-11s %8.2f %7.2f        %s%n",
                    name, Stats.pct(sorted, 50), Stats.pct(sorted, 99), Stats.ratio(stale, N));
        }
    }

    private void stalledApplier() throws SQLException {
        System.out.println();
        System.out.println("   (B) 세미 동기 + 레플리카 적용 스레드 멈춤 — 커밋 50번");
        long ackBefore = statusLong("Rpl_semi_sync_source_yes_tx");
        rig.stopApplier();
        try (Connection s = source.getConnection();
                Connection r = replica.getConnection();
                PreparedStatement w = s.prepareStatement("UPDATE probe SET v = ? WHERE id = 1");
                PreparedStatement q = r.prepareStatement("SELECT v FROM probe WHERE id = 1")) {
            long v = rig.src().queryForObject("SELECT v FROM probe WHERE id = 1", Long.class);
            double[] ms = new double[50];
            int stale = 0;
            for (int i = 0; i < 50; i++) {
                w.setLong(1, ++v);
                long t0 = System.nanoTime();
                w.executeUpdate();
                ms[i] = (System.nanoTime() - t0) / 1e6;
                stale += readV(q) < v ? 1 : 0;
            }
            double[] sorted = Stats.sorted(ms);
            System.out.printf(
                    "   커밋 p50 %.2f ms · 최대 %.2f ms%n   레플리카가 \"받았다\"고 답한 커밋 %d · 레플리카 읽기 옛 값 %d/50%n",
                    Stats.pct(sorted, 50),
                    sorted[sorted.length - 1],
                    statusLong("Rpl_semi_sync_source_yes_tx") - ackBefore,
                    stale);
        } finally {
            rig.startApplier();
            rig.awaitCaughtUp(30);
        }
    }

    private void stalledReceiver() {
        System.out.println();
        System.out.println("   (C) 세미 동기 + 레플리카 받는 스레드(IO) 멈춤 — 커밋 3번");
        JdbcTemplate rep = rig.rep();
        rep.execute("STOP REPLICA IO_THREAD");
        try {
            for (int i = 0; i < 3; i++) {
                long t0 = System.nanoTime();
                rig.src().update("UPDATE probe SET v = v + 1 WHERE id = 1");
                System.out.printf(
                        "   커밋 %d: %,.0f ms · 세미 동기 상태 %s%n",
                        i + 1, (System.nanoTime() - t0) / 1e6, status("Rpl_semi_sync_source_status"));
            }
        } finally {
            rep.execute("START REPLICA IO_THREAD");
            rig.awaitCaughtUp(30);
        }
    }

    private static long readV(PreparedStatement q) throws SQLException {
        try (ResultSet rs = q.executeQuery()) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private String status(String name) {
        return rig.src().queryForList("SHOW GLOBAL STATUS LIKE ?", name).stream()
                .map(m -> String.valueOf(m.get("Value")))
                .findFirst()
                .orElse("?");
    }

    private long statusLong(String name) {
        return Long.parseLong(status(name));
    }

    // ---- 켜기 · 끄기 -----------------------------------------------------------

    private void enable() {
        JdbcTemplate src = rig.src();
        JdbcTemplate rep = rig.rep();
        if (!installed(src, "rpl_semi_sync_source")) {
            src.execute("INSTALL PLUGIN rpl_semi_sync_source SONAME 'semisync_source.so'");
        }
        src.execute("SET GLOBAL rpl_semi_sync_source_enabled = 1");
        rep.execute("SET GLOBAL super_read_only = OFF");
        if (!installed(rep, "rpl_semi_sync_replica")) {
            rep.execute("INSTALL PLUGIN rpl_semi_sync_replica SONAME 'semisync_replica.so'");
        }
        rep.execute("SET GLOBAL rpl_semi_sync_replica_enabled = 1");
        rep.execute("SET GLOBAL super_read_only = ON");
        rep.execute("STOP REPLICA IO_THREAD");
        rep.execute("START REPLICA IO_THREAD");
        long until = System.nanoTime() + 10_000_000_000L;
        while (System.nanoTime() < until && !"ON".equals(status("Rpl_semi_sync_source_status"))) {
            rig.src().update("UPDATE probe SET v = v WHERE id = 1");
            sleep(100);
        }
    }

    private void disable() {
        JdbcTemplate src = rig.src();
        JdbcTemplate rep = rig.rep();
        src.execute("SET GLOBAL rpl_semi_sync_source_enabled = 0");
        rep.execute("SET GLOBAL super_read_only = OFF");
        rep.execute("STOP REPLICA IO_THREAD");
        if (installed(rep, "rpl_semi_sync_replica")) {
            rep.execute("SET GLOBAL rpl_semi_sync_replica_enabled = 0");
            rep.execute("UNINSTALL PLUGIN rpl_semi_sync_replica");
        }
        // 레플리카의 받는 스레드가 멈춘 동안 원본 플러그인을 지운다. 원본 쪽 전송 스레드가 정리될 때까지 잠깐 걸릴 수 있다.
        long until = System.nanoTime() + 30_000_000_000L;
        while (installed(src, "rpl_semi_sync_source")) {
            try {
                src.execute("UNINSTALL PLUGIN rpl_semi_sync_source");
            } catch (org.springframework.dao.DataAccessException e) {
                if (System.nanoTime() > until) {
                    throw e;
                }
                // 원본의 전송 스레드는 다음 이벤트를 보내려다 연결이 끊긴 걸 알아챈다. 한 줄 써서 깨운다.
                src.update("INSERT INTO noise (v) VALUES (0)");
                sleep(500);
            }
        }
        rep.execute("START REPLICA IO_THREAD");
        rep.execute("SET GLOBAL super_read_only = ON");
        rig.awaitCaughtUp(30);
        System.out.println("   (세미 동기를 끄고 플러그인을 지웠다)");
    }

    private static boolean installed(JdbcTemplate jdbc, String name) {
        Integer n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.PLUGINS WHERE PLUGIN_NAME = ? AND PLUGIN_STATUS = 'ACTIVE'",
                Integer.class,
                name);
        return n != null && n > 0;
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
