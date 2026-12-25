package com.example.demo.notes.tspeed.app.s4slice;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.demo.notes.tspeed.Report;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.web.servlet.MockMvc;

/** 컨트롤러 테스트를 앱 전체로: @SpringBootTest + MockMvc. */
@SpringBootTest
@AutoConfigureMockMvc
class S1FullTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    ApplicationContext ctx;

    @Test
    void count() throws Exception {
        mvc.perform(get("/members/count"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(0));
        Report.note(Probe.describe(ctx));
        Report.note(Probe.db(ctx));
    }
}
