package com.example.demo.notes.sched.app;

import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 3절 — 3초 걸리는 작업을 "1초마다" 건다. 거는 법만 다르다(--sched.mode).
 * 시작할 때 "지금 몇 개가 같이 도나"를 함께 찍는다(같은 메서드가 겹쳐 도는지).
 */
final class PeriodJobs {

    static final AtomicInteger ROUND = new AtomicInteger();
    static final AtomicInteger RUNNING = new AtomicInteger();

    private PeriodJobs() {
    }

    /** 3초 일. burst 면 처음 3회만 3초, 그다음은 0.1초. */
    static void work(String job, boolean burst) {
        int r = ROUND.incrementAndGet();
        int now = RUNNING.incrementAndGet();
        Ev.ev(job, r, "시작 (같이 도는 수 " + now + ")");
        Ev.sleep(burst && r > 3 ? 100 : 3000);
        RUNNING.decrementAndGet();
        Ev.ev(job, r, "끝");
    }

    @Component
    @ConditionalOnProperty(name = "sched.mode", havingValue = "rate")
    static class Rate {
        @Scheduled(fixedRate = 1000)
        void run() {
            work("rate", false);
        }
    }

    @Component
    @ConditionalOnProperty(name = "sched.mode", havingValue = "delay")
    static class Delay {
        @Scheduled(fixedDelay = 1000)
        void run() {
            work("delay", false);
        }
    }

    @Component
    @ConditionalOnProperty(name = "sched.mode", havingValue = "cron")
    static class Cron {
        @Scheduled(cron = "* * * * * *")
        void run() {
            work("cron", false);
        }
    }

    /** fixedRate 에 @Async 를 같이 붙인다. 스케줄러 스레드는 넘기기만 하고, 일은 @Async 실행기가 한다. */
    @Component
    @ConditionalOnProperty(name = "sched.mode", havingValue = "async")
    static class RateAsync {
        @Async
        @Scheduled(fixedRate = 1000)
        public void run() {
            work("async", false);
        }
    }

    @Configuration
    @EnableAsync
    @ConditionalOnProperty(name = "sched.mode", havingValue = "async")
    static class AsyncOn {
    }

    /** fixedRate 인데 처음 3회만 오래 걸린다. 밀린 회차가 어떻게 되나. */
    @Component
    @ConditionalOnProperty(name = "sched.mode", havingValue = "burst")
    static class Burst {
        @Scheduled(fixedRate = 1000)
        void run() {
            work("burst", true);
        }
    }
}
