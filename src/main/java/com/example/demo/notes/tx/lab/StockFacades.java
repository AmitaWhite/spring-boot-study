package com.example.demo.notes.tx.lab;

import java.util.concurrent.atomic.AtomicLong;

import org.springframework.context.annotation.Profile;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Component;

/** 트랜잭션 "바깥"에서 감싸는 쪽. 잠금 · 재시도는 트랜잭션보다 바깥에 있어야 의미가 있다. */
@Component
@Profile("tx")
public class StockFacades {

    private final StockService service;
    final AtomicLong optimisticRetries = new AtomicLong();

    public StockFacades(StockService service) {
        this.service = service;
    }

    /** ③ synchronized 를 트랜잭션 바깥에: 잠금 → (트랜잭션 시작 → 커밋) → 잠금 해제. JVM 하나에서만 맞다. */
    public synchronized boolean synchronizedOutsideTx(long id) {
        return service.naive(id);
    }

    /** ⑤ 낙관적 잠금 + 재시도. 충돌하면 처음부터(새 트랜잭션으로) 다시. */
    public boolean optimisticWithRetry(long id) {
        while (true) {
            try {
                return service.optimistic(id);
            } catch (ObjectOptimisticLockingFailureException e) {
                optimisticRetries.incrementAndGet();
            }
        }
    }
}
