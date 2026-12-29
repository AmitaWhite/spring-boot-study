package com.example.demo.practice.tx;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * 2단계 · 원자적 UPDATE — 읽지 말고 DB 에게 맡기기.
 *   ./gradlew practiceTest --tests '*tx.Step2*'
 *
 * 할 일: StockRepository.decreaseIfAvailable 과 StockService.atomic 을 채운다(둘 다 TODO 2).
 * 이 테스트는 고치지 않는다. 1단계의 Concurrent 가 먼저 있어야 한다.
 */
@SpringBootTest
class Step2_AtomicUpdateTest {

    @Autowired
    StockService service;

    @Autowired
    StockRepository stocks;

    @BeforeEach
    void 재고_50개() {
        stocks.save(new Stock(1L, 50));
    }

    @Test
    void 원자적_UPDATE는_동시에_100건이_와도_정확히_50건만_판다() throws InterruptedException {
        int sold = Concurrent.countSuccess(32, 100, () -> service.atomic(1L));
        int left = stocks.findById(1L).orElseThrow().getQuantity();
        System.out.printf("  [원자적 UPDATE] 판매 %d건, 남은 재고 %d%n", sold, left);

        assertThat(sold).isEqualTo(50);
        assertThat(left).isZero();
    }
}
