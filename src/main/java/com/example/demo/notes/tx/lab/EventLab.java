package com.example.demo.notes.tx.lab;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** "주문 완료 메일"을 언제 보내야 하는지 보는 실험. 답은 커밋이 확정된 뒤다. */
@Service
@Profile("tx")
public class EventLab {

    public record OrderPlaced(String orderNo) {}

    private final ApplicationEventPublisher publisher;

    public EventLab(ApplicationEventPublisher publisher) {
        this.publisher = publisher;
    }

    @Transactional
    public void placeAndCommit(String orderNo) {
        publisher.publishEvent(new OrderPlaced(orderNo));
        System.out.println("    주문 메서드: 발행 후 계속 진행 (아직 커밋 전)");
    }

    @Transactional
    public void placeAndFail(String orderNo) {
        publisher.publishEvent(new OrderPlaced(orderNo));
        System.out.println("    주문 메서드: 발행 후 예외 → 롤백 예정");
        throw new IllegalStateException("결제 실패");
    }

    @Component
    @Profile("tx")
    static class Listeners {

        @EventListener
        void immediately(OrderPlaced e) {
            System.out.println("    [@EventListener]       " + e.orderNo() + " 발행 즉시 실행 (메일 발송!)");
        }

        @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
        void afterCommit(OrderPlaced e) {
            System.out.println("    [AFTER_COMMIT 리스너]   " + e.orderNo() + " 커밋 후 실행");
        }

        @TransactionalEventListener(phase = TransactionPhase.AFTER_ROLLBACK)
        void afterRollback(OrderPlaced e) {
            System.out.println("    [AFTER_ROLLBACK 리스너] " + e.orderNo() + " 롤백 후 실행");
        }
    }
}
