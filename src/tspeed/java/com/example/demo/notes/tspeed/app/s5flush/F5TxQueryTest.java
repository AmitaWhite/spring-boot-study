package com.example.demo.notes.tspeed.app.s5flush;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demo.notes.tspeed.app.member.Member;
import com.example.demo.notes.tspeed.app.member.MemberRepository;
import com.example.demo.notes.tspeed.app.member.MemberService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

/** F1 과 같은 변경. 확인만 무엇으로 하느냐를 바꾼다. */
@SpringBootTest
@Transactional
class F5TxQueryTest {

    @Autowired
    MemberService memberService;

    @Autowired
    MemberRepository members;

    @Test
    void checkByFindById() {
        memberService.join("f5-a@x", "a");
        Member b = memberService.join("f5-b@x", "b");
        memberService.changeEmail(b.getId(), "f5-a@x");

        Member found = members.findById(b.getId()).orElseThrow(); // 1차 캐시에서 꺼낸다
        assertThat(found.getEmail()).isEqualTo("f5-a@x");
    }

    @Test
    void checkByFindAll() {
        memberService.join("f5-c@x", "c");
        Member d = memberService.join("f5-d@x", "d");
        memberService.changeEmail(d.getId(), "f5-c@x");

        assertThat(members.findAll()) // JPQL 조회: 그 직전에 flush 한다
                .extracting(Member::getEmail)
                .contains("f5-c@x");
    }
}
