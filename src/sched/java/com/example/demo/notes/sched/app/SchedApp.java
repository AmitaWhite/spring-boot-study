package com.example.demo.notes.sched.app;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ApplicationListener;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;

/**
 * docs/notes/scheduling 의 실험 대상 앱. 지휘자(SchedLab)가 java 자식 프로세스로 띄운다.
 * 웹 서버는 없다(spring-boot-starter-jdbc 만). 어떤 작업을 걸지는 --sched.job 으로 고른다.
 *
 *   pool   2절 — 작업 A(5초) · B(금방)를 같은 스케줄러에
 *   period 3절 — 3초 걸리는 작업을 1초 주기로 (--sched.mode=rate · delay · cron · async · burst)
 *   error  4절 — 예외를 던지는 작업 (--sched.handler=true 면 ErrorHandler 를 단다)
 *   zone   3절 — 같은 cron 을 zone 없이 · zone 을 주고, 다음 실행 시각만 찍는다
 *   lock   5 · 6절 — DB 정산 · 보고 작업, 서버 둘 (--sched.lock=none · getlock · skiplocked · shedlock)
 *   poollock 5절 — GET_LOCK 을 JdbcTemplate(풀) 로 잡고 놓기 (--sched.getlockMode=jdbc · conn)
 *   long   7절 — 1초씩 여러 단계를 DB 에 적는 작업, 도중에 SIGTERM
 */
@SpringBootApplication
@EnableScheduling
public class SchedApp {

    public static void main(String[] args) {
        SpringApplication app = new SpringApplication(SchedApp.class);
        app.setBannerMode(Banner.Mode.OFF);
        app.run(args);
    }

    /** 스케줄 등록(ScheduledAnnotationBeanPostProcessor, 가장 낮은 우선순위)보다 먼저 기준 시각을 잡는다. */
    @Component
    @Order(Ordered.HIGHEST_PRECEDENCE)
    static class Start implements ApplicationListener<ContextRefreshedEvent> {

        @Value("${sched.t0:0}")
        long t0;

        @Value("${sched.server:-}")
        String server;

        @Override
        public void onApplicationEvent(ContextRefreshedEvent event) {
            Ev.server = server;
            Ev.t0 = t0 > 0 ? t0 : System.currentTimeMillis();
            TaskScheduler ts = event.getApplicationContext()
                    .getBeanProvider(TaskScheduler.class)
                    .getIfAvailable();
            if (ts instanceof ThreadPoolTaskScheduler tp) {
                Ev.info("scheduler=" + ts.getClass().getSimpleName() + " corePoolSize="
                        + tp.getScheduledThreadPoolExecutor().getCorePoolSize() + " prefix="
                        + tp.getThreadNamePrefix());
            } else {
                Ev.info("scheduler=" + (ts == null ? "없음" : ts.getClass().getSimpleName()));
            }
            Ev.info("pid=" + ProcessHandle.current().pid());
        }
    }

    @Component
    static class Closing implements ApplicationListener<ContextClosedEvent> {
        @Override
        public void onApplicationEvent(ContextClosedEvent event) {
            Ev.ev("앱", 0, "컨텍스트 닫기 시작");
        }
    }
}
