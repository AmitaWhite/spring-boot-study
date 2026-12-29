package com.example.demo.practice.tx;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * 6단계 · study.md 2절 "코드 리뷰 연습"에 나온 OrderService 를 고친다.
 *   ./gradlew practiceTest --tests '*tx.Step6*'
 *
 * 처음 상태에서 몇 개가 빨간지 먼저 보고, 실패 메시지를 읽고, 하나씩 초록으로 만든다.
 * 이 테스트는 고치지 않는다. 고칠 곳은 OrderService (와 필요하면 새 클래스 · StockRepository 메서드).
 */
@SpringBootTest
class Step6_OrderServiceTest {

    @Autowired
    OrderService orderService;

    @Autowired
    StockRepository stocks;

    @Autowired
    OrderHistoryRepository histories;

    @Autowired
    PaymentClient payment;

    @Autowired
    MailSender mail;

    void 재고(int quantity) {
        stocks.save(new Stock(1L, quantity));
    }

    int 남은_재고() {
        return stocks.findById(1L).orElseThrow().getQuantity();
    }

    @BeforeEach
    void 초기화() {
        histories.deleteAll();
        payment.reset();
        mail.reset();
        재고(10);
    }

    @Test
    void 동시에_100건이_와도_재고_50개면_정확히_50건만_팔린다() throws InterruptedException {
        재고(50);
        int sold = Concurrent.countSuccess(32, 100, () -> {
            try {
                orderService.order(1L, 1);
                return true;
            } catch (Exception e) {
                return false;
            }
        });
        System.out.printf("  [주문 동시 100건] 판매 %d건, 남은 재고 %d%n", sold, 남은_재고());

        assertThat(sold).as("판매 건수").isEqualTo(50);
        assertThat(남은_재고()).isZero();
    }

    @Test
    void 결제가_실패하면_재고는_그대로다() {
        payment.failNext();
        assertThatThrownBy(() -> orderService.order(1L, 3)).isInstanceOf(PaymentException.class);

        assertThat(남은_재고()).as("결제 실패 뒤 재고 (처음 10)").isEqualTo(10);
    }

    @Test
    void 결제가_실패해도_주문_시도_기록은_남는다() {
        payment.failNext();
        assertThatThrownBy(() -> orderService.order(1L, 3)).isInstanceOf(PaymentException.class);

        assertThat(histories.count()).as("주문 시도 기록 수").isEqualTo(1);
    }

    @Test
    void 결제하는_동안에는_DB_트랜잭션_밖이다() throws PaymentException {
        orderService.order(1L, 3);

        assertThat(payment.lastCallInTransaction())
                .as("결제 API 를 부르는 순간 트랜잭션 안이었나 (= 커넥션을 쥐고 있었나)")
                .isFalse();
    }

    @Test
    void 메일은_재고_차감이_커밋된_뒤에_나간다() throws PaymentException {
        orderService.order(1L, 3);

        assertThat(mail.sent()).hasSize(1);
        assertThat(mail.sent().get(0).stockSeen())
                .as("메일이 나간 순간 DB 에 확정된 재고 (10 - 3 이어야 한다)")
                .isEqualTo(7);
        assertThat(남은_재고()).isEqualTo(7);
    }

    @Test
    void 결제가_실패하면_메일은_나가지_않는다() {
        payment.failNext();
        assertThatThrownBy(() -> orderService.order(1L, 3)).isInstanceOf(PaymentException.class);

        assertThat(mail.sent()).isEmpty();
    }
}
