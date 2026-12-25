package com.example.demo.notes.tspeed.app.s5flush;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demo.notes.tspeed.app.member.Member;
import com.example.demo.notes.tspeed.app.member.MemberRepository;
import com.example.demo.notes.tspeed.app.member.MemberService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Transactional
class F2TxFlushTest {

    @Autowired
    MemberService memberService;

    @Autowired
    MemberRepository members;

    @Test
    void changeEmailToTakenOne() {
        memberService.join("f2-a@x", "a");
        Member b = memberService.join("f2-b@x", "b");

        Member changed = memberService.changeEmail(b.getId(), "f2-a@x"); // 이미 있는 이메일
        members.flush(); // 롤백 전에 SQL 을 내보낸다
        assertThat(changed.getEmail()).isEqualTo("f2-a@x");
    }

    @Test
    void renameToNull() {
        Member c = memberService.join("f2-c@x", "c");

        Member changed = memberService.rename(c.getId(), null); // name 은 NOT NULL
        members.flush(); // 롤백 전에 SQL 을 내보낸다
        assertThat(changed.getName()).isNull();
    }

    @Test
    void joinSameEmailTwice() {
        memberService.join("f2-d@x", "d");
        memberService.join("f2-d@x", "d2"); // 같은 이메일로 또 가입(INSERT)
        assertThat(members.count()).isPositive();
    }
}
