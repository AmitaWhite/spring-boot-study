package com.example.demo.notes.sched.app;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.scheduling.config.CronTask;
import org.springframework.scheduling.config.ScheduledTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.stereotype.Component;

/**
 * 3절 — cron 은 어느 시간대의 "3시"인가. 같은 식을 zone 없이 · zone 을 주고 걸어 두고,
 * 스케줄러가 잡은 다음 실행 시각을 찍는다(실제로 돌기를 기다리지 않는다).
 */
@Component
@ConditionalOnProperty(name = "sched.job", havingValue = "zone")
class ZoneJobs {

    static final DateTimeFormatter F = DateTimeFormatter.ofPattern("MM-dd HH:mm");

    @org.springframework.scheduling.annotation.Scheduled(cron = "0 0 3 * * *")
    void noZone() {
    }

    @org.springframework.scheduling.annotation.Scheduled(cron = "0 0 3 * * *", zone = "Asia/Seoul")
    void seoulZone() {
    }

    @Component
    @ConditionalOnProperty(name = "sched.job", havingValue = "zone")
    static class Print implements ApplicationListener<ApplicationReadyEvent> {

        final java.util.List<ScheduledTaskHolder> holders;

        Print(java.util.List<ScheduledTaskHolder> holders) {
            this.holders = holders;
        }

        @Override
        public void onApplicationEvent(ApplicationReadyEvent event) {
            Ev.info("JVM 기본 시간대 " + ZoneId.systemDefault());
            for (ScheduledTaskHolder h : holders) {
                for (ScheduledTask t : h.getScheduledTasks()) {
                    if (!(t.getTask() instanceof CronTask ct)) {
                        continue;
                    }
                    String name = t.getTask().toString();
                    name = name.substring(name.lastIndexOf('.') + 1);
                    // nextExecution 은 "지금 + 남은 지연"이라 ms 가 조금 모자란다. 가까운 초로 맞춘다
                    Instant next = t.nextExecution().plusMillis(500).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
                    Ev.info("다음 " + name + " | " + ct.getExpression() + " | "
                            + next.atZone(ZoneId.of("UTC")).format(F) + " UTC | "
                            + next.atZone(ZoneId.of("Asia/Seoul")).format(F) + " 서울");
                }
            }
        }
    }
}
