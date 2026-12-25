package com.example.demo.notes.same.family;

import lombok.EqualsAndHashCode;
import lombok.Getter;

/** 3절. 부모(NoEqBase)에 equals 가 없는데 callSuper = true. */
@Getter
@EqualsAndHashCode(callSuper = true)
public class NoEqChild extends NoEqBase {
    private final Long orderId;

    public NoEqChild(String createdBy, Long orderId) {
        super(createdBy);
        this.orderId = orderId;
    }
}
