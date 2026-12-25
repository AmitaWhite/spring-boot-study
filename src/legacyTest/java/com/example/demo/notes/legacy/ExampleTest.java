package com.example.demo.notes.legacy;

import static com.example.demo.notes.legacy.Fixtures.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * 예제 테스트 셋 (5절) — "기능이 맞나"를 떠올리며 흔히 쓰는 모양.
 * 평일 · 쿠폰 없음 · 경계에서 먼 금액이다.
 */
class ExampleTest {

    @BeforeEach
    void seams() {
        Seams.fixDate(WEEKDAY);
        Seams.grades(Fixtures::grade);
    }

    @AfterEach
    void reset() {
        Seams.reset();
    }

    long calc(Order o) {
        return Refactors.current().applyAsLong(o);
    }

    @Test
    void 일반_회원_2만원이면_배송비가_붙는다() {
        assertEquals(23_000, calc(order(BASIC, 20_000)));
    }

    @Test
    void VIP는_10퍼센트_할인() {
        assertEquals(90_000, calc(order(VIP, 100_000)));
    }

    @Test
    void 골드는_5만원_넘으면_5퍼센트_할인() {
        assertEquals(95_000, calc(order(GOLD, 100_000)));
    }
}
