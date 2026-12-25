package com.example.demo.notes.tspeed.app.ext;

/** 관찰용: 마지막 가입(MemberService.join)을 처리한 스레드와 트랜잭션 이름(6-3절). */
public final class Seen {

    public static volatile String thread = "?";
    public static volatile String tx = "?";

    private Seen() {}
}
