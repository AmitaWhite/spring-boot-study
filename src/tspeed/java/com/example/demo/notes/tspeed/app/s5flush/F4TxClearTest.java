package com.example.demo.notes.tspeed.app.s5flush;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demo.notes.tspeed.app.member.Member;
import com.example.demo.notes.tspeed.app.member.MemberRepository;
import com.example.demo.notes.tspeed.app.member.MemberService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Transactional
class F4TxClearTest {

    @Autowired
    MemberService memberService;

    @Autowired
    MemberRepository members;

    @Autowired
    EntityManager em;

    @Test
    void changeEmailToTakenOne() {
        memberService.join("f4-a@x", "a");
        Member b = memberService.join("f4-b@x", "b");

        Member changed = memberService.changeEmail(b.getId(), "f4-a@x"); // 이미 있는 이메일
        em.clear(); // 흔한 오답: flush 대신 영속성 컨텍스트만 비운다
        assertThat(changed.getEmail()).isEqualTo("f4-a@x");
    }

    @Test
    void renameToNull() {
        Member c = memberService.join("f4-c@x", "c");

        Member changed = memberService.rename(c.getId(), null); // name 은 NOT NULL
        em.clear(); // 흔한 오답: flush 대신 영속성 컨텍스트만 비운다
        assertThat(changed.getName()).isNull();
    }

    @Test
    void joinSameEmailTwice() {
        memberService.join("f4-d@x", "d");
        memberService.join("f4-d@x", "d2"); // 같은 이메일로 또 가입(INSERT)
        assertThat(members.count()).isPositive();
    }
}
