package com.example.demo.notes.same.gen;

import lombok.EqualsAndHashCode;
import lombok.Getter;

/** 2절. Plain 과 같고 @Getter 만 더했다. */
@Getter
@EqualsAndHashCode
public class WithGetter {
    private String name;
    private int age;

    public WithGetter(String name, int age) {
        this.name = name;
        this.age = age;
    }
}
