package com.example.demo.notes.dt;

import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;

import com.example.demo.notes.dt.common.Box;
import com.example.demo.notes.dt.sc.ChangeLab;
import com.example.demo.notes.dt.sc.ColumnLab;
import com.example.demo.notes.dt.sc.ComboLab;
import com.example.demo.notes.dt.sc.DriverLab;
import com.example.demo.notes.dt.sc.FracLab;
import com.example.demo.notes.dt.sc.JpaLab;
import com.example.demo.notes.dt.sc.JsonLab;
import com.example.demo.notes.dt.sc.NowLab;
import com.example.demo.notes.dt.sc.TodayLab;

/**
 * docs/notes/datetime 의 실험 지휘자.
 *
 *   ./gradlew -q dtLab -Pscenario=now
 *   ./gradlew -q dtLab -Pscenario=now -Ptz=UTC        (JVM 을 -Duser.timezone=UTC 로)
 *   ./gradlew -q dtLab -Pscenario=combo -Pargs='--dt.server=+09:00'   (서버 시간대를 바꿔서)
 *
 * 시나리오: now · column · driver · combo · jpa · change · today · frac · json · down(컨테이너 지우기)
 */
public final class DtLab {

    private static final Set<String> NEEDS_DB = Set.of("column", "driver", "combo", "jpa", "change", "today", "frac");

    private DtLab() {
    }

    public static void main(String[] args) {
        Map<String, String> opt = new HashMap<>();
        for (String a : args) {
            if (a.startsWith("--dt.") && a.contains("=")) {
                opt.put(a.substring(5, a.indexOf('=')), a.substring(a.indexOf('=') + 1));
            }
        }
        String scenario = opt.getOrDefault("scenario", "now");
        int reps = Integer.parseInt(opt.getOrDefault("reps", "3"));
        if (scenario.equals("down")) {
            Box.down();
            return;
        }
        // 시작할 때의 JVM 기본 시간대. 시나리오가 TimeZone.setDefault 로 바꾸기 전에 적어 둔다
        String startTz = TimeZone.getDefault().getID();
        if (NEEDS_DB.contains(scenario)) {
            Box.up();
        }
        System.out.println("# dtLab " + scenario + " · "
                + ZonedDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss xxx")));
        System.out.println("# JDK " + Runtime.version().feature() + " · JVM 기본 시간대 " + startTz
                + " (user.timezone=" + System.getProperty("user.timezone") + ") · 반복 " + reps + "회");
        if (NEEDS_DB.contains(scenario)) {
            System.out.println("# MySQL " + Box.version() + " · Connector/J " + Box.driverVersion());
        }
        switch (scenario) {
            case "now" -> NowLab.run(reps);
            case "column" -> ColumnLab.run(reps);
            case "driver" -> DriverLab.run(reps);
            case "combo" -> ComboLab.run(reps, opt.get("server"));
            case "jpa" -> JpaLab.run(reps);
            case "change" -> ChangeLab.run(reps);
            case "today" -> TodayLab.run(reps);
            case "frac" -> FracLab.run(reps);
            case "json" -> JsonLab.run(reps);
            default -> System.out.println(
                    "모르는 시나리오: " + scenario
                            + " (now · column · driver · combo · jpa · change · today · frac · json · down)");
        }
    }
}
