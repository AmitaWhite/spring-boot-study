package com.example.demo.notes.same.contract;

import java.util.Objects;

/** 1절. equals 만 손으로 재정의했다. hashCode 는 Object 그대로(객체마다 다른 값). */
public class EqOnly {
    private final String name;

    public EqOnly(String name) {
        this.name = name;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof EqOnly other && Objects.equals(name, other.name);
    }

    @Override
    public String toString() {
        return "EqOnly(" + name + ")";
    }
}
