package com.example.demo.notes.same.gen;

import lombok.EqualsAndHashCode;

/** 2절. final 클래스지만 부모가 Object 가 아니다(Plain 을 상속). canEqual 은? */
@EqualsAndHashCode(callSuper = true)
public final class FinalChild extends Plain {
    private String tag;

    public FinalChild(String name, int age, String tag) {
        super(name, age);
        this.tag = tag;
    }
}
