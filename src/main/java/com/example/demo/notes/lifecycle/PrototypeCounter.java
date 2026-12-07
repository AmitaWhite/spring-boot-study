package com.example.demo.notes.lifecycle;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * prototype 스코프로 등록되는 빈. {@link LifecycleConfig}에서 @Scope로 지정한다.
 *
 * created는 static이라 "지금까지 몇 개의 인스턴스가 만들어졌는가"를 누적해서 보여주고,
 * instanceId는 인스턴스마다 다르므로 매 요청이 새 객체인지 확인하는 데 쓴다.
 */
public class PrototypeCounter {

    private static final AtomicInteger CREATED = new AtomicInteger();

    private final int instanceId = CREATED.incrementAndGet();

    public int getInstanceId() {
        return instanceId;
    }

    public int getIdentityHashCode() {
        return System.identityHashCode(this);
    }

    public static int getTotalCreated() {
        return CREATED.get();
    }
}
