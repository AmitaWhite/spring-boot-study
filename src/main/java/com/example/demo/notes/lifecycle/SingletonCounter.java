package com.example.demo.notes.lifecycle;

import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.stereotype.Component;

/**
 * 기본 스코프(singleton) 빈. @Component만 붙이면 컨테이너 전체에 딱 하나만 존재한다.
 *
 * hitCount는 이 빈이 왜 상태를 가지면 위험한지 보여주기 위한 필드다.
 * 모든 요청이 같은 인스턴스를 공유하므로 이 값은 계속 누적된다.
 */
@Component
public class SingletonCounter {

    private static final AtomicInteger CREATED = new AtomicInteger();

    private final int instanceId = CREATED.incrementAndGet();
    private final AtomicInteger hitCount = new AtomicInteger();

    public int getInstanceId() {
        return instanceId;
    }

    public int getIdentityHashCode() {
        return System.identityHashCode(this);
    }

    public int hit() {
        return hitCount.incrementAndGet();
    }
}
