package com.example.demo.notes.tspeed.app.s5http;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.demo.notes.tspeed.Report;
import com.example.demo.notes.tspeed.app.ext.Seen;
import com.example.demo.notes.tspeed.app.member.MemberRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/** MockMvc: 요청이 테스트와 같은 스레드에서 처리된다. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class H1MockMvcTxTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    MemberRepository members;

    @Test
    void signup() throws Exception {
        mvc.perform(post("/members")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"alice@x\",\"name\":\"n\"}"))
                .andExpect(status().isCreated());
        Report.note("가입을 처리한 스레드: " + Seen.thread + " · 테스트 스레드: "
                + Thread.currentThread().getName());
        Report.note("가입을 처리한 트랜잭션: " + Seen.tx);
        Report.note("테스트 안에서 센 회원 행: " + members.count());
    }
}
