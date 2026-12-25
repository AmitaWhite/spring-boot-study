package com.example.demo.notes.tspeed.app.ext;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 실제 구현 대신 쓰는 간단한 빈. 실제 앱이라면 HTTP · SMTP 를 부르는 곳이다. */
@Configuration
public class FakeClients {

    @Bean
    PriceClient priceClient() {
        return item -> 4500;
    }

    @Bean
    MailSender mailSender() {
        return (to, text) -> {};
    }
}
