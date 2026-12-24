package com.example.demo.notes.legacy;

import com.example.demo.notes.legacy.Order.Grade;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.function.LongFunction;
import java.util.function.Supplier;

/**
 * 이음매를 낸 계산기 (3절). 계산 로직은 before/PriceCalculator 와 한 글자도 다르지 않다.
 * 바뀐 것은 바깥을 부르는 두 곳뿐이다.
 *
 *   today  — 오늘 날짜를 어디서 읽나. 운영은 LocalDate.now(원본과 같은 호출), 테스트는 고정 날짜
 *   grades — 등급을 어디서 읽나. 운영은 DB, 테스트는 표
 *
 * 부르는 쪽(callers/)은 여전히 PriceCalculator.calculate(order) 한 줄이다. 한 곳도 안 바뀐다.
 */
public final class PriceCalculator {

    private PriceCalculator() {}

    // ↓ 이음매. 기본값이 원본이 부르던 그대로다. 같은 패키지의 테스트(Seams)만 바꾼다.
    //   운영 코드에서 이 필드에 대입하는 줄은 0줄이어야 한다 (git grep 으로 확인, 노트 3-2).
    static Supplier<LocalDate> today = LocalDate::now;
    static LongFunction<Grade> grades = CustomerDirectory::gradeOf;

    public static long calculate(Order order) {
        Grade grade = grades.apply(order.customerId());               // DB → 이음매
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
        DayOfWeek day = today.get().getDayOfWeek();                   // 오늘 → 이음매
        if (day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY) {
            total = total * 0.97;
        }
        if (total < 30_000) {
            total += 3_000;
        }
        return Math.round(total);
    }
}
