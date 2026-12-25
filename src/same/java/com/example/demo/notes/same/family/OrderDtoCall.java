package com.example.demo.notes.same.family;

import lombok.EqualsAndHashCode;
import lombok.Getter;

/** 3절. OrderDto 와 같고 callSuper = true 만 다르다. */
@Getter
@EqualsAndHashCode(callSuper = true)
public class OrderDtoCall extends BaseDto {
    private final Long orderId;

    public OrderDtoCall(String createdBy, Long orderId) {
        super(createdBy);
        this.orderId = orderId;
    }
}
