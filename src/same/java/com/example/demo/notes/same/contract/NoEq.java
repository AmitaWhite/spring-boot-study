package com.example.demo.notes.same.contract;

import lombok.ToString;

/** 1절. equals · hashCode 둘 다 안 썼다. toString 만 Lombok. */
@ToString
public class NoEq {
    private final String name;

    public NoEq(String name) {
        this.name = name;
    }
}
