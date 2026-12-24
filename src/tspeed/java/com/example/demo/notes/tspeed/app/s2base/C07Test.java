package com.example.demo.notes.tspeed.app.s2base;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.Test;

class C07Test extends MockedBase {

	@Test
	void welcomePriceFromMock() {
		given(priceClient.price(anyString())).willReturn(1000);
		assertThat(memberService.welcomePrice()).isEqualTo(1000);
	}
}
