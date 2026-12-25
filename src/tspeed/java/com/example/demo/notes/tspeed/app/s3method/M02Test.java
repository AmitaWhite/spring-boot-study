package com.example.demo.notes.tspeed.app.s3method;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demo.notes.tspeed.app.member.MemberService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;

@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class M02Test {

    @Autowired
    MemberService memberService;

    @Test
    void t1() {
        assertThat(memberService.count()).isGreaterThanOrEqualTo(0);
    }

    @Test
    void t2() {
        assertThat(memberService.count()).isGreaterThanOrEqualTo(0);
    }

    @Test
    void t3() {
        assertThat(memberService.count()).isGreaterThanOrEqualTo(0);
    }

    @Test
    void t4() {
        assertThat(memberService.count()).isGreaterThanOrEqualTo(0);
    }
}
