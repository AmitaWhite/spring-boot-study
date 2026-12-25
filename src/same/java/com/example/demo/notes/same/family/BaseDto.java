package com.example.demo.notes.same.family;

import lombok.EqualsAndHashCode;
import lombok.Getter;

/** 3절. 부모. 값 기반 equals 가 있다(Lombok). */
@Getter
@EqualsAndHashCode
public class BaseDto {
    private final String createdBy;

    public BaseDto(String createdBy) {
        this.createdBy = createdBy;
    }
}
