package com.example.demo.notes.sched.sc;

import com.example.demo.notes.sched.common.Box;
import com.example.demo.notes.sched.common.Proc;
import com.example.demo.notes.sched.common.Text;
import java.util.List;
import java.util.TreeSet;

/**
 * 2절 — 작업 A(1초마다, 5초 걸림)와 B(1초마다, 금방)를 한 앱에 건다. 처음 5.9초만 본다.
 * 변형: 기본 · spring.task.scheduling.pool.size=2 · spring.threads.virtual.enabled=true
 *       · spring.task.execution.pool.core-size=2(이름이 비슷한 @Async 실행기 설정)
 */
public final class PoolLab {

    static final long WINDOW = 5_900;

    private PoolLab() {}

    public static void run(Lab lab) {
        String[][] variants = {
            {"기본", ""},
            {"pool.size=2", "--spring.task.scheduling.pool.size=2"},
            {"가상 스레드", "--spring.threads.virtual.enabled=true"},
            // 이름이 비슷한 @Async 실행기 설정. 스케줄러 스레드 수는 바뀌지 않는다
            {"execution.pool.core-size=2", "--spring.task.execution.pool.core-size=2"}
        };
        System.out.println("작업 A: @Scheduled(fixedDelay = 1000), 한 번에 5초 · 작업 B: @Scheduled(fixedDelay = 1000), 바로 끝남");
        System.out.println("처음 " + WINDOW + "ms 동안의 사건. 시각은 컨텍스트가 뜬 순간(스케줄 등록 직전)부터");
        for (String[] v : variants) {
            if (lab.skip(v[0] + (v[1].isEmpty() ? " (설정 없음)" : " (" + v[1] + ")"))) {
                continue;
            }
            for (int rep = 1; rep <= lab.reps; rep++) {
                List<String> args = Lab.noDb("pool");
                args.add("--logging.level.root=WARN");
                if (!v[1].isEmpty()) {
                    args.add(v[1]);
                }
                Proc p = Proc.start(v[0], lab.log(v[0], rep, "app"), args);
                try {
                    if (!p.await(evs -> !evs.isEmpty(), 30_000)) {
                        throw new IllegalStateException("앱이 뜨지 않았다:\n" + p.raw());
                    }
                    Box.sleep(WINDOW + 300);
                } finally {
                    p.kill();
                    p.waitExit(10_000);
                }
                List<Proc.Ev> evs =
                        p.events().stream().filter(e -> e.ms() <= WINDOW).toList();
                if (rep == 1) {
                    p.infos().stream()
                            .filter(s -> s.startsWith("scheduler"))
                            .forEach(s -> System.out.println("   " + s));
                    evs.forEach(e -> System.out.println("   " + Text.ev(e, false)));
                }
                List<Long> b = evs.stream()
                        .filter(e -> e.job().equals("B"))
                        .map(Proc.Ev::ms)
                        .toList();
                TreeSet<String> threads = new TreeSet<>();
                evs.forEach(e -> threads.add(e.thread()));
                System.out.println("   " + rep + "회: B 실행 " + b.size() + "번 " + b + " · 스레드 " + threads);
            }
        }
    }
}
