package com.example.demo.notes.same.proxy;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 5-2. doNotUseGetters = true — 생성 코드가 필드를 직접 읽는다. */
@Entity
@Getter
@NoArgsConstructor
@EqualsAndHashCode(doNotUseGetters = true)
public class FieldItem {
    @Id
    @GeneratedValue
    private Long id;

    private String name;

    public FieldItem(String name) {
        this.name = name;
    }
}
