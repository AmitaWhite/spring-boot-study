package com.example.demo.notes.tspeed.app.s6order;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demo.notes.tspeed.app.member.MemberRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;

/** 아무도 가입하지 않았으면 회원이 없다. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class O1EmptyListTest {

    @Autowired
    MemberRepository members;

    @Test
    void noMembersYet() {
        assertThat(members.count()).isZero();
    }
}
