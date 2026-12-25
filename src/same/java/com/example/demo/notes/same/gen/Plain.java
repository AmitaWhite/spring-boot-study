package com.example.demo.notes.same.gen;

import lombok.EqualsAndHashCode;

/** 2절. getter 가 없는 클래스. 필드 순서: 참조형 name 을 먼저, 기본형 age 를 뒤에 적었다. */
@EqualsAndHashCode
public class Plain {
    private String name;
    private int age;
    private transient String cache;   // transient
    private static int count;         // static

    public Plain(String name, int age) {
        this.name = name;
        this.age = age;
    }
}
