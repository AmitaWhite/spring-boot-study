package com.example.demo.notes.tspeed.app.s3dirty;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demo.notes.tspeed.app.member.MemberService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;

@SpringBootTest
@DirtiesContext // 기본: classMode = AFTER_CLASS
class D03Test {

    @Autowired
    MemberService memberService;

    @Test
    void countIsNotNegative() {
        assertThat(memberService.count()).isGreaterThanOrEqualTo(0);
    }
}
