package com.example.demo.notes.replication.common;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 실험 장치를 다루는 손잡이 모음.
 *
 * - 레플리카 적용 멈추기 · 다시 돌리기 (STOP/START REPLICA SQL_THREAD)
 * - 레플리카 CPU 줄이기 (docker update --cpus) — 지연을 일부러 만드는 주 장치
 * - 지연을 재는 세 계기: Seconds_Behind_Source · 하트비트 · performance_schema
 * - 다 따라잡을 때까지 기다리기 (WAIT_FOR_EXECUTED_GTID_SET)
 *
 * 시각 비교는 언제나 MySQL 시계끼리만 한다. 두 컨테이너는 같은 OrbStack VM 의 시계를 쓴다.
 * JVM(macOS) 시계와 MySQL(VM) 시계를 서로 빼지 않는다.
 */
@Component
@Profile("replication")
public class Rig {

    public static final String REPLICA_CONTAINER = "rp-replica";

    private final JdbcTemplate src;
    private final JdbcTemplate rep;

    public Rig(JdbcTemplate src, @Qualifier("replicaJdbc") JdbcTemplate rep) {
        this.src = src;
        this.rep = rep;
    }

    // ---- 레플리카 적용 스레드 --------------------------------------------------

    public void stopApplier() {
        rep.execute("STOP REPLICA SQL_THREAD");
    }

    public void startApplier() {
        rep.execute("START REPLICA SQL_THREAD");
    }

    /** 원본이 지금까지 커밋한 것을 레플리카가 다 적용할 때까지 기다린다. */
    public void awaitCaughtUp(int timeoutSec) {
        String gtid = src.queryForObject("SELECT @@GLOBAL.gtid_executed", String.class);
        Integer r = rep.queryForObject("SELECT WAIT_FOR_EXECUTED_GTID_SET(?, ?)", Integer.class, gtid, timeoutSec);
        if (r == null || r != 0) {
            throw new IllegalStateException("레플리카가 " + timeoutSec + "초 안에 따라잡지 못했다");
        }
    }

    // ---- 레플리카 CPU (docker update) -----------------------------------------

    /** 레플리카 컨테이너의 CPU 를 cpus 개로 제한한다. 0 이하면 제한을 푼다. */
    public void replicaCpus(double cpus) {
        List<String> cmd = cpus > 0
                ? List.of("docker", "update", "--cpus", String.valueOf(cpus), REPLICA_CONTAINER)
                : List.of("docker", "update", "--cpu-quota", "-1", REPLICA_CONTAINER);
        try {
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            String out = new String(p.getInputStream().readAllBytes());
            if (p.waitFor() != 0) {
                throw new IllegalStateException("docker update 실패: " + out);
            }
        } catch (IOException e) {
            throw new IllegalStateException("docker 명령을 못 찾았다", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    // ---- 지연 계기 -------------------------------------------------------------

    /** SHOW REPLICA STATUS 의 Seconds_Behind_Source. 적용이 멈춰 있으면 null 일 수 있다. */
    public Long secondsBehindSource() {
        List<Map<String, Object>> rows = rep.queryForList("SHOW REPLICA STATUS");
        if (rows.isEmpty()) {
            return null;
        }
        Object v = rows.get(0).get("Seconds_Behind_Source");
        return v == null ? null : ((Number) v).longValue();
    }

    /** 하트비트 지연(µs): 레플리카 시계로 지금 − 레플리카에 보이는 마지막 하트비트 시각. */
    public long heartbeatLagMicros() {
        Long v = rep.queryForObject(
                "SELECT TIMESTAMPDIFF(MICROSECOND, ts, NOW(6)) FROM heartbeat WHERE id = 1", Long.class);
        return v == null ? -1 : v;
    }

    /**
     * performance_schema 지연(µs). 지금 적용 중인 트랜잭션이 있으면 "지금 − 그 트랜잭션의 원본 커밋 시각",
     * 없으면 0. 적용이 멈춰 있으면 적용 중인 것이 없어서 0 이 나온다(이것도 계기의 성질이다).
     */
    public long applyingLagMicros() {
        Long v = rep.queryForObject("""
                SELECT COALESCE(MAX(TIMESTAMPDIFF(MICROSECOND,
                         APPLYING_TRANSACTION_ORIGINAL_COMMIT_TIMESTAMP, NOW(6))), 0)
                  FROM performance_schema.replication_applier_status_by_worker
                 WHERE APPLYING_TRANSACTION <> ''""", Long.class);
        return v == null ? 0 : v;
    }

    /**
     * 받아 놓고(relay log) 아직 적용하지 못한 것이 있으면 "지금 − 마지막으로 적용한 트랜잭션의 원본 커밋 시각".
     * 없으면 0. 원본이 쉬지 않고 쓰는 동안에만 의미가 있다.
     */
    public long queuedLagMicros() {
        Long v = rep.queryForObject("""
                SELECT IF(GTID_SUBSET(c.RECEIVED_TRANSACTION_SET, @@GLOBAL.gtid_executed), 0,
                          TIMESTAMPDIFF(MICROSECOND, (SELECT MAX(LAST_APPLIED_TRANSACTION_ORIGINAL_COMMIT_TIMESTAMP)
                                 FROM performance_schema.replication_applier_status_by_worker), NOW(6)))
                  FROM performance_schema.replication_connection_status c""", Long.class);
        return v == null ? 0 : v;
    }

    // ---- 내 쓰기의 GTID ----------------------------------------------------------

    /**
     * 원본에 자동 커밋으로 한 문장을 쓰고, 그 커밋에 붙은 GTID 를 돌려준다.
     * session_track_gtids = OWN_GTID 를 켜면 서버가 커밋 응답(OK 패킷)에 GTID 를 실어 보낸다.
     * Connector/J 의 ServerSessionStateController 로 그 값을 꺼낸다. 남의 커밋은 섞이지 않는다.
     */
    public String writeWithGtid(String sql, Object... args) {
        return src.execute((java.sql.Connection con) -> {
            try (var set = con.createStatement()) {
                set.execute("SET SESSION session_track_gtids = OWN_GTID");
            }
            try (var ps = con.prepareStatement(sql)) {
                for (int i = 0; i < args.length; i++) {
                    ps.setObject(i + 1, args[i]);
                }
                ps.executeUpdate();
            }
            var changes = con.unwrap(com.mysql.cj.MysqlConnection.class)
                    .getServerSessionStateController()
                    .getSessionStateChanges();
            if (changes != null) {
                for (var ch : changes.getSessionStateChangesList()) {
                    if (ch.getType() == com.mysql.cj.protocol.ServerSessionStateController.SESSION_TRACK_GTIDS) {
                        return ch.getValues().get(0);
                    }
                }
            }
            throw new IllegalStateException("커밋 응답에 GTID 가 없다");
        });
    }

    /** SOURCE_DELAY 를 바꾼다(초). 적용 스레드를 잠깐 멈췄다 다시 돌린다. */
    public void sourceDelay(int seconds) {
        rep.execute("STOP REPLICA SQL_THREAD");
        rep.execute("CHANGE REPLICATION SOURCE TO SOURCE_DELAY = " + seconds);
        rep.execute("START REPLICA SQL_THREAD");
    }

    public JdbcTemplate src() {
        return src;
    }

    public JdbcTemplate rep() {
        return rep;
    }
}
