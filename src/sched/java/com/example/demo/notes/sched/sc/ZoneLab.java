package com.example.demo.notes.sched.sc;

import com.example.demo.notes.sched.common.Proc;
import com.example.demo.notes.sched.common.Text;
import java.util.List;

/**
 * 3절 — 같은 cron "0 0 3 * * *" 를 JVM 기본 시간대만 바꿔 띄우고, 스케줄러가 잡은 다음 실행 시각을 본다.
 * 메서드 둘: noZone(zone 없음) · seoulZone(zone = "Asia/Seoul"). Docker 없이 돈다.
 */
public final class ZoneLab {

    private ZoneLab() {}

    public static void run(Lab lab) {
        System.out.println("작업 둘: @Scheduled(cron = \"0 0 3 * * *\") noZone · 같은 식에 zone = \"Asia/Seoul\" seoulZone");
        System.out.println("JVM 기본 시간대는 -Duser.timezone 으로 준다(컨테이너 이미지에 시간대가 없으면 UTC)");
        for (String tz : List.of("Asia/Seoul", "UTC")) {
            if (lab.skip("JVM 기본 시간대 " + tz)) {
                continue;
            }
            String first = null;
            for (int rep = 1; rep <= lab.reps; rep++) {
                List<String> args = Lab.noDb("zone");
                args.add("--logging.level.root=WARN");
                Proc p = Proc.start(tz, lab.log(tz, rep, "app"), List.of("-Duser.timezone=" + tz), args);
                List<String> lines;
                try {
                    long until = System.currentTimeMillis() + 30_000;
                    while (p.infos().stream().filter(s -> s.startsWith("다음")).count() < 2) {
                        if (System.currentTimeMillis() > until || !p.alive()) {
                            throw new IllegalStateException("앱이 다음 실행을 찍지 않았다:\n" + p.raw());
                        }
                        com.example.demo.notes.sched.common.Box.sleep(20);
                    }
                    lines = p.infos().stream()
                            .filter(s -> s.startsWith("JVM") || s.startsWith("다음"))
                            .sorted()
                            .toList();
                } finally {
                    p.kill();
                    p.waitExit(10_000);
                }
                String joined = String.join("\n", lines);
                if (rep == 1) {
                    first = joined;
                    for (String l : lines) {
                        if (l.startsWith("다음")) {
                            String[] f = l.substring(3).split(" \\| ");
                            System.out.println(
                                    "   " + Text.pad(f[0], 10) + "  \"" + f[1] + "\"  다음 실행 " + f[2] + " = " + f[3]);
                        } else {
                            System.out.println("   " + l);
                        }
                    }
                } else {
                    System.out.println("   " + rep + "회: " + (joined.equals(first) ? "1회와 같음" : "1회와 다름\n" + joined));
                }
            }
        }
    }
}
