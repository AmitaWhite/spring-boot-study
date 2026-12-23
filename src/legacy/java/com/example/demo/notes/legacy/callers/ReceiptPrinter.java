package com.example.demo.notes.legacy.callers;

import com.example.demo.notes.legacy.Order;
import com.example.demo.notes.legacy.before.PriceCalculator;

/**
 * 고치기 전 계산기(before/)를 부르는 곳. 3-2절 직접 해 보기에서 before/PriceCalculator 에 이음매를 내도
 * 이 파일은 한 줄도 안 바뀐다 — git diff --stat 으로 확인한다.
 */
public class ReceiptPrinter {
    public String total(Order order) {
        return "결제 금액 " + PriceCalculator.calculate(order) + "원";
    }
}
