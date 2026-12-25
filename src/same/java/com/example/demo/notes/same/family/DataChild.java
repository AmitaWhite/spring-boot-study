package com.example.demo.notes.same.family;

import lombok.Data;

/** 7절. @Data 를 자식 클래스에 — callSuper 경고가 나나(warn 시나리오). */
@Data
public class DataChild extends BaseDto {
    private final Long orderId;

    public DataChild(String createdBy, Long orderId) {
        super(createdBy);
        this.orderId = orderId;
    }
}
