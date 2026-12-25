package com.example.demo.notes.same.pick;

import java.time.LocalDateTime;
import lombok.EqualsAndHashCode;

/** 4절. onlyExplicitlyIncluded + @Include. lastLoginAt 은 나중에 더한 필드다. */
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
public class IncludeStyle {
    @EqualsAndHashCode.Include
    private final String email;
    private final String nickname;
    private final LocalDateTime lastLoginAt;   // 나중에 더함

    public IncludeStyle(String email, String nickname, LocalDateTime lastLoginAt) {
        this.email = email;
        this.nickname = nickname;
        this.lastLoginAt = lastLoginAt;
    }
}
