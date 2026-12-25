package com.example.demo.notes.same.fix;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.NaturalId;

/** 6절 B. 바뀌지 않고 겹치지 않는 비즈니스 키(email) 하나만 비교한다. */
@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
public class Account {
    @Id
    @GeneratedValue
    private Long id;

    @NaturalId
    @EqualsAndHashCode.Include
    private String email;

    private String nickname;

    public Account(String email, String nickname) {
        this.email = email;
        this.nickname = nickname;
    }
}
