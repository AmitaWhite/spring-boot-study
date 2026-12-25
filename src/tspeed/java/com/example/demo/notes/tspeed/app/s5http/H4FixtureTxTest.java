package com.example.demo.notes.tspeed.app.s5http;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demo.notes.tspeed.Report;
import com.example.demo.notes.tspeed.app.member.MemberRepository;
import com.example.demo.notes.tspeed.app.member.MemberService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.transaction.annotation.Transactional;

/** 반대 방향: 테스트가 트랜잭션 안에서 넣은 준비 데이터를 서버가 보나. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Transactional
class H4FixtureTxTest {

    @LocalServerPort
    int port;

    @Autowired
    MemberService memberService;

    @Autowired
    MemberRepository members;

    @Test
    void serverSeesFixture() throws Exception {
        String before = Http.count(port);
        memberService.join("h4@x", "준비 데이터"); // 테스트 트랜잭션 안에서 넣는다
        String after = Http.count(port);
        Report.note("서버 응답: 넣기 전 " + before + " · 넣은 뒤 " + after);
        Report.note("테스트 안에서 센 회원 행: " + members.count());
        assertThat(after).isNotEqualTo(before);
    }
}
