package com.example.demo.notes.tspeed.app.s5flush;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demo.notes.tspeed.app.member.Member;
import com.example.demo.notes.tspeed.app.member.MemberRepository;
import com.example.demo.notes.tspeed.app.member.MemberService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest // 테스트에 트랜잭션이 없다 — 운영에서 서비스를 부르는 것과 같은 길
class F3NoTxTest {

    @Autowired
    MemberService memberService;

    @Autowired
    MemberRepository members;

    @Test
    void changeEmailToTakenOne() {
        memberService.join("f3-a@x", "a");
        Member b = memberService.join("f3-b@x", "b");

        Member changed = memberService.changeEmail(b.getId(), "f3-a@x"); // 이미 있는 이메일

        assertThat(changed.getEmail()).isEqualTo("f3-a@x");
    }

    @Test
    void renameToNull() {
        Member c = memberService.join("f3-c@x", "c");

        Member changed = memberService.rename(c.getId(), null); // name 은 NOT NULL

        assertThat(changed.getName()).isNull();
    }

    @Test
    void joinSameEmailTwice() {
        memberService.join("f3-d@x", "d");
        memberService.join("f3-d@x", "d2"); // 같은 이메일로 또 가입(INSERT)
        assertThat(members.count()).isPositive();
    }
}
