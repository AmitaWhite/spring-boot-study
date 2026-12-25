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
@Transactional // 테스트 메서드마다 트랜잭션을 열고, 끝나면 롤백한다
class F1TxTest {

    @Autowired
    MemberService memberService;

    @Autowired
    MemberRepository members;

    @Test
    void changeEmailToTakenOne() {
        memberService.join("f1-a@x", "a");
        Member b = memberService.join("f1-b@x", "b");

        Member changed = memberService.changeEmail(b.getId(), "f1-a@x"); // 이미 있는 이메일

        assertThat(changed.getEmail()).isEqualTo("f1-a@x");
    }

    @Test
    void renameToNull() {
        Member c = memberService.join("f1-c@x", "c");

        Member changed = memberService.rename(c.getId(), null); // name 은 NOT NULL

        assertThat(changed.getName()).isNull();
    }

    @Test
    void joinSameEmailTwice() {
        memberService.join("f1-d@x", "d");
        memberService.join("f1-d@x", "d2"); // 같은 이메일로 또 가입(INSERT)
        assertThat(members.count()).isPositive();
    }
}
