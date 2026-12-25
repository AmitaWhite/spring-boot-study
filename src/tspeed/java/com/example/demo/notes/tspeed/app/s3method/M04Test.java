package com.example.demo.notes.tspeed.app.s3method;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demo.notes.tspeed.app.member.MemberService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;

@SpringBootTest
class M04Test {

    @Autowired
    MemberService memberService;

    @Test
    @DirtiesContext // 메서드에 붙이면: methodMode = AFTER_METHOD
    void dirties() {
        assertThat(memberService.count()).isGreaterThanOrEqualTo(0);
    }

    @Test
    void clean() {
        assertThat(memberService.count()).isGreaterThanOrEqualTo(0);
    }
}
