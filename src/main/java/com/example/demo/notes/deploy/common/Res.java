package com.example.demo.notes.deploy.common;

/** 요청 하나의 결과를 클라이언트가 본 그대로 나눈다. */
public enum Res {
    OK("성공"),            // 2xx
    S503("503"),           // 서버가 거절을 응답으로 알려 줌
    S5XX("5xx"),           // 그 밖의 서버 오류 응답
    REFUSED("연결 거절"),  // connect 단계에서 RST — 듣는 소켓이 없음
    RESET("리셋"),         // 연결 뒤 RST (보내기 · 읽기 중)
    EOF("EOF"),            // 응답 한 바이트도 없이 연결이 닫힘
    TIMEOUT("시간 초과"),
    ERROR("기타");

    public final String ko;

    Res(String ko) {
        this.ko = ko;
    }

    public boolean failed() {
        return this != OK;
    }
}
