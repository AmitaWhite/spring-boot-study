package com.example.demo.notes.page;

import com.example.demo.notes.page.common.Box;
import com.example.demo.notes.page.sc.CountLab;
import com.example.demo.notes.page.sc.DataLab;
import com.example.demo.notes.page.sc.DeferredLab;
import com.example.demo.notes.page.sc.KeysetLab;
import com.example.demo.notes.page.sc.OffsetLab;
import com.example.demo.notes.page.sc.ShiftLab;
import com.example.demo.notes.page.sc.SpringLab;
import com.example.demo.notes.page.sc.TieLab;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;

/**
 * docs/notes/paging 의 실험 지휘자.
 *
 *   ./gradlew -q pageLab -Pscenario=offset
 *   ./gradlew -q pageLab -Pscenario=ties -Pargs='--page.reps=1'
 *
 * 시나리오: data · offset · deferred · keyset · ties · shift · count · spring · down(컨테이너 지우기)
 */
public final class PageLab {

    private PageLab() {}

    public static void main(String[] args) {
        Map<String, String> opt = new HashMap<>();
        for (String a : args) {
            if (a.startsWith("--page.") && a.contains("=")) {
                opt.put(a.substring(7, a.indexOf('=')), a.substring(a.indexOf('=') + 1));
            }
        }
        String scenario = opt.getOrDefault("scenario", "offset");
        int reps = Integer.parseInt(opt.getOrDefault("reps", "3"));
        if (scenario.equals("down")) {
            Box.down();
            return;
        }
        Box.up();
        System.out.println("# pageLab " + scenario + " · "
                + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));
        System.out.println("# MySQL " + Box.version() + " · Connector/J " + Box.driverVersion() + " · JDK "
                + Runtime.version().feature() + " · 반복 " + reps + "회(예열 1회 뒤)");
        if (scenario.equals("data")) {
            DataLab.run();
            return;
        }
        DataLab.ensure();
        switch (scenario) {
            case "offset" -> OffsetLab.run(reps);
            case "deferred" -> DeferredLab.run(reps);
            case "keyset" -> KeysetLab.run(reps);
            case "ties" -> TieLab.run();
            case "shift" -> ShiftLab.run();
            case "count" -> CountLab.run(reps);
            case "spring" -> SpringLab.run(reps);
            default ->
                System.out.println("모르는 시나리오: " + scenario
                        + " (data · offset · deferred · keyset · ties · shift · count · spring · down)");
        }
    }
}
