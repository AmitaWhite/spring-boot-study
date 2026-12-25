package com.example.demo.notes.tspeed.app.s1diff;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demo.notes.tspeed.app.member.MemberService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@SpringBootTest
@Import(FixedClockConfig.class)
class B08Test {

    @Autowired
    MemberService memberService;

    @Test
    void countIsNotNegative() {
        assertThat(memberService.count()).isGreaterThanOrEqualTo(0);
    }

    @Test
    void welcomePrice() {
        assertThat(memberService.welcomePrice()).isEqualTo(4500);
    }
}
