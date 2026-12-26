package com.example.demo.notes.kafka.app;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 흔한 모양의 리스너. 메서드가 끝나면(예외 없이) 처리가 끝난 것으로 본다. 커밋은 리스너 컨테이너가 한다.
 *
 * lab.mode
 * - plain(기본): lab.workMs 만큼 일하고 done.
 * - async: 일을 스레드 하나짜리 실행기에 넘기고 바로 돌아온다(handed). 일은 나중에 done.
 * - dedup: 값(메시지 ID)을 유니크 키 표에 먼저 넣고, 같은 트랜잭션에서 total 을 1 올린다. 중복이면 dup.
 * lab.failValue 와 값이 같으면 매번 예외를 던진다(fail).
 */
@Component
@ConditionalOnExpression("'${lab.role:consume}' == 'consume' and '${lab.mode:plain}' != 'ackFirst'")
public class Work {

    private final String mode;
    private final long workMs;
    private final String failValue;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final ExecutorService exec = Executors.newSingleThreadExecutor(r -> new Thread(r, "async-worker"));

    public Work(
            @Value("${lab.mode:plain}") String mode,
            @Value("${lab.workMs:0}") long workMs,
            @Value("${lab.failValue:}") String failValue,
            JdbcTemplate jdbc,
            TransactionTemplate tx) {
        this.mode = mode;
        this.workMs = workMs;
        this.failValue = failValue;
        this.jdbc = jdbc;
        this.tx = tx;
        if (mode.equals("dedup")) {
            jdbc.execute("CREATE TABLE IF NOT EXISTS processed (msg_id VARCHAR(64) PRIMARY KEY)");
            jdbc.execute("CREATE TABLE IF NOT EXISTS total (id INT PRIMARY KEY, n INT)");
            jdbc.execute("MERGE INTO total KEY (id) VALUES (1, COALESCE((SELECT n FROM total WHERE id = 1), 0))");
        }
    }

    @KafkaListener(id = "lab", topics = "${lab.topic}", groupId = "${lab.group}")
    public void on(ConsumerRecord<String, Object> r) {
        String v = String.valueOf(r.value());
        LabApp.ev("start", r.partition(), r.offset(), r.key(), v, "");
        if (!failValue.isEmpty() && v.equals(failValue)) {
            LabApp.ev("fail", r.partition(), r.offset(), r.key(), v, "");
            throw new IllegalStateException("처리 실패: " + v);
        }
        switch (mode) {
            case "async" -> {
                exec.submit(() -> {
                    LabApp.sleep(workMs);
                    LabApp.ev("done", r.partition(), r.offset(), r.key(), v, "");
                });
                LabApp.ev("handed", r.partition(), r.offset(), r.key(), v, "");
            }
            case "dedup" -> {
                Boolean fresh = tx.execute(s -> {
                    try {
                        jdbc.update("INSERT INTO processed (msg_id) VALUES (?)", v);
                    } catch (DuplicateKeyException e) {
                        s.setRollbackOnly();
                        return false;
                    }
                    LabApp.sleep(workMs);
                    jdbc.update("UPDATE total SET n = n + 1 WHERE id = 1");
                    return true;
                });
                LabApp.ev(Boolean.TRUE.equals(fresh) ? "done" : "dup", r.partition(), r.offset(), r.key(), v, "");
            }
            default -> {
                LabApp.sleep(workMs);
                LabApp.ev("done", r.partition(), r.offset(), r.key(), v, "");
            }
        }
    }
}
