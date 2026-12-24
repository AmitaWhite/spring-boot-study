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
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest
class C03Test {

	@Autowired
	MemberService memberService;

	@MockitoBean
	PriceClient priceClient;

	@Test
	void welcomePriceFromMock() {
		given(priceClient.price(anyString())).willReturn(1000);
		assertThat(memberService.welcomePrice()).isEqualTo(1000);
	}
}
