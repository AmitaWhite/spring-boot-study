package com.example.demo.practice.tx;

/** 품절. (주어진 것) */
public class SoldOutException extends RuntimeException {

    public SoldOutException(Long productId) {
        super("품절: 상품 " + productId);
    }
}
