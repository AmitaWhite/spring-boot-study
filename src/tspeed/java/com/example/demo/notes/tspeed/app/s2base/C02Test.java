package com.example.demo.notes.tspeed.app.s2base;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.Test;

class C02Test extends MockedBase {

	@Test
	void joinSendsMail() {
		memberService.join("c02@x", "n");
		verify(mailSender).send("c02@x", "가입을 환영합니다");
	}
}
