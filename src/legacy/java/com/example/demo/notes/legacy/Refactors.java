package com.example.demo.notes.legacy;

import com.example.demo.notes.legacy.Order.Grade;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.util.Map;
import java.util.function.ToLongFunction;

/**
 * "같은 일을 하도록" 고쳐 쓴 판들 (5절). PriceCalculator 와 같은 패키지라 같은 이음매(today · grades)를 읽는다. 하나만 맞고, 다섯은 흔한 실수, 하나는 일부러 동작을 바꾼 것이다.
 * 테스트는 -Pimpl=<이름> 으로 고른 판을 시험한다. 기본은 v0(이음매만 낸 원본).
 */
public final class Refactors {

    private Refactors() {}

    public static final Map<String, String> ABOUT = Map.of(
            "v0", "원본(이음매만 냄)",
            "r0", "메서드 추출 — 맞는 리팩터링",
            "r1", "double → BigDecimal, 마지막에 HALF_UP",
            "r2", "주말 할인을 쿠폰보다 먼저",
            "r3", "배송비 조건 < 를 <= 로",
            "r4", "할인마다 바로 반올림",
            "r5", "Math.round 대신 (long) 변환",
            "fix", "쿠폰이 더 크면 0원 — 일부러 고친 동작");

    public static ToLongFunction<Order> get(String name) {
        return switch (name) {
            case "v0" -> PriceCalculator::calculate;
            case "r0" -> Refactors::r0;
            case "r1" -> Refactors::r1;
            case "r2" -> Refactors::r2;
            case "r3" -> Refactors::r3;
            case "r4" -> Refactors::r4;
            case "r5" -> Refactors::r5;
            case "fix" -> Refactors::fix;
            default -> throw new IllegalArgumentException("모르는 판: " + name + " " + ABOUT.keySet());
        };
    }

    public static ToLongFunction<Order> current() {
        return get(System.getProperty("legacy.impl", "v0"));
    }

    // ---- 공통 조각 -------------------------------------------------------

    static long subtotal(Order o) {
        long sum = 0;
        for (Order.Line l : o.lines()) sum += l.unitPrice() * l.qty();
        return sum;
    }

    static boolean weekend() {
        DayOfWeek d = PriceCalculator.today.get().getDayOfWeek();
        return d == DayOfWeek.SATURDAY || d == DayOfWeek.SUNDAY;
    }

    static long coupon(Order o) {
        return o.coupon() == null ? 0 : o.coupon().amount();
    }

    // ---- r0: 메서드 추출 (맞는 판) ----------------------------------------

    static long r0(Order o) {
        double total = subtotal(o);
        total = memberDiscount(PriceCalculator.grades.apply(o.customerId()), total);
        total -= coupon(o);
        if (weekend()) total = total * 0.97;
        return Math.round(withShipping(total));
    }

    static double memberDiscount(Grade g, double total) {
        if (g == Grade.VIP) return total * 0.9;
        if (g == Grade.GOLD && total >= 50_000) return total * 0.95;
        return total;
    }

    static double withShipping(double total) {
        return total < 30_000 ? total + 3_000 : total;
    }

    // ---- r1: BigDecimal ------------------------------------------------

    static long r1(Order o) {
        Grade g = PriceCalculator.grades.apply(o.customerId());
        BigDecimal total = BigDecimal.valueOf(subtotal(o));
        if (g == Grade.VIP) total = total.multiply(new BigDecimal("0.9"));
        else if (g == Grade.GOLD && total.compareTo(BigDecimal.valueOf(50_000)) >= 0)
            total = total.multiply(new BigDecimal("0.95"));
        total = total.subtract(BigDecimal.valueOf(coupon(o)));
        if (weekend()) total = total.multiply(new BigDecimal("0.97"));
        if (total.compareTo(BigDecimal.valueOf(30_000)) < 0) total = total.add(BigDecimal.valueOf(3_000));
        return total.setScale(0, RoundingMode.HALF_UP).longValueExact();
    }

    // ---- r2: 순서 바꾸기 ------------------------------------------------

    static long r2(Order o) {
        double total = memberDiscount(PriceCalculator.grades.apply(o.customerId()), subtotal(o));
        if (weekend()) total = total * 0.97;
        total -= coupon(o);
        return Math.round(withShipping(total));
    }

    // ---- r3: 경계 하나 ---------------------------------------------------

    static long r3(Order o) {
        double total = memberDiscount(PriceCalculator.grades.apply(o.customerId()), subtotal(o));
        total -= coupon(o);
        if (weekend()) total = total * 0.97;
        if (total <= 30_000) total += 3_000;
        return Math.round(total);
    }

    // ---- r4: 단계마다 반올림 (long 으로 다루고 싶어서) ---------------------

    static long r4(Order o) {
        long total = subtotal(o);
        Grade g = PriceCalculator.grades.apply(o.customerId());
        if (g == Grade.VIP) total = Math.round(total * 0.9);
        else if (g == Grade.GOLD && total >= 50_000) total = Math.round(total * 0.95);
        total -= coupon(o);
        if (weekend()) total = Math.round(total * 0.97);
        if (total < 30_000) total += 3_000;
        return total;
    }

    // ---- r5: (long) 변환 -----------------------------------------------

    static long r5(Order o) {
        double total = memberDiscount(PriceCalculator.grades.apply(o.customerId()), subtotal(o));
        total -= coupon(o);
        if (weekend()) total = total * 0.97;
        return (long) withShipping(total);
    }

    // ---- fix: 일부러 바꾼 동작 — 쿠폰이 금액보다 크면 0원에서 멈춘다 -----------

    static long fix(Order o) {
        double total = memberDiscount(PriceCalculator.grades.apply(o.customerId()), subtotal(o));
        total = Math.max(0, total - coupon(o));
        if (weekend()) total = total * 0.97;
        return Math.round(withShipping(total));
    }
}
