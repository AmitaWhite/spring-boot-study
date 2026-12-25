package com.example.demo.notes.tspeed.app.s5http;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demo.notes.tspeed.Report;
import com.example.demo.notes.tspeed.app.ext.Seen;
import com.example.demo.notes.tspeed.app.member.MemberRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.transaction.annotation.Transactional;

/** RANDOM_PORT: 진짜 Tomcat 이 빈 포트에 뜨고, 요청은 Tomcat 의 스레드가 처리한다. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Transactional
class H2RandomPortTxTest {

    @LocalServerPort
    int port;

    @Autowired
    MemberRepository members;

    @Test
    void signup() throws Exception {
        int status = Http.join(port, "alice@x");
        Report.note("응답 " + status);
        Report.note("가입을 처리한 스레드: " + Seen.thread + " · 테스트 스레드: "
                + Thread.currentThread().getName());
        Report.note("가입을 처리한 트랜잭션: " + Seen.tx);
        Report.note("테스트 안에서 센 회원 행: " + members.count());
        assertThat(status).isEqualTo(201);
    }
}
