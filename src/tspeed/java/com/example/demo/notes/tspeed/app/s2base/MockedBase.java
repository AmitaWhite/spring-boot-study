package com.example.demo.notes.tspeed.app.s2base;

import com.example.demo.notes.tspeed.app.ext.MailSender;
import com.example.demo.notes.tspeed.app.ext.PriceClient;
import com.example.demo.notes.tspeed.app.member.MemberService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** 목 조합을 한 곳에. 자식 클래스는 필요한 목만 스텁한다. */
@SpringBootTest
abstract class MockedBase {

    @Autowired
    protected MemberService memberService;

    @MockitoBean
    protected PriceClient priceClient;

    @MockitoBean
    protected MailSender mailSender;
}
