package com.example.demo.notes.legacy.callers;

import com.example.demo.notes.legacy.Order;
import com.example.demo.notes.legacy.PriceCalculator;

/** 계산기를 부르는 곳의 예. 실제 코드라면 이런 곳이 수십 ~ 수백 군데다. 3절에서 한 줄도 안 바뀐다. */
public class OrderService {
    public long checkout(Order order) {
        long amount = PriceCalculator.calculate(order);
        // ... 결제 요청, 주문 저장
        return amount;
    }
}
