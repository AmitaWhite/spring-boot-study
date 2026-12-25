package com.example.demo.notes.same.proxy;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 5-2. Lombok 기본 — 생성 코드는 getter 로 읽는다. */
@Entity
@Getter
@NoArgsConstructor
@EqualsAndHashCode
public class Item {
    @Id
    @GeneratedValue
    private Long id;

    private String name;

    public Item(String name) {
        this.name = name;
    }
}
