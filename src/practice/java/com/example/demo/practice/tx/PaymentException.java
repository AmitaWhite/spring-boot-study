package com.example.demo.practice.tx;

/** 결제 실패. 외부 결제 클라이언트가 정한 체크 예외다 — 이 시그니처는 바꾸지 않는다. (주어진 것) */
public class PaymentException extends Exception {

    public PaymentException(String message) {
        super(message);
    }
}
