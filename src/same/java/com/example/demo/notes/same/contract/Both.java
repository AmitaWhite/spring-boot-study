package com.example.demo.notes.same.contract;

import lombok.EqualsAndHashCode;
import lombok.ToString;

/** 1절. equals · hashCode 둘 다 Lombok 이 심는다. */
@EqualsAndHashCode
@ToString
public class Both {
    private final String name;

    public Both(String name) {
        this.name = name;
    }
}
