package com.example.demo.notes.same.gen;

import java.util.Objects;
import lombok.EqualsAndHashCode;

/** 2절. equals 는 손으로 썼고 @EqualsAndHashCode 도 붙였다. hashCode 는 누가 만드나. */
@EqualsAndHashCode
public class EqualsOnly {
    private String name;

    public EqualsOnly(String name) {
        this.name = name;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof EqualsOnly other && Objects.equals(name, other.name);
    }
}
