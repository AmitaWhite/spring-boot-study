package com.example.demo.notes.tspeed.app.s4slice;

import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.demo.notes.tspeed.Report;
import com.example.demo.notes.tspeed.app.member.MemberController;
import com.example.demo.notes.tspeed.app.member.MemberService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** 같은 테스트를 웹 층 슬라이스로: 컨트롤러 하나 + MVC 설정만 띄우고 서비스는 목. */
@WebMvcTest(MemberController.class)
class S2WebMvcTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    ApplicationContext ctx;

    @MockitoBean
    MemberService service;

    @Test
    void count() throws Exception {
        given(service.count()).willReturn(0L);
        mvc.perform(get("/members/count"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(0));
        Report.note(Probe.describe(ctx));
        Report.note(Probe.db(ctx));
    }
}
