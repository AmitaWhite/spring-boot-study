package com.example.demo.notes.commit;

import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

/** 메일 발송 흉내. 보내면 한 줄 찍고 센다 — 한 번 나간 메일은 되돌릴 수 없다. */
@Component
public class FakeMail {

    final AtomicInteger sent = new AtomicInteger();

    public void send(String text) {
        sent.incrementAndGet();
        System.out.println("    ✉ 메일 발송: " + text);
    }
}
