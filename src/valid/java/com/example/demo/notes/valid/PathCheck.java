package com.example.demo.notes.valid;

import jakarta.validation.Valid;
import org.springframework.validation.annotation.Validated;

/**
 * 10-2: 메서드 검증(@Validated 빈)의 위반 경로에 매개변수 이름이 어떻게 찍히나.
 */
public final class PathCheck {

    private PathCheck() {
    }

    public record JoinReq(@Phone String phone) {
    }

    @Validated
    public static class JoinService {
        public String join(@Valid JoinReq req) {
            return "가입: " + req.phone();
        }
    }
}
