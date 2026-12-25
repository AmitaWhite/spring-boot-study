package com.example.demo.notes.same.pick;

import lombok.EqualsAndHashCode;

/** 4절. onlyExplicitlyIncluded = true 인데 @Include 를 하나도 안 붙였다. */
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
public class NoneIncluded {
    private final String email;

    public NoneIncluded(String email) {
        this.email = email;
    }
}
