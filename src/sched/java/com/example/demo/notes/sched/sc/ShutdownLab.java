package com.example.demo.notes.sched.sc;

import com.example.demo.notes.sched.common.Box;
import com.example.demo.notes.sched.common.Proc;
import com.example.demo.notes.sched.common.Text;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 7절 — 1초마다 단계 하나를 DB 에 적는 @Scheduled 작업이 2단계를 적은 순간 SIGTERM 을 보낸다.
 * 작업은 끝까지 가나(끝 행), 반쯤에서 끊기나, 프로세스는 언제 끝나나.
 */
public final class ShutdownLab {

    private ShutdownLab() {}

    public static void run(Lab lab) {
        String[][] variants = {
            {"기본 · 10단계", "10", ""},
            {"기본 · 40단계", "40", ""},
            {
                "await-termination · 10단계",
                "10",
                "--spring.task.scheduling.shutdown.await-termination=true "
                        + "--spring.task.scheduling.shutdown.await-termination-period=60s"
            },
            {
                "await-termination · 40단계",
                "40",
                "--spring.task.scheduling.shutdown.await-termination=true "
                        + "--spring.task.scheduling.shutdown.await-termination-period=60s"
            },
            {"await-termination 만(기간 없음) · 10단계", "10", "--spring.task.scheduling.shutdown.await-termination=true"},
            {"가상 스레드 · 10단계", "10", "--spring.threads.virtual.enabled=true"},
            {"cron · 10단계", "10", "--sched.longMode=cron"},
            {"가상 스레드 · cron · 10단계", "10", "--spring.threads.virtual.enabled=true --sched.longMode=cron"},
            {
                "가상 스레드 · cron · await-termination(+기간 60s) · 10단계",
                "10",
                "--spring.threads.virtual.enabled=true --sched.longMode=cron"
                        + " --spring.task.scheduling.shutdown.await-termination=true"
                        + " --spring.task.scheduling.shutdown.await-termination-period=60s"
            }
        };
        System.out.println(
                "작업: @Scheduled(initialDelay = 300, fixedDelay = 1시간) — cron 줄은 cron = \"* * * * * *\" 에서 한 번만. 1초마다 step 행 하나, 다 하면 끝 행(step=0)");
        System.out.println("2단계를 적은 순간 SIGTERM. 시각은 SIGTERM 부터. 로그는 WARN 이상 + Hikari · 생명주기 INFO");
        for (String[] v : variants) {
            if (lab.skip(v[0] + (v[2].isEmpty() ? "" : " (" + v[2] + ")"))) {
                continue;
            }
            for (int rep = 1; rep <= lab.reps; rep++) {
                Box.exec(
                        "DROP TABLE IF EXISTS step",
                        "CREATE TABLE step (id BIGINT AUTO_INCREMENT PRIMARY KEY, step INT NOT NULL, at_ms BIGINT NOT NULL)");
                List<String> args = Lab.db("long");
                args.addAll(List.of(
                        "--sched.steps=" + v[1],
                        "--logging.level.root=WARN",
                        "--logging.level.com.zaxxer.hikari.HikariDataSource=INFO",
                        "--logging.level.org.springframework.context.support.DefaultLifecycleProcessor=INFO"));
                if (!v[2].isEmpty()) {
                    args.addAll(List.of(v[2].split(" ")));
                }
                if (lab.opt.containsKey("beans")) {
                    // 빈을 만든 순서(파괴는 그 반대)를 로그로 남긴다: 앱 출력 파일에서 'Creating shared instance'
                    args.add(
                            "--logging.level.org.springframework.beans.factory.support.DefaultListableBeanFactory=DEBUG");
                }
                Proc p = Proc.start(v[0], lab.log(v[0], rep, "app"), args);
                long term;
                int code;
                long exitMs;
                try {
                    if (!p.await(evs -> evs.stream().anyMatch(e -> e.what().startsWith("2단계 적음")), 30_000)) {
                        throw new IllegalStateException("2단계까지 가지 않았다:\n" + p.raw());
                    }
                    p.term();
                    term = System.currentTimeMillis();
                    code = p.waitExit(90_000);
                    exitMs = System.currentTimeMillis() - term;
                } finally {
                    p.ensureDead();
                }
                long steps = Box.num("SELECT COUNT(*) FROM step WHERE step > 0");
                long done = Box.num("SELECT COUNT(*) FROM step WHERE step = 0");
                List<String> logs = logLines(p.raw(), term);
                if (rep == 1) {
                    List<Proc.Ev> evs = p.events().stream()
                            .filter(e -> e.epoch() >= term - 1500)
                            .map(e -> new Proc.Ev(
                                    e.epoch(), e.epoch() - term, e.thread(), e.server(), e.job(), e.round(), e.what()))
                            .toList();
                    evs.forEach(e -> System.out.println("   " + Text.ev(e, false)));
                    logs.forEach(l -> System.out.println("   로그 " + l));
                }
                String last = p.events().stream()
                        .filter(e -> e.job().equals("긴작업"))
                        .reduce((a, b) -> b)
                        .map(e -> e.what() + " (+" + (e.epoch() - term) + "ms)")
                        .orElse("-");
                System.out.println("   " + rep + "회: 종료 코드 " + code + " · SIGTERM 뒤 " + exitMs + "ms 에 끝남 · 적힌 단계 "
                        + steps + "/" + v[1] + " · 끝 행 " + done + " · 작업의 마지막 사건: " + last);
            }
        }
    }

    /** 앱 로그 줄(EV 아닌 것)을 "+ms 내용"으로. 시각은 Boot 기본 형식의 맨 앞 칸. */
    static List<String> logLines(String raw, long term) {
        List<String> out = new ArrayList<>();
        for (String l : raw.split("\n")) {
            if (l.startsWith("EV|") || l.startsWith("INFO|") || l.isBlank() || l.startsWith("\t")) {
                continue;
            }
            String[] f = l.trim().split("\\s+", 2);
            try {
                long at = OffsetDateTime.parse(f[0]).toInstant().toEpochMilli();
                String msg = l.replaceAll("^.*?\\]\\s+\\S+\\s+:\\s+", "");
                String lvl = l.replaceAll("^\\S+\\s+(\\w+).*$", "$1");
                out.add(Text.lpad("+" + (at - term) + "ms", 9) + " " + lvl + " "
                        + (msg.length() > 90 ? msg.substring(0, 90) + "…" : msg));
            } catch (RuntimeException e) {
                out.add("          " + (l.length() > 100 ? l.substring(0, 100) + "…" : l));
            }
        }
        return out;
    }
}
