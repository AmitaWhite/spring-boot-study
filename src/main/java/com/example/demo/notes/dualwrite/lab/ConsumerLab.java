package com.example.demo.notes.dualwrite.lab;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;

import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.demo.notes.dualwrite.common.Schema;

/**
 * consumer — 같은 메시지가 두 번 오면 (최소 한 번 전달) 받는 쪽은 어떻게 한 번만 처리하나.
 *
 * "포인트 10 적립" 메시지 2000건. 사용자 20명.
 * 10% 는 나중에 한 번 더 온다(처리하고 응답(ack)을 못 보낸 경우 → 브로커가 다시 보냄).
 * 10% 는 거의 동시에 두 번 온다(소비자 두 대가 같은 메시지를 받은 경우).
 */
@Component
@Profile("dualwrite")
public class ConsumerLab {

    private static final int MESSAGES = 2000;
    private static final int USERS = 20;
    private static final int POINT = 10;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    public ConsumerLab(JdbcTemplate jdbc, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.tx = tx;
    }

    enum Way {
        NONE("① 그냥 처리"),
        CHECK_THEN_ACT("② 처리 기록 먼저 조회"),
        UNIQUE_FIRST("③ 유니크 키 먼저 INSERT");

        final String label;

        Way(String label) {
            this.label = label;
        }
    }

    /** 배달 한 번: 메시지 ID, 동시에 두 개 배달인지. */
    record Delivery(int messageId, boolean concurrentPair) {
    }

    public void run() throws Exception {
        List<Delivery> plan = plan();
        long deliveries = plan.stream().mapToLong(d -> d.concurrentPair ? 2 : 1).sum();
        System.out.println("\n== consumer — 같은 메시지가 두 번 와도 한 번만 처리하기");
        System.out.printf("   메시지 %d건(+%d점) · 배달 %d번 · 나중에 다시 옴 10%% · 동시에 두 번 10%%%n",
                MESSAGES, POINT, deliveries);
        System.out.printf("   정답 잔액 합계 = %d%n", (long) MESSAGES * POINT);
        System.out.println("  처리 방식                   잔액 합계   더 준 포인트   걸러 낸 중복");
        for (Way way : Way.values()) {
            Schema.truncate(jdbc, "points", "processed_message", "processed_log");
            List<Object[]> users = new ArrayList<>();
            for (long u = 1; u <= USERS; u++) {
                users.add(new Object[] { u });
            }
            jdbc.batchUpdate("INSERT INTO points (user_id, balance) VALUES (?, 0)", users);

            AtomicLong skipped = new AtomicLong();
            ExecutorService pool = Executors.newFixedThreadPool(8);
            List<Future<?>> fs = new ArrayList<>();
            for (Delivery d : plan) {
                fs.add(pool.submit(() -> {
                    if (!d.concurrentPair) {
                        handle(way, d.messageId, skipped);
                        return null;
                    }
                    CountDownLatch go = new CountDownLatch(1);
                    Thread a = Thread.ofVirtual().start(() -> await(go, () -> handle(way, d.messageId, skipped)));
                    Thread b = Thread.ofVirtual().start(() -> await(go, () -> handle(way, d.messageId, skipped)));
                    go.countDown();
                    a.join();
                    b.join();
                    return null;
                }));
            }
            for (Future<?> f : fs) {
                f.get();
            }
            pool.shutdown();
            Long total = jdbc.queryForObject("SELECT SUM(balance) FROM points", Long.class);
            long over = total - (long) MESSAGES * POINT;
            System.out.printf("  %s %9d %14d %14d%n", Text.pad(way.label, 26), total, over, skipped.get());
        }
    }

    private void handle(Way way, int messageId, AtomicLong skipped) {
        String id = "msg-" + messageId;
        long user = messageId % USERS + 1;
        try {
            tx.executeWithoutResult(s -> {
                switch (way) {
                    case NONE -> addPoint(user);
                    case CHECK_THEN_ACT -> {
                        Integer seen = jdbc.queryForObject(
                                "SELECT COUNT(*) FROM processed_log WHERE message_id = ?", Integer.class, id);
                        if (seen != null && seen > 0) {
                            skipped.incrementAndGet();
                            return;
                        }
                        addPoint(user);
                        jdbc.update("INSERT INTO processed_log (message_id) VALUES (?)", id);
                    }
                    case UNIQUE_FIRST -> {
                        // 같은 ID 가 이미 있으면 여기서 예외 → 이 트랜잭션 전체 롤백 → 적립도 안 됨
                        jdbc.update("INSERT INTO processed_message (message_id) VALUES (?)", id);
                        addPoint(user);
                    }
                }
            });
        } catch (DataIntegrityViolationException dup) {
            skipped.incrementAndGet(); // 이미 처리한 메시지. 성공으로 보고 ack
        }
    }

    /** 적립 + 실제 일(외부 조회 등)을 2ms 로 흉내. */
    private void addPoint(long user) {
        sleep(2);
        jdbc.update("UPDATE points SET balance = balance + ? WHERE user_id = ?", POINT, user);
    }

    private List<Delivery> plan() {
        Random rnd = new Random(29);
        List<Delivery> first = new ArrayList<>();
        List<Delivery> later = new ArrayList<>();
        for (int m = 1; m <= MESSAGES; m++) {
            double r = rnd.nextDouble();
            first.add(new Delivery(m, r < 0.1));
            if (r >= 0.1 && r < 0.2) {
                later.add(new Delivery(m, false));
            }
        }
        first.addAll(later);
        return first;
    }

    private static void await(CountDownLatch go, Runnable r) {
        try {
            go.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        r.run();
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
