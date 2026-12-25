package com.example.demo.notes.same.pick;

import java.time.LocalDateTime;
import lombok.EqualsAndHashCode;

/** 4절. 기본(전부) + @Exclude. lastLoginAt 은 나중에 더한 필드다(Exclude 를 깜빡했다). */
@EqualsAndHashCode
public class ExcludeStyle {
    private final String email;

    @EqualsAndHashCode.Exclude
    private final String nickname;

    private final LocalDateTime lastLoginAt; // 나중에 더함

    public ExcludeStyle(String email, String nickname, LocalDateTime lastLoginAt) {
        this.email = email;
        this.nickname = nickname;
        this.lastLoginAt = lastLoginAt;
    }
}
