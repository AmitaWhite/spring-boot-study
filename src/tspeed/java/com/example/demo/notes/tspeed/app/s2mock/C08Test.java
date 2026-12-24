package com.example.demo.notes.tspeed.app.s2mock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

import com.example.demo.notes.tspeed.app.ext.PriceClient;
import com.example.demo.notes.tspeed.app.member.MemberService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;

/** 옛 @MockBean(Spring Boot 3.4 부터 deprecated). C01 과 같은 타입 · 같은 필드 이름. */
@SpringBootTest
@SuppressWarnings("removal")
class C08Test {

	@Autowired
	MemberService memberService;

	@MockBean
	PriceClient priceClient;

	@Test
	void welcomePriceFromMock() {
		given(priceClient.price(anyString())).willReturn(1000);
		assertThat(memberService.welcomePrice()).isEqualTo(1000);
	}
}
