package com.example.demo.notes.legacy;

import com.example.demo.notes.legacy.Order.Coupon;
import com.example.demo.notes.legacy.Order.Grade;
import com.example.demo.notes.legacy.Order.Line;
import java.time.LocalDate;
import java.util.List;

/** 테스트에서 주문을 짧게 만드는 도우미. 고객 1 = BASIC, 2 = GOLD, 3 = VIP. */
final class Fixtures {

    static final LocalDate WEEKDAY = LocalDate.of(2026, 12, 23);   // 수요일
    static final LocalDate SATURDAY = LocalDate.of(2026, 12, 26);

    static final long BASIC = 1, GOLD = 2, VIP = 3;

    static Grade grade(long id) {
        return switch ((int) id) {
            case 1 -> Grade.BASIC;
            case 2 -> Grade.GOLD;
            case 3 -> Grade.VIP;
            default -> throw new IllegalArgumentException("고객 " + id);
        };
    }

    /** 단가 하나짜리 줄 하나로 된 주문. */
    static Order order(long customer, long amount) {
        return new Order(customer, List.of(new Line("A", amount, 1)), null);
    }

    static Order order(long customer, long amount, long coupon) {
        return new Order(customer, List.of(new Line("A", amount, 1)), new Coupon("C", coupon));
    }

    private Fixtures() {}
}
