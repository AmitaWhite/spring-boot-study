package com.example.demo.notes.legacy;

import com.example.demo.notes.legacy.Order.Grade;
import java.time.LocalDate;
import java.util.function.LongFunction;

/**
 * 테스트가 이음매를 바꾸고 되돌리는 손잡이. 테스트 소스(legacyTest)에만 있다 — 운영 코드는 이 클래스를 볼 수 없다.
 * PriceCalculator 와 같은 패키지라 package-private 필드에 닿는다.
 * static 필드를 바꾸므로 테스트를 병렬로 돌리면 서로 덮어쓴다(노트 3-3). 기본은 차례로 돈다.
 */
public final class Seams {

    private Seams() {}

    public static void fixDate(LocalDate day) {
        PriceCalculator.today = () -> day;
    }

    public static void grades(LongFunction<Grade> lookup) {
        PriceCalculator.grades = lookup;
    }

    public static void reset() {
        PriceCalculator.today = LocalDate::now;
        PriceCalculator.grades = CustomerDirectory::gradeOf;
    }
}
