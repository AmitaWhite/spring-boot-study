package com.example.demo.notes.tspeed.app.s2mock;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demo.notes.tspeed.app.member.MemberService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class C07Test {

    @Autowired
    MemberService memberService;

    @Test
    void realPrice() {
        assertThat(memberService.welcomePrice()).isEqualTo(4500);
    }
}
