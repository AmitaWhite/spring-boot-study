package com.example.demo.practice.tx;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * 3단계 · 비관적 잠금 — SELECT ... FOR UPDATE.
 *   ./gradlew practiceTest --tests '*tx.Step3*'
 *
 * 할 일: StockRepository.findByIdForUpdate 와 StockService.pessimistic 을 채운다(둘 다 TODO 3).
 * 이 테스트는 고치지 않는다.
 */
@SpringBootTest
class Step3_PessimisticLockTest {

    @Autowired
    StockService service;

    @Autowired
    StockRepository stocks;

    @BeforeEach
    void 재고_50개() {
        stocks.save(new Stock(1L, 50));
    }

    @Test
    void FOR_UPDATE로_읽으면_동시에_100건이_와도_정확히_50건만_판다() throws InterruptedException {
        int sold = Concurrent.countSuccess(32, 100, () -> service.pessimistic(1L));
        int left = stocks.findById(1L).orElseThrow().getQuantity();
        System.out.printf("  [FOR UPDATE] 판매 %d건, 남은 재고 %d%n", sold, left);

        assertThat(sold).isEqualTo(50);
        assertThat(left).isZero();
    }
}
