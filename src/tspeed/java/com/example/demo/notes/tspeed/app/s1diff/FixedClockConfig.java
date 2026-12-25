package com.example.demo.notes.tspeed.app.s1diff;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/** 테스트용 설정 하나(B08 이 @Import 한다). 시각을 고정한 Clock 빈. */
@TestConfiguration
public class FixedClockConfig {

    @Bean
    Clock clock() {
        return Clock.fixed(Instant.parse("2026-12-25T00:00:00Z"), ZoneOffset.UTC);
    }
}
