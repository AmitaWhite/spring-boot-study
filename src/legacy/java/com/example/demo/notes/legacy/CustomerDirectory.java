package com.example.demo.notes.legacy;

import com.example.demo.notes.legacy.Order.Grade;

/**
 * 고객 등급을 운영 DB에서 읽는 static 유틸 — 흔히 보는 모양을 흉내 냈다.
 * 운영에서는 커넥션 풀이 떠 있어야만 동작한다. 테스트 JVM에는 그게 없다.
 */
public final class CustomerDirectory {

    private CustomerDirectory() {}

    public static Grade gradeOf(long customerId) {
        throw new IllegalStateException("고객 DB 연결 없음 (customerId=" + customerId + ")");
    }
}
