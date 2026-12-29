package com.example.demo.notes.tx.lab;

import com.example.demo.notes.tx.domain.StockRepository;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** 커넥션 풀과 트랜잭션의 관계를 보는 메서드들. sleep 은 "외부 API 호출" 같은 느린 일을 흉내 낸다. */
@Service
@Profile("tx")
public class PoolLab {

    private final StockRepository stocks;
    private final AuditService inner;
    private final TransactionTemplate tx;
    private final PoolStats pool;

    public PoolLab(StockRepository stocks, AuditService inner, TransactionTemplate tx, PoolStats pool) {
        this.stocks = stocks;
        this.inner = inner;
        this.tx = tx;
        this.pool = pool;
    }

    /** 트랜잭션을 연 뒤 DB 를 전혀 안 쓰고 잠만 잔다. 그동안 커넥션을 쥐고 있는지 사용 중 커넥션 수로 본다. */
    @Transactional
    public int idleInsideTx(long ms) {
        sleep(ms);
        return pool.active();
    }

    /** 바깥 트랜잭션(커넥션 1개)을 쥔 채 REQUIRES_NEW(커넥션 1개 더)를 부른다. */
    @Transactional
    public void outerThenRequiresNew(long holdMs) {
        stocks.count();
        sleep(holdMs);
        inner.requiresNewQuiet("안쪽");
    }

    /** 느린 외부 호출을 트랜잭션 "안"에서 한다. 기다리는 동안에도 트랜잭션이 열려 있다. */
    @Transactional
    public void slowCallInsideTx(long ms) {
        stocks.count();
        sleep(ms);
        stocks.count();
    }

    /** 느린 외부 호출을 트랜잭션 "밖"에서 하고, DB 작업만 짧은 트랜잭션으로 감싼다. */
    public void slowCallOutsideTx(long ms) {
        sleep(ms);
        tx.executeWithoutResult(status -> stocks.count());
    }

    static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
