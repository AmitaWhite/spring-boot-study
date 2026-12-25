package com.example.demo.notes.sched;

import com.example.demo.notes.sched.common.Box;
import com.example.demo.notes.sched.sc.ErrorLab;
import com.example.demo.notes.sched.sc.KillLab;
import com.example.demo.notes.sched.sc.Lab;
import com.example.demo.notes.sched.sc.PeriodLab;
import com.example.demo.notes.sched.sc.PoolLab;
import com.example.demo.notes.sched.sc.PoolLockLab;
import com.example.demo.notes.sched.sc.ShutdownLab;
import com.example.demo.notes.sched.sc.TwiceLab;
import com.example.demo.notes.sched.sc.ZoneLab;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * docs/notes/scheduling 의 실험 지휘자. 실험 대상 앱(app/SchedApp)을 java 자식 프로세스로 띄우고,
 * 앱이 찍은 사건 줄(EV|...)을 모아 표로 찍는다.
 *
 *   ./gradlew -q schedLab -Pscenario=pool
 *   ./gradlew -q schedLab -Pscenario=twice -Pargs='--sched.reps=1'
 *
 * 시나리오: pool · period · zone · error · twice · poollock · atleast · kill · shutdown · down(컨테이너 지우기)
 */
public final class SchedLab {

    private static final Set<String> NEEDS_DB = Set.of("twice", "atleast", "poollock", "kill", "shutdown");

    private SchedLab() {}

    public static void main(String[] args) throws Exception {
        Map<String, String> opt = new HashMap<>();
        for (String a : args) {
            if (a.startsWith("--sched.") && a.contains("=")) {
                opt.put(a.substring(8, a.indexOf('=')), a.substring(a.indexOf('=') + 1));
            }
        }
        String scenario = opt.getOrDefault("scenario", "pool");
        if (scenario.equals("down")) {
            Box.down();
            return;
        }
        if (NEEDS_DB.contains(scenario)) {
            Box.up();
        }
        Lab lab = new Lab(scenario, Integer.parseInt(opt.getOrDefault("reps", "3")), opt.get("only"), opt);
        System.out.println("# schedLab " + scenario + " · "
                + ZonedDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss xxx")));
        System.out.println("# JDK " + System.getProperty("java.vm.vendor") + " " + Runtime.version() + " · Spring Boot "
                + org.springframework.boot.SpringBootVersion.getVersion() + " · 반복 " + lab.reps + "회");
        if (NEEDS_DB.contains(scenario)) {
            System.out.println("# MySQL " + Box.version() + " (" + Box.NAME + ", 127.0.0.1:" + Box.PORT + ")");
        }
        System.out.println();
        switch (scenario) {
            case "pool" -> PoolLab.run(lab);
            case "period" -> PeriodLab.run(lab);
            case "error" -> ErrorLab.run(lab);
            case "zone" -> ZoneLab.run(lab);
            case "twice" -> TwiceLab.run(lab, false);
            case "poollock" -> PoolLockLab.run(lab);
            case "atleast" -> TwiceLab.run(lab, true);
            case "kill" -> KillLab.run(lab);
            case "shutdown" -> ShutdownLab.run(lab);
            default -> throw new IllegalArgumentException("모르는 시나리오: " + scenario);
        }
    }
}
