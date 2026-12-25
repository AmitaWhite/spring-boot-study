package com.example.demo.notes.same.family;

import lombok.EqualsAndHashCode;
import lombok.Getter;

/** 3절. callSuper 를 안 적었다 — 컴파일 경고가 난다(warn 시나리오). */
@Getter
@EqualsAndHashCode
public class OrderDto extends BaseDto {
    private final Long orderId;

    public OrderDto(String createdBy, Long orderId) {
        super(createdBy);
        this.orderId = orderId;
    }
}
