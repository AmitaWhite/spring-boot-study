package com.example.demo.notes.tx.lab;

import com.example.demo.notes.tx.domain.Stock;
import com.example.demo.notes.tx.domain.StockRepository;
import com.example.demo.notes.tx.domain.VersionedStock;
import com.example.demo.notes.tx.domain.VersionedStockRepository;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 재고 하나 팔기 — 같은 일을 잠금 전략만 바꿔 여섯 가지로 만든다(③과 ⑤의 재시도는 StockFacades). */
@Service
@Profile("tx")
public class StockService {

    private final StockRepository stocks;
    private final VersionedStockRepository versioned;

    public StockService(StockRepository stocks, VersionedStockRepository versioned) {
        this.stocks = stocks;
        this.versioned = versioned;
    }

    /** ① 잠금 없음: 아무 잠금 없이 읽고 → 자바에서 빼고 → 커밋 때 UPDATE 한다. */
    @Transactional
    public boolean naive(long id) {
        Stock stock = stocks.findById(id).orElseThrow();
        return stock.decrease();
    }

    /**
     * ② synchronized (tx 안): @Transactional 메서드에 synchronized 를 붙인다. 맞을 것 같지만 초과 판매를 못 막는 함정이다.
     * 프록시가 트랜잭션을 시작한 "다음"에 이 메서드에 들어오고, 이 메서드가 끝난 "다음"에 커밋한다.
     * 즉 잠금이 풀린 뒤 커밋하기까지의 틈에 다른 스레드가 들어와 아직 커밋 안 된(=옛) 값을 읽는다.
     */
    @Transactional
    public synchronized boolean synchronizedInsideTx(long id) {
        Stock stock = stocks.findById(id).orElseThrow();
        return stock.decrease();
    }

    /** ④ 비관적 FOR UPDATE: select ... for update 로 읽을 때부터 행을 잠근다. */
    @Transactional
    public boolean pessimistic(long id) {
        Stock stock = stocks.findByIdForUpdate(id).orElseThrow();
        return stock.decrease();
    }

    /** ⑤ 낙관적 @Version: 잠그지 않고 커밋할 때 "그사이 누가 바꿨나"를 검사한다. 충돌 시 재시도는 부르는 쪽(StockFacades)이 한다. */
    @Transactional
    public boolean optimistic(long id) {
        VersionedStock stock = versioned.findById(id).orElseThrow();
        return stock.decrease();
    }

    /** ⑥ 원자적 UPDATE: update ... set quantity = quantity - 1 where quantity > 0 — 읽기와 쓰기를 DB 한 문장으로 한다. */
    @Transactional
    public boolean atomicUpdate(long id) {
        return stocks.decreaseIfAvailable(id) == 1;
    }
}
