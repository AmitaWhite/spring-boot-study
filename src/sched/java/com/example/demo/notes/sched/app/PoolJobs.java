package com.example.demo.notes.sched.app;

import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 2절 — 작업 둘을 같은 앱에 건다. 둘 다 "1초마다"(앞 회차가 끝나고 1초 뒤)다.
 * A 는 5초 걸리고, B 는 바로 끝난다. B 가 제때 도는지 본다.
 */
@Component
@ConditionalOnProperty(name = "sched.job", havingValue = "pool")
class PoolJobs {

    private final AtomicInteger a = new AtomicInteger();
    private final AtomicInteger b = new AtomicInteger();

    @Scheduled(fixedDelay = 1000)
    void jobA() {
        int r = a.incrementAndGet();
        Ev.ev("A", r, "시작");
        Ev.sleep(5000);
        Ev.ev("A", r, "끝");
    }

    @Scheduled(fixedDelay = 1000)
    void jobB() {
        Ev.ev("B", b.incrementAndGet(), "실행");
    }
}
