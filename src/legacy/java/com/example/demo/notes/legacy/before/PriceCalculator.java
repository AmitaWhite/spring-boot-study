package com.example.demo.notes.legacy.before;

import com.example.demo.notes.legacy.CustomerDirectory;
import com.example.demo.notes.legacy.Order;
import com.example.demo.notes.legacy.Order.Grade;
import java.time.DayOfWeek;
import java.time.LocalDate;

/**
 * 고치기 전 — 테스트가 하나도 없는 주문 금액 계산기 (1절 · 2절).
 * 안에서 DB(static)와 오늘 날짜를 직접 부른다. 이 파일은 바꾸지 않고 남겨 둔다.
 */
public final class PriceCalculator {

    private PriceCalculator() {}

    public static long calculate(Order order) {
        Grade grade = CustomerDirectory.gradeOf(order.customerId());   // DB
        double total = 0;
        for (Order.Line line : order.lines()) {
            total += line.unitPrice() * line.qty();
        }
        if (grade == Grade.VIP) {
            total = total * 0.9;
        } else if (grade == Grade.GOLD && total >= 50_000) {
            total = total * 0.95;
        }
        if (order.coupon() != null) {
            total -= order.coupon().amount();
        }
        DayOfWeek day = LocalDate.now().getDayOfWeek();               // 오늘
        if (day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY) {
            total = total * 0.97;
        }
        if (total < 30_000) {
            total += 3_000;                                            // 배송비
        }
        return Math.round(total);
    }
}
