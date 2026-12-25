package com.example.demo.notes.tspeed.app.s5lazy;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demo.notes.tspeed.app.member.MemberService;
import com.example.demo.notes.tspeed.app.member.TeamReportJob;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class L2NoTxTest {

    @Autowired
    MemberService memberService;

    @Autowired
    TeamReportJob job; // 트랜잭션 없이 서비스를 부르고, 받은 팀의 members 를 센다

    @Test
    void report() {
        Long teamId = memberService.createTeam("l2", "l2-1@x", "l2-2@x");

        assertThat(job.report(teamId)).isEqualTo("l2 팀 2명");
    }
}
