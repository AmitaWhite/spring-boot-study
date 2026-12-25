package com.example.demo.notes.legacy;

import static com.example.demo.notes.legacy.Fixtures.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * 동작 고정 테스트 (4절) — "맞는 값"이 아니라 "지금 코드가 내는 값"을 적는다.
 * 기대값을 처음엔 0으로 두고 돌려서, 실패 메시지의 실제 값을 받아 적었다(runbook ②).
 * 분기마다 경계 양쪽을 하나씩 찌른다.
 */
class CharacterizationTest {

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
    void 배송비_경계_아래() {
        assertEquals(32_999, calc(order(BASIC, 29_999)));
    }

    @Test
    void 배송비_경계() {
        assertEquals(30_000, calc(order(BASIC, 30_000)));
    }

    @Test
    void 골드_할인_경계_아래() {
        assertEquals(49_999, calc(order(GOLD, 49_999)));
    }

    @Test
    void 골드_할인_경계() {
        assertEquals(47_500, calc(order(GOLD, 50_000)));
    }

    @Test
    void VIP_할인으로_배송비_경계_밑으로() {
        assertEquals(32_700, calc(order(VIP, 33_000)));
    }

    @Test
    void 쿠폰_빼고_배송비() {
        assertEquals(30_000, calc(order(BASIC, 32_000, 5_000)));
    }
    // 음수 결제 금액. 버그로 보이지만 "지금 동작"이라 그대로 적는다. 고칠지는 6절에서 따로 정한다.
    @Test
    void 쿠폰이_금액보다_크면() {
        assertEquals(-4_000, calc(order(BASIC, 3_000, 10_000)));
    }

    @Test
    void 빈_주문() {
        assertEquals(3_000, calc(new Order(BASIC, List.of(), null)));
    }

    @Test
    void 주말_할인() {
        Seams.fixDate(SATURDAY);
        assertEquals(38_800, calc(order(BASIC, 40_000)));
    }

    @Test
    void 주말_쿠폰_순서() {
        Seams.fixDate(SATURDAY);
        assertEquals(32_100, calc(order(BASIC, 40_000, 10_000)));
    }

    @Test
    void VIP_주말_쿠폰() {
        Seams.fixDate(SATURDAY);
        assertEquals(38_800, calc(order(VIP, 50_000, 5_000)));
    }

    @Test
    void 원_단위_반올림() {
        Seams.fixDate(SATURDAY);
        assertEquals(32_100, calc(order(VIP, 33_333)));
    }
}
