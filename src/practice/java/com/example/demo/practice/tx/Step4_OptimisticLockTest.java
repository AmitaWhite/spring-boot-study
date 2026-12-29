package com.example.demo.practice.tx;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * 4단계 · 낙관적 잠금 — @Version + 재시도.
 *   ./gradlew practiceTest --tests '*tx.Step4*'
 *
 * 할 일: OptimisticStock 에 @Version 필드를 더하고(TODO 4-1), OptimisticRetry.sell 을 채운다(TODO 4-2).
 * 이 테스트는 고치지 않는다.
 *
 * 순서대로 해 보자.
 *  1) 4-1 전에, OptimisticRetry.sell 을 재시도 없이 `return service.optimistic(id);` 한 줄로만 채우고 돌린다
 *     → 버전이 없으니 1단계처럼 초과 판매된다
 *  2) 4-1(@Version)을 더하고 다시 돌린다
 *     → 판매가 50건보다 훨씬 적다. 그런데 판매 + 남은 재고 = 50 으로 "맞기는" 하다. 충돌한 요청이 그냥 실패했다
 *  3) 4-2(재시도 루프)를 완성한다 → 테스트가 초록이 된다
 * 찍히는 재시도 횟수를 보고, 한 행에 요청이 몰리는 곳에 이 방식이 왜 안 맞는지 생각해 보자.
 */
@SpringBootTest
class Step4_OptimisticLockTest {

    @Autowired
    OptimisticRetry retry;

    @Autowired
    OptimisticStockRepository stocks;

    @BeforeEach
    void 재고_50개() {
        stocks.deleteAll(); // 행을 지워 버전이 0부터 다시 시작하게 한다
        stocks.save(new OptimisticStock(1L, 50));
        retry.resetRetries();
    }

    @Test
    void 버전과_재시도로_동시에_100건이_와도_정확히_50건만_판다() throws InterruptedException {
        int sold = Concurrent.countSuccess(32, 100, () -> retry.sell(1L));
        int left = stocks.findById(1L).orElseThrow().getQuantity();
        System.out.printf("  [@Version + 재시도] 판매 %d건, 남은 재고 %d, 재시도 %d번%n", sold, left, retry.retries());

        assertThat(sold).isEqualTo(50);
        assertThat(left).isZero();
    }
}
