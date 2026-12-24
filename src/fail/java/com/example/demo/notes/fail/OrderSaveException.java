package com.example.demo.notes.fail;

/** 고친 통합 메서드가 던지는 하나뿐인 예외. 어느 단계인지와 원인(cause)을 담는다. */
public class OrderSaveException extends RuntimeException {

    private final String step;

    public OrderSaveException(String step, String message, Throwable cause) {
        super(step + " 단계 실패: " + message, cause);
        this.step = step;
    }

    public String step() {
        return step;
    }
}
