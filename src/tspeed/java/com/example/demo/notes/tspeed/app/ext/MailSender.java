package com.example.demo.notes.tspeed.app.ext;

/** 메일 발송(흉내). 테스트에서 목으로 바꿔 보는 대상. */
public interface MailSender {
    void send(String to, String text);
}
