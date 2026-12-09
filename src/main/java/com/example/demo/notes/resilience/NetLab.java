package com.example.demo.notes.resilience;

import com.example.demo.notes.resilience.cascade.CascadeLab;
import com.example.demo.notes.resilience.lab.BreakerLab;
import com.example.demo.notes.resilience.lab.DefaultsLab;
import com.example.demo.notes.resilience.lab.KeepAliveLab;
import com.example.demo.notes.resilience.lab.PoolLab;
import com.example.demo.notes.resilience.lab.RetryLab;
import com.example.demo.notes.resilience.lab.TimeoutLab;

import java.util.Arrays;
import java.util.List;

/**
 * docs/notes/resilience 실습 진입점 — 외부 호출과 장애 전파.
 *
 * 전부 이 JVM 안에서 끝난다: 가짜 외부 서버를 127.0.0.1 의 빈 포트에 띄우고,
 * 거기에 요청을 보내 시간 · 연결 수 · 성공률을 잰다. 외부 네트워크로는 아무것도 안 나간다.
 *
 *   ./gradlew -q netLab -Pscenario=defaults
 *   ./gradlew -q netLab -Pscenario=timeout,keepalive
 *   ./gradlew -q netLab -Pscenario=cascade -Pargs=--virtual
 *
 * 시나리오: defaults · timeout · keepalive · pool · retry · breaker · cascade
 */
public final class NetLab {

    private NetLab() {
    }

    public static void main(String[] args) throws Exception {
        String scenario = "defaults";
        int wait = 10;
        boolean virtual = false;
        for (String a : args) {
            if (a.startsWith("--scenario=")) {
                scenario = a.substring("--scenario=".length());
            } else if (a.startsWith("--wait=")) {
                wait = Integer.parseInt(a.substring("--wait=".length()));
            } else if (a.equals("--virtual")) {
                virtual = true;
            }
        }
        List<String> list = scenario.equals("all")
                ? List.of("defaults", "timeout", "keepalive", "pool", "retry", "breaker", "cascade")
                : Arrays.asList(scenario.split(","));
        // reactor-netty 가 타임아웃마다 남기는 WARN 스택 트레이스를 끈다 (실험 출력만 보이게)
        ((ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger("reactor.netty"))
                .setLevel(ch.qos.logback.classic.Level.ERROR);
        System.out.println("java " + System.getProperty("java.version") + " · "
                + System.getProperty("os.name") + " " + System.getProperty("os.arch")
                + " · 코어 " + Runtime.getRuntime().availableProcessors());
        for (String s : list) {
            System.out.println();
            System.out.println("==== " + s + " ====");
            switch (s.trim()) {
                case "defaults" -> DefaultsLab.run(wait);
                case "timeout" -> TimeoutLab.run();
                case "keepalive" -> KeepAliveLab.run();
                case "pool" -> PoolLab.run();
                case "retry" -> RetryLab.run();
                case "breaker" -> BreakerLab.run();
                case "cascade" -> CascadeLab.run(virtual);
                default -> System.out.println("모르는 시나리오: " + s);
            }
        }
        // 일부러 "끝나지 않는 호출"을 남겨 두는 실험이 있어서 직접 끝낸다
        System.exit(0);
    }
}
