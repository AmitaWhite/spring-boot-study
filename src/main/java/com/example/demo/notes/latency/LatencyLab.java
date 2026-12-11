package com.example.demo.notes.latency;

import com.example.demo.notes.latency.lab.HedgeLab;
import com.example.demo.notes.latency.lab.MetricsLab;
import com.example.demo.notes.latency.lab.OmissionLab;
import com.example.demo.notes.latency.lab.PercentileLab;
import com.example.demo.notes.latency.lab.QueueLab;

import java.util.Arrays;
import java.util.List;

/**
 * docs/notes/latency 실습 진입점 — 측정을 믿을 수 있나.
 *
 * 전부 이 JVM 안에서 끝난다. 가짜 서버는 127.0.0.1 의 빈 포트에 뜨고, 외부로는 아무것도 안 나간다.
 *
 *   ./gradlew -q latencyLab -Pscenario=percentile
 *   ./gradlew -q latencyLab -Pscenario=omission
 *   ./gradlew -q latencyLab -Pscenario=queue,hedge,metrics
 *
 * 시나리오: percentile · omission · queue · hedge · metrics (all = 전부)
 */
public final class LatencyLab {

    private LatencyLab() {
    }

    public static void main(String[] args) throws Exception {
        String scenario = "percentile";
        for (String a : args) {
            if (a.startsWith("--scenario=")) {
                scenario = a.substring("--scenario=".length());
            }
        }
        List<String> list = scenario.equals("all")
                ? List.of("percentile", "omission", "queue", "hedge", "metrics")
                : Arrays.asList(scenario.split(","));
        System.out.println("java " + System.getProperty("java.version") + " · "
                + System.getProperty("os.name") + " " + System.getProperty("os.arch")
                + " · 코어 " + Runtime.getRuntime().availableProcessors());
        for (String s : list) {
            System.out.println();
            System.out.println("==== " + s.trim() + " ====");
            long t0 = System.nanoTime();
            switch (s.trim()) {
                case "percentile" -> PercentileLab.run();
                case "omission" -> OmissionLab.run();
                case "queue" -> QueueLab.run();
                case "hedge" -> HedgeLab.run();
                case "metrics" -> MetricsLab.run();
                default -> System.out.println("모르는 시나리오: " + s);
            }
            System.out.printf("(%.1f초)%n", (System.nanoTime() - t0) / 1e9);
        }
    }
}
