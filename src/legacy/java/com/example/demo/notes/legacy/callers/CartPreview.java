package com.example.demo.notes.legacy.callers;

import com.example.demo.notes.legacy.Order;
import com.example.demo.notes.legacy.PriceCalculator;

/** 장바구니 화면의 "예상 결제 금액". 역시 static 한 줄로 부른다. */
public class CartPreview {
    public String expected(Order order) {
        return String.format("%,d원", PriceCalculator.calculate(order));
    }
}
