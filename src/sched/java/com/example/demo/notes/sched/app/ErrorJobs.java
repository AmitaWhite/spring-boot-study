package com.example.demo.notes.sched.app;

import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.task.ThreadPoolTaskSchedulerCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 4절 — 1초마다 도는 작업이 1회 · 3회에 예외를 던진다.
 * 다음 회차는 도나, 로그는 무엇이 남나. --sched.handler=true 면 스케줄러에 ErrorHandler 를 단다.
 */
@Component
@ConditionalOnProperty(name = "sched.job", havingValue = "error")
class ErrorJobs {

    private final AtomicInteger round = new AtomicInteger();

    @Scheduled(fixedRate = 1000)
    void settle() {
        int r = round.incrementAndGet();
        Ev.ev("정산", r, "시작");
        if (r % 2 == 1) {
            throw new IllegalStateException("정산 " + r + "회 실패: 거래처 응답 없음");
        }
        Ev.ev("정산", r, "끝");
    }

    @Configuration
    @ConditionalOnProperty(name = "sched.handler", havingValue = "true")
    static class Handler {
        /** Boot 가 만드는 ThreadPoolTaskScheduler 에 ErrorHandler 를 단다. 예외 하나에 한 줄 + 세기. */
        @Bean
        ThreadPoolTaskSchedulerCustomizer errorHandler() {
            AtomicInteger failures = new AtomicInteger();
            return scheduler -> scheduler.setErrorHandler(t -> Ev.ev(
                    "핸들러", failures.incrementAndGet(), "실패 " + t.getClass().getSimpleName() + ": " + t.getMessage()));
        }
    }
}
