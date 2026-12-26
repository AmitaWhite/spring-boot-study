package com.example.demo.notes.kafka;

import com.example.demo.notes.kafka.common.Box;
import com.example.demo.notes.kafka.common.Kit;
import com.example.demo.notes.kafka.common.Wrap;
import com.example.demo.notes.kafka.sc.AcksLab;
import com.example.demo.notes.kafka.sc.CommitLab;
import com.example.demo.notes.kafka.sc.ErrorLab;
import com.example.demo.notes.kafka.sc.GroupLab;
import com.example.demo.notes.kafka.sc.Lab;
import com.example.demo.notes.kafka.sc.LogLab;
import com.example.demo.notes.kafka.sc.OrderLab;
import com.example.demo.notes.kafka.sc.RetryLab;
import com.example.demo.notes.kafka.sc.SendLab;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;

/**
 * docs/notes/kafka 의 실험 지휘자. 브로커 셋(docker compose, kafka-lab-*)을 띄우고,
 * 실험 대상 앱(app/LabApp)을 java 자식 프로세스로 띄워 죽이고 · 다시 띄우며 사건 줄(EV|...)을 센다.
 *
 *   ./gradlew -q kafkaLab -Pscenario=first
 *   ./gradlew -q kafkaLab -Pscenario=commit -Pargs='--kafka.reps=1 --kafka.only=3'
 */
public final class KafkaLab {

    private KafkaLab() {}

    public static void main(String[] args) throws Exception {
        Wrap.install(); // 80칸에 맞춰 접기
        System.setProperty("lab.kafkaLevel", "OFF");
        System.setProperty("lab.springKafkaLevel", "OFF"); // 지휘자 쪽 프로듀서의 실패는 콜백으로 센다
        Map<String, String> opt = new HashMap<>();
        for (String a : args) {
            if (a.startsWith("--kafka.") && a.contains("=")) {
                opt.put(a.substring(8, a.indexOf('=')), a.substring(a.indexOf('=') + 1));
            }
        }
        String scenario = opt.getOrDefault("scenario", "first");
        if (scenario.equals("down")) {
            Box.down();
            return;
        }
        Box.up();
        Lab lab = new Lab(scenario, Integer.parseInt(opt.getOrDefault("reps", "3")), opt.get("only"), opt);
        System.out.println("# kafkaLab " + scenario + " · "
                + ZonedDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss xxx")));
        System.out.println("# JDK " + Runtime.version() + " · Spring Boot "
                + org.springframework.boot.SpringBootVersion.getVersion() + " · spring-kafka "
                + org.springframework.kafka.core.KafkaTemplate.class
                        .getPackage()
                        .getImplementationVersion()
                + " · kafka-clients " + org.apache.kafka.common.utils.AppInfoParser.getVersion());
        System.out.println("# 브로커 cp-kafka:7.4.0 (" + Kit.version().split(" ")[0] + ") × 3 · KRaft · "
                + (scenario.equals("log") ? "반복 없음" : "반복 " + lab.reps + "회"));
        System.out.println();
        try {
            switch (scenario) {
                case "first", "commit", "dedup" -> CommitLab.run(lab);
                case "log" -> LogLab.run(lab);
                case "acks" -> AcksLab.run(lab);
                case "send" -> SendLab.run(lab);
                case "retry" -> RetryLab.run(lab);
                case "error" -> ErrorLab.error(lab);
                case "poison" -> ErrorLab.poison(lab);
                case "order" -> OrderLab.run(lab);
                case "rebalance" -> GroupLab.rebalance(lab);
                case "slow" -> GroupLab.slow(lab);
                case "lag" -> GroupLab.lag(lab);
                default -> throw new IllegalArgumentException("모르는 시나리오: " + scenario);
            }
        } finally {
            lab.cleanup();
        }
    }
}
