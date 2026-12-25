package com.example.demo.notes.same.fix;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 6절 C. equals · hashCode 를 재정의하지 않는다(Object 그대로 = 같은 객체인가). */
@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Memo {
    @Id
    @GeneratedValue
    private Long id;

    private String text;

    public Memo(String text) {
        this.text = text;
    }
}
