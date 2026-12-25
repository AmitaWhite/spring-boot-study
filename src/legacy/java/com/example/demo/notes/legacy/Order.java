package com.example.demo.notes.legacy;

import java.util.List;

/** 주문 한 건. 주문 줄 여러 개와 쿠폰 하나(없으면 null). (주어진 것) */
public record Order(long customerId, List<Line> lines, Coupon coupon) {

    public record Line(String sku, long unitPrice, int qty) {}

    public record Coupon(String code, long amount) {}

    public enum Grade {
        BASIC,
        GOLD,
        VIP
    }
}
