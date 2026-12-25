package com.example.demo.notes.tspeed.app.s5lazy;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demo.notes.tspeed.app.member.MemberService;
import com.example.demo.notes.tspeed.app.member.TeamReportJob;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Transactional
class L3TxClearTest {

    @Autowired
    MemberService memberService;

    @Autowired
    TeamReportJob job;

    @Autowired
    EntityManager em;

    @Test
    void report() {
        Long teamId = memberService.createTeam("l3", "l3-1@x", "l3-2@x");
        em.flush();
        em.clear(); // 영속성 컨텍스트를 비운다. 이제 팀은 DB에서 다시 읽고, members 는 지연 로딩이다

        assertThat(job.report(teamId)).isEqualTo("l3 팀 2명");
    }
}
