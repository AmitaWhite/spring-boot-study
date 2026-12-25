package com.example.demo.notes.same.gen;

import lombok.EqualsAndHashCode;

/** 2절. final 클래스(하위 클래스가 없다). */
@EqualsAndHashCode
public final class FinalOne {
    private String name;

    public FinalOne(String name) {
        this.name = name;
    }
}
