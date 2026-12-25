package com.example.demo.notes.sched.sc;

import com.example.demo.notes.sched.common.Box;
import com.example.demo.notes.sched.common.Proc;
import com.example.demo.notes.sched.common.Text;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/**
 * 3절 — 3초 걸리는 작업을 "1초마다" 건다. 거는 법만 바꿔 처음 10초를 본다.
 * 스케줄러 스레드는 4개로 늘려 둔다(스레드가 모자라서 못 겹치는 것과 구분하려고).
 */
public final class PeriodLab {

    private PeriodLab() {}

    public static void run(Lab lab) {
        String pool4 = "--spring.task.scheduling.pool.size=4";
        String virt = "--spring.threads.virtual.enabled=true";
        String[][] variants = {
            {"fixedRate", "rate", pool4, "10000"},
            {"fixedDelay", "delay", pool4, "10000"},
            {"cron", "cron", pool4, "10000"},
            {"fixedRate+@Async", "async", "", "10000"},
            {"fixedRate+가상 스레드", "rate", virt, "10000"},
            {"cron+가상 스레드", "cron", virt, "10000"},
            {"fixedDelay+가상 스레드", "delay", virt, "10000"},
            {"fixedRate 밀림(처음 3회만 3초)", "burst", pool4, "12000"}
        };
        System.out.println(
                "작업: 한 번에 3초(Thread.sleep). 1초마다 = fixedRate = 1000 · fixedDelay = 1000 · cron \"* * * * * *\"");
        System.out.println("스케줄러 스레드 4개(spring.task.scheduling.pool.size=4). @Async · 가상 스레드 줄은 그 설정만 준다");
        System.out.println("시각은 컨텍스트가 뜬 순간부터. '같이' = 그 회차가 시작할 때 같은 메서드가 몇 개 돌고 있었나(자기 포함)");
        for (String[] v : variants) {
            if (lab.skip(v[0])) {
                continue;
            }
            long window = Long.parseLong(v[3]);
            for (int rep = 1; rep <= lab.reps; rep++) {
                List<String> args = Lab.noDb("period");
                args.add("--sched.mode=" + v[1]);
                args.add("--logging.level.root=WARN");
                if (!v[2].isEmpty()) {
                    args.add(v[2]);
                }
                Proc p = Proc.start(v[0], lab.log(v[0], rep, "app"), args);
                try {
                    if (!p.await(evs -> !evs.isEmpty(), 30_000)) {
                        throw new IllegalStateException("앱이 뜨지 않았다:\n" + p.raw());
                    }
                    Box.sleep(window + 300);
                } finally {
                    p.kill();
                    p.waitExit(10_000);
                }
                List<Proc.Ev> starts = p.events().stream()
                        .filter(e -> e.ms() <= window && e.what().startsWith("시작"))
                        .toList();
                if (rep == 1) {
                    p.infos().stream()
                            .filter(s -> s.startsWith("scheduler"))
                            .forEach(s -> System.out.println("   " + s));
                    starts.forEach(e -> System.out.println("   " + Text.ev(e, false)));
                }
                List<Long> at = starts.stream().map(Proc.Ev::ms).toList();
                List<Long> gaps = new ArrayList<>();
                for (int i = 1; i < at.size(); i++) {
                    gaps.add(at.get(i) - at.get(i - 1));
                }
                int max = starts.stream()
                        .mapToInt(e -> Integer.parseInt(e.what().replaceAll("\\D+", "")))
                        .max()
                        .orElse(0);
                TreeSet<String> threads = new TreeSet<>();
                starts.forEach(e -> threads.add(e.thread().replaceAll("-\\d+(\\(가상\\))?$", "-N$1")));
                System.out.println("   " + rep + "회: " + window / 1000 + "초 안에 시작 " + starts.size() + "번 · 시작 간격(ms) "
                        + gaps + " · 같이 최대 " + max + " · 스레드 " + threads + " " + countThreads(starts) + "개");
            }
        }
    }

    static long countThreads(List<Proc.Ev> evs) {
        return evs.stream().map(Proc.Ev::thread).distinct().count();
    }
}
