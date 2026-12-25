package com.example.demo.notes.legacy;

import com.example.demo.notes.legacy.Order.Coupon;
import com.example.demo.notes.legacy.Order.Grade;
import com.example.demo.notes.legacy.Order.Line;
import java.time.LocalDate;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.function.ToLongFunction;

/**
 * 골든 마스터 (4절) — 씨앗을 고정한 무작위 주문 N건을 만들고, 계산 결과를 줄마다 남긴다.
 * 같은 씨앗이면 언제 돌려도 같은 주문이 나온다. 고친 뒤 결과를 이 파일과 견준다.
 */
public final class GoldenMaster {

    private GoldenMaster() {}

    /** 주문 한 건과 그날의 날짜. 등급은 고객 번호로 정한다(번호 % 3: 0 BASIC · 1 GOLD · 2 VIP). */
    public record Case(int no, Order order, LocalDate day) {
        public Grade grade() {
            return gradeOf(order.customerId());
        }

        /** 예: "#121 VIP 일 900×2 4900 900 9900 쿠폰 50000" (수량 1은 생략) */
        public String describe() {
            StringBuilder sb = new StringBuilder();
            sb.append('#')
                    .append(no)
                    .append(' ')
                    .append(grade())
                    .append(' ')
                    .append(day.getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.KOREAN));
            for (Line l : order.lines()) {
                sb.append(' ').append(l.unitPrice());
                if (l.qty() > 1) sb.append('×').append(l.qty());
            }
            if (order.coupon() != null) sb.append(" 쿠폰 ").append(order.coupon().amount());
            return sb.toString();
        }
    }

    public static Grade gradeOf(long customerId) {
        return Grade.values()[(int) (customerId % 3)];
    }

    private static final long[] PRICES = {900, 1_500, 4_900, 9_900, 12_000, 25_000, 33_333};
    private static final long[] COUPONS = {1_000, 3_000, 5_000, 10_000, 50_000};

    public static List<Case> cases(long seed, int n) {
        Random r = new Random(seed);
        LocalDate first = LocalDate.of(2026, 12, 1);
        List<Case> out = new ArrayList<>(n);
        for (int i = 1; i <= n; i++) {
            long customer = 1 + r.nextInt(300);
            int lineCount = 1 + r.nextInt(4);
            List<Line> lines = new ArrayList<>();
            for (int k = 0; k < lineCount; k++) {
                lines.add(new Line("SKU-" + k, PRICES[r.nextInt(PRICES.length)], 1 + r.nextInt(3)));
            }
            Coupon coupon = r.nextInt(10) < 4 ? new Coupon("C", COUPONS[r.nextInt(COUPONS.length)]) : null;
            LocalDate day = first.plusDays(r.nextInt(31));
            out.add(new Case(i, new Order(customer, lines, coupon), day));
        }
        return out;
    }

    /** 이음매를 그 주문에 맞춰 놓고 계산한다. */
    public static long run(Case c, ToLongFunction<Order> impl) {
        Seams.fixDate(c.day());
        Seams.grades(GoldenMaster::gradeOf);
        return impl.applyAsLong(c.order());
    }
}
