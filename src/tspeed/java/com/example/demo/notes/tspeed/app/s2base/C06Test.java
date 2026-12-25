package com.example.demo.notes.tspeed.app.s2base;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.Test;

class C06Test extends MockedBase {

    @Test
    void welcomePriceFromMock() {
        given(priceClient.price(anyString())).willReturn(1000);
        assertThat(memberService.welcomePrice()).isEqualTo(1000);
    }

    @Test
    void joinSendsMail() {
        memberService.join("c06@x", "n");
        verify(mailSender).send("c06@x", "가입을 환영합니다");
    }
}
