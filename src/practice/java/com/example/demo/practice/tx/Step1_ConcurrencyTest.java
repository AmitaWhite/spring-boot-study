package com.example.demo.practice.tx;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * 1단계 · study.md 장면 1(재고 100개에 주문 100건이 동시에) — 동시성 버그를 "내 테스트로" 재현한다.
 *   ./gradlew practiceTest --tests '*tx.Step1*'
 *
 * 할 일: Concurrent.countSuccess 를 채우고(TODO 1-1), 아래 두 번째 테스트를 쓴다(TODO 1-2).
 */
@SpringBootTest
class Step1_ConcurrencyTest {

    @Autowired
    StockService service;

    @Autowired
    StockRepository stocks;

    @BeforeEach
    void 재고_50개() {
        stocks.save(new Stock(1L, 50));
    }

    int 남은_재고() {
        return stocks.findById(1L).orElseThrow().getQuantity();
    }

    /** (주어진 것) 처음부터 초록이다. 요청을 하나씩 보내면 잠금이 없어도 맞는다. */
    @Test
    void 한_명씩_주문하면_잠금이_없어도_정확하다() {
        int sold = 0;
        for (int i = 0; i < 100; i++) {
            if (service.naive(1L)) {
                sold++;
            }
        }
        System.out.printf("  [한 명씩] 판매 %d건, 남은 재고 %d%n", sold, 남은_재고());
        assertThat(sold).isEqualTo(50);
        assertThat(남은_재고()).isZero();
    }

    /**
     * TODO 1-2: 같은 naive 를 스레드 32개로 동시에 100번 부르면 초과 판매된다는 것을 증명한다.
     *  1) Concurrent.countSuccess(32, 100, () -> service.naive(1L)) 로 판매 건수를 받는다
     *  2) 판매 건수와 남은_재고() 를 System.out.printf 로 찍는다
     *  3) 판매 건수가 50보다 크다는 것을 assertThat 으로 확인한다
     *
     * 위 테스트와 이 테스트가 둘 다 초록이면: "요청 1건짜리 테스트는 동시성에 대해 아무것도 증명하지 않는다"를 직접 본 것이다.
     */
    @Test
    void 동시에_주문하면_잠금이_없으면_초과_판매된다() throws InterruptedException {
        fail("TODO 1-2: 이 줄을 지우고 테스트를 작성하세요");
    }
}
