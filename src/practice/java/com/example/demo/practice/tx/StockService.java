package com.example.demo.practice.tx;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 재고 하나 팔기 — 같은 일을 잠금 전략만 바꿔 여러 가지로 만든다. 성공하면 true, 품절이면 false. */
@Service
public class StockService {

    private final StockRepository stocks;
    private final OptimisticStockRepository optimisticStocks;

    public StockService(StockRepository stocks, OptimisticStockRepository optimisticStocks) {
        this.stocks = stocks;
        this.optimisticStocks = optimisticStocks;
    }

    /** 잠금 없음: 읽고 → 자바에서 계산하고 → 커밋 때 결과값을 쓴다. (주어진 것 — 1단계에서 깨뜨려 볼 대상) */
    @Transactional
    public boolean naive(long id) {
        Stock stock = stocks.findById(id).orElseThrow();
        return stock.decrease();
    }

    /** TODO 2: stocks.decreaseIfAvailable 을 불러, 바뀐 행이 1 이면 true. */
    @Transactional
    public boolean atomic(long id) {
        throw new UnsupportedOperationException("TODO 2: StockService.atomic 을 채우세요");
    }

    /** TODO 3: stocks.findByIdForUpdate 로 잠그며 읽고, decrease(). (naive 와 한 줄만 다르다) */
    @Transactional
    public boolean pessimistic(long id) {
        throw new UnsupportedOperationException("TODO 3: StockService.pessimistic 을 채우세요");
    }

    /**
     * 낙관적 잠금으로 한 번 시도. 충돌하면 커밋 때 ObjectOptimisticLockingFailureException.
     * (주어진 것 — 코드는 naive 와 같다. 차이는 엔티티의 @Version 하나이고, 그 필드는 OptimisticStock 의 TODO 4-1 에서 더한다)
     */
    @Transactional
    public boolean optimistic(long id) {
        OptimisticStock stock = optimisticStocks.findById(id).orElseThrow();
        return stock.decrease();
    }
}
