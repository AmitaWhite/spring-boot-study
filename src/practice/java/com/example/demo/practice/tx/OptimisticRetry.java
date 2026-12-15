package com.example.demo.practice.tx;

import java.util.concurrent.atomic.AtomicLong;

import org.springframework.stereotype.Component;

/**
 * 낙관적 잠금의 재시도. 재시도는 트랜잭션 "바깥"에 있어야 한다 — 실패한 트랜잭션은 이미 끝났고,
 * 다시 할 때는 새 트랜잭션으로 처음(읽기)부터 해야 하기 때문이다. 그래서 @Transactional 이 없는 별도 빈이다.
 */
@Component
public class OptimisticRetry {

    private final StockService service;
    private final AtomicLong retries = new AtomicLong();

    public OptimisticRetry(StockService service) {
        this.service = service;
    }

    /**
     * TODO 4-2: service.optimistic(id) 를 부르고, ObjectOptimisticLockingFailureException 이 나면
     * retries 를 하나 올리고 다시 부른다. 성공(true/false)을 돌려받을 때까지.
     */
    public boolean sell(long id) {
        throw new UnsupportedOperationException("TODO 4-2: OptimisticRetry.sell 을 채우세요");
    }

    public long retries() {
        return retries.get();
    }

    public void resetRetries() {
        retries.set(0);
    }
}
