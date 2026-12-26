package com.example.demo.notes.kafka.app;

import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;

/**
 * 실험 대상 앱. 웹 서버 없는 Spring Boot 앱이고, Kafka 설정은 Boot 자동 설정 그대로에
 * 지휘자가 시나리오마다 --spring.kafka.* 몇 개만 얹는다.
 *
 * - lab.role=consume(기본): @KafkaListener 하나(Work 또는 AckFirstWork)가 lab.topic 을 lab.group 으로 읽는다.
 * - lab.role=send: Sender 가 자동 설정된 KafkaTemplate 으로 보내고 끝난다.
 *
 * 사건마다 EV|에포크ms|스레드|무엇|파티션|오프셋|키|값|덧붙임 한 줄을 표준 출력에 찍는다.
 */
@SpringBootApplication
public class LabApp {

    public static void main(String[] args) {
        new SpringApplicationBuilder(LabApp.class)
                .web(WebApplicationType.NONE)
                .logStartupInfo(false)
                .run(args);
    }

    public static void ev(String kind, int partition, long offset, Object key, Object value, String extra) {
        System.out.println("EV|" + System.currentTimeMillis() + "|"
                + Thread.currentThread().getName() + "|" + kind + "|" + partition + "|" + offset + "|" + key + "|"
                + value + "|" + extra);
    }

    public static void info(String text) {
        ev("info", -1, -1, null, null, text);
    }

    static void sleep(long ms) {
        if (ms <= 0) {
            return;
        }
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
