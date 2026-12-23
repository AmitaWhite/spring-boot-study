package com.example.demo.notes.legacy.before;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.example.demo.notes.legacy.Order;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 고치기 전 코드에 테스트를 그냥 써 보면 (2절). -Pnaive 로만 돈다.
 * 일반 회원 2만 원 주문 → 배송비 붙어 23,000원을 기대한다.
 *
 * 직접 해 보기 (3-2절): 학습용 브랜치에서 before/PriceCalculator 에 이음매 두 개를 내고,
 * 여기 @BeforeEach 에서 날짜 · 등급을 고정해 이 테스트를 초록으로 만든다.
 * PriceCalculator 와 같은 패키지(…legacy.before)라 package-private 필드에 닿는다.
 */
class NaiveTest {

    @Test
    void 일반_회원_2만원() {
        Order order = new Order(1, List.of(new Order.Line("A", 20_000, 1)), null);
        assertEquals(23_000, PriceCalculator.calculate(order));
    }
}
