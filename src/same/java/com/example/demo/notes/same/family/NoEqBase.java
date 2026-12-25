package com.example.demo.notes.same.family;

import lombok.Getter;

/** 3절. equals 를 재정의하지 않은 부모(Object.equals = 같은 객체인가). */
@Getter
public class NoEqBase {
    private final String createdBy;

    public NoEqBase(String createdBy) {
        this.createdBy = createdBy;
    }
}
