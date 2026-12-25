package com.example.demo.notes.sched.app;

import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 7절 — 한 번 도는 작업. 1초마다 단계 하나를 DB 에 적고, 다 하면 "끝" 행을 적는다.
 * 도중에 SIGTERM 이 오면 어디까지 적히나.
 * 거는 법(--sched.longMode): delay(기본, 시작 0.3초 뒤 fixedDelay) · cron(다음 정각 초, 한 번만)
 */
@Component
@ConditionalOnProperty(name = "sched.job", havingValue = "long")
class LongJob {

    private final AtomicBoolean ran = new AtomicBoolean();

    @Value("${sched.longMode:delay}")
    String mode;

    private final JdbcTemplate jdbc;

    @Value("${sched.steps:10}")
    int steps;

    LongJob(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Scheduled(initialDelay = 300, fixedDelay = 3_600_000)
    void byDelay() {
        if (mode.equals("delay")) {
            work();
        }
    }

    @Scheduled(cron = "* * * * * *")
    void byCron() {
        if (mode.equals("cron") && ran.compareAndSet(false, true)) {
            work();
        }
    }

    void work() {
        Ev.ev("긴작업", 1, "시작 (" + steps + "단계)");
        for (int i = 1; i <= steps; i++) {
            try {
                jdbc.update("INSERT INTO step(step, at_ms) VALUES (?, ?)", i, System.currentTimeMillis());
            } catch (RuntimeException e) {
                Ev.ev("긴작업", 1, i + "단계 DB 실패 " + e.getClass().getSimpleName());
                return;
            }
            Ev.ev("긴작업", 1, i + "단계 적음");
            if (Ev.sleep(1000)) {
                Ev.ev("긴작업", 1, i + "단계 뒤 인터럽트");
                return;
            }
        }
        try {
            jdbc.update("INSERT INTO step(step, at_ms) VALUES (?, ?)", 0, System.currentTimeMillis());
            Ev.ev("긴작업", 1, "끝 행 적음");
        } catch (RuntimeException e) {
            Ev.ev("긴작업", 1, "끝 행 DB 실패 " + e.getClass().getSimpleName());
        }
    }
}
