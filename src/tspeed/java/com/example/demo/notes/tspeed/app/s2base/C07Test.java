package com.example.demo.notes.tspeed.app.s2base;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demo.notes.tspeed.app.member.MemberService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/** 진짜 PriceClient 가 필요한 테스트. 목을 가진 부모를 상속하지 않고 그대로 둔다. */
@SpringBootTest
class C07Test {

    @Autowired
    MemberService memberService;

    @Test
    void realPrice() {
        assertThat(memberService.welcomePrice()).isEqualTo(4500);
    }
}
