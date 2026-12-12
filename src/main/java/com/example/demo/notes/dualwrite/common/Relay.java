package com.example.demo.notes.dualwrite.common;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 아웃박스 릴레이: outbox 에서 NEW 인 행을 몇 개 집어 브로커로 보내고 SENT 로 바꾼다.
 *
 * 한 묶음 = 트랜잭션 하나: 집기 → 보내기 → SENT 표시 → 커밋.
 * 보낸 뒤 커밋 전에 죽으면 그 묶음은 NEW 로 남아 다음에 "또" 보내진다 (최소 한 번).
 */
public final class Relay {

    /** 집을 때 잠그는 방식. */
    public enum Mode {
        /** 잠그지 않고 읽기만 — 여러 워커가 같은 행을 집는다. */
        NOLOCK(""),
        /** FOR UPDATE — 같은 행을 집으려는 워커는 앞 워커가 커밋할 때까지 기다린다. */
        FORUPDATE(" FOR UPDATE"),
        /** FOR UPDATE SKIP LOCKED — 잠긴 행은 건너뛰고 다음 행을 집는다. */
        SKIPLOCKED(" FOR UPDATE SKIP LOCKED");

        final String suffix;

        Mode(String suffix) {
            this.suffix = suffix;
        }
    }

    /** 지금 묶음이 어느 단계인가 — 실패가 "보내기 전"인지 "보낸 뒤"인지 가르는 데 쓴다 (deadlock 실험). */
    public static final ThreadLocal<String> PHASE = ThreadLocal.withInitial(() -> "");

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final BrokerClient broker;
    private final Mode mode;
    private final int batch;

    public Relay(JdbcTemplate jdbc, TransactionTemplate tx, BrokerClient broker, Mode mode, int batch) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.broker = broker;
        this.mode = mode;
        this.batch = batch;
    }

    /** 한 묶음 처리하고 보낸 건수를 돌려준다. 0 이면 집을 게 없었다. */
    public int pollOnce() {
        Integer sent = tx.execute(status -> {
            PHASE.set("pick");
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT id, payload FROM outbox WHERE status = 'NEW' ORDER BY id LIMIT " + batch
                            + mode.suffix);
            for (Map<String, Object> row : rows) {
                PHASE.set("sent"); // 한 건이라도 보내기 시작하면 "보낸 뒤"
                broker.publish((String) row.get("payload"));
            }
            if (!rows.isEmpty()) {
                String ids = rows.stream().map(r -> String.valueOf(r.get("id")))
                        .collect(Collectors.joining(","));
                jdbc.update("UPDATE outbox SET status = 'SENT' WHERE id IN (" + ids + ")");
            }
            return rows.size();
        });
        return sent == null ? 0 : sent;
    }

    /** 아직 안 보낸 행 수 (잠그지 않고 센다). */
    public int pending() {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM outbox WHERE status = 'NEW'", Integer.class);
        return n == null ? 0 : n;
    }
}
