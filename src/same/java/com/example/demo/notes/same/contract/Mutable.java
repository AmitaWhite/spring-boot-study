package com.example.demo.notes.same.contract;

import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.Setter;

/** 1절. 비교에 쓰는 필드가 바뀔 수 있다. */
@EqualsAndHashCode
@Getter
@Setter
public class Mutable {
    private String name;

    public Mutable(String name) {
        this.name = name;
    }
}
