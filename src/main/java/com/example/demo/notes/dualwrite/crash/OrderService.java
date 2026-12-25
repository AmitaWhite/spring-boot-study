package com.example.demo.notes.dualwrite.crash;

import com.example.demo.notes.dualwrite.common.BrokerClient;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 주문 하나 = DB 에 주문 저장 + 브로커에 "주문됨" 메시지. 이 둘을 세 가지 방식으로.
 *
 * work(): 주문 저장 뒤 같은 트랜잭션에서 하는 나머지 일(재고 차감, 포인트 적립 …)을 sleep 으로 흉내.
 * fail:   결제 실패 같은 이유로 마지막에 예외 → 롤백.
 */
@Service
@Profile("dwchild")
public class OrderService {

    /** 커밋된 뒤에 보낼 메시지 (AFTER_COMMIT 리스너가 받는다). */
    public record OrderPlaced(long orderId) {}

    private final JdbcTemplate jdbc;
    private final BrokerClient broker;
    private final ApplicationEventPublisher events;
    private final long workMs;

    public OrderService(
            JdbcTemplate jdbc,
            BrokerClient broker,
            ApplicationEventPublisher events,
            org.springframework.core.env.Environment env) {
        this.jdbc = jdbc;
        this.broker = broker;
        this.events = events;
        this.workMs = env.getProperty("dw.work-ms", Long.class, 5L);
    }

    /** ① 트랜잭션 안에서 바로 보낸다. */
    @Transactional
    public void inside(long id, boolean fail) {
        insertOrder(id);
        broker.publish(String.valueOf(id));
        work();
        failIf(fail);
    }

    /** ② 커밋된 뒤에 보낸다 (@TransactionalEventListener AFTER_COMMIT). */
    @Transactional
    public void afterCommit(long id, boolean fail) {
        insertOrder(id);
        work();
        events.publishEvent(new OrderPlaced(id));
        failIf(fail);
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onCommitted(OrderPlaced e) {
        broker.publish(String.valueOf(e.orderId()));
    }

    /** ③ 아웃박스: 같은 트랜잭션에서 outbox 에 적기만 한다. 보내는 건 릴레이가. */
    @Transactional
    public void outbox(long id, boolean fail) {
        insertOrder(id);
        jdbc.update("INSERT INTO outbox (aggregate_id, payload, status) VALUES (?, ?, 'NEW')", id, String.valueOf(id));
        work();
        failIf(fail);
    }

    private void insertOrder(long id) {
        jdbc.update("INSERT INTO orders (id, item) VALUES (?, ?)", id, "커피-" + id);
    }

    private void work() {
        try {
            Thread.sleep(workMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void failIf(boolean fail) {
        if (fail) {
            throw new PaymentFailed();
        }
    }

    /** 결제 실패 흉내. 런타임 예외라 롤백된다. */
    public static class PaymentFailed extends RuntimeException {
        public PaymentFailed() {
            super("결제 실패", null, false, false);
        }
    }
}
