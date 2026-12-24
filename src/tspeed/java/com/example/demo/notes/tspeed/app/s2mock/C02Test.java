package com.example.demo.notes.tspeed.app.s2mock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

import com.example.demo.notes.tspeed.app.ext.MailSender;
import com.example.demo.notes.tspeed.app.member.MemberService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest
class C02Test {

	@Autowired
	MemberService memberService;

	@MockitoBean
	MailSender mailSender;

	@Test
	void joinSendsMail() {
		memberService.join("c02@x", "n");
		verify(mailSender).send("c02@x", "가입을 환영합니다");
	}
}
