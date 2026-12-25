package com.example.demo.notes.tspeed.app.s1diff;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demo.notes.tspeed.app.member.MemberService;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

@SpringBootTest
class B09Test {

    @Autowired
    MemberService memberService;

    @TestConfiguration // 클래스 안의 설정. 이 클래스만의 것이다
    static class ClockConfig {
        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }
    }

    @Test
    void countIsNotNegative() {
        assertThat(memberService.count()).isGreaterThanOrEqualTo(0);
    }

    @Test
    void welcomePrice() {
        assertThat(memberService.welcomePrice()).isEqualTo(4500);
    }
}
