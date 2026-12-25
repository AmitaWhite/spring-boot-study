package com.example.demo.notes.sched.sc;

import com.example.demo.notes.sched.common.Proc;
import com.example.demo.notes.sched.common.Text;
import java.util.List;

/**
 * 4절 — 1초마다 도는 "정산"이 1회 · 3회에 예외를 던진다. 4회가 끝날 때까지 본다.
 * 로그 설정은 Boot 기본값(콘솔, INFO) 그대로다. 앱 출력에서 ERROR 줄과 그 아래 스택 줄을 센다.
 */
public final class ErrorLab {

    private ErrorLab() {}

    public static void run(Lab lab) {
        String[][] variants = {{"기본", ""}, {"ErrorHandler", "--sched.handler=true"}};
        System.out.println("작업: @Scheduled(fixedRate = 1000), 홀수 회차에 IllegalStateException");
        for (String[] v : variants) {
            if (lab.skip(v[0] + (v[1].isEmpty() ? " (설정 없음)" : " (스케줄러에 ErrorHandler)"))) {
                continue;
            }
            for (int rep = 1; rep <= lab.reps; rep++) {
                List<String> args = Lab.noDb("error");
                if (!v[1].isEmpty()) {
                    args.add(v[1]);
                }
                Proc p = Proc.start(v[0], lab.log(v[0], rep, "app"), args);
                try {
                    if (!p.await(
                            evs -> evs.stream()
                                    .anyMatch(e -> e.round() == 4 && e.what().equals("끝")),
                            30_000)) {
                        throw new IllegalStateException("4회가 끝나지 않았다:\n" + p.raw());
                    }
                } finally {
                    p.kill();
                    p.waitExit(10_000);
                }
                String[] lines = p.raw().split("\n");
                int error = 0;
                int warn = 0;
                int stack = 0;
                int app = 0;
                String firstError = null;
                for (String l : lines) {
                    if (l.startsWith("EV|") || l.startsWith("INFO|")) {
                        continue;
                    }
                    app++;
                    if (l.contains(" ERROR ")) {
                        error++;
                        if (firstError == null) {
                            firstError = l;
                        }
                    } else if (l.contains(" WARN ")) {
                        warn++;
                    } else if (l.startsWith("\tat ")
                            || l.startsWith("\t... ")
                            || l.startsWith("java.")
                            || l.startsWith("Caused by")) {
                        stack++;
                    }
                }
                if (rep == 1) {
                    p.events().forEach(e -> System.out.println("   " + Text.ev(e, false)));
                    if (firstError != null) {
                        System.out.println("   첫 ERROR 줄(로그 그대로, 시각 · pid 뒤를 줄임):");
                        System.out.println(
                                "     " + firstError.replaceAll("^\\S+\\s+", "").replaceAll("\\s+", " "));
                        lines(lines, firstError);
                    }
                }
                System.out.println("   " + rep + "회: 앱 로그 " + app + "줄 · ERROR " + error + "줄 · WARN " + warn
                        + "줄 · 스택 트레이스 줄 " + stack + "줄 · 4회까지 시작 "
                        + p.events().stream()
                                .filter(e -> e.what().equals("시작") && e.round() <= 4)
                                .count() + "번");
            }
        }
    }

    /** 첫 ERROR 줄 바로 아래 몇 줄. */
    static void lines(String[] lines, String first) {
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].equals(first)) {
                for (int j = i + 1; j < Math.min(lines.length, i + 4); j++) {
                    String l = lines[j].replace("\t", "    ");
                    System.out.println("     " + (l.length() > 70 ? l.substring(0, 70) + "…" : l));
                }
                return;
            }
        }
    }
}
