package com.example.demo.notes.kafka.app;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/**
 * lab.role=send. 자동 설정된 KafkaTemplate 으로 보낸다. 흔한 코드처럼 send() 의 반환값을 쓰지 않는다.
 *
 * lab.send
 * - five: 값 "0" ~ "4" 를 보낸다. lab.bigIndex 번째만 2MB 로 만들 수 있다(-1 이면 없음). 보낸 뒤 lab.waitMs 기다렸다가 정상 종료.
 * - halt: 값 "0" ~ (lab.count - 1) 을 보내고(값마다 lab.pad 바이트 덧붙임), 곧바로 Runtime.halt(0) — 종료 훅 없이 끝난다(kill -9 와 같다).
 * - close: halt 와 같이 보내고, 정상 종료한다(컨텍스트가 닫히며 프로듀서를 닫는다).
 */
@Component
@ConditionalOnProperty(name = "lab.role", havingValue = "send")
public class Sender implements CommandLineRunner {

    private final KafkaTemplate<Object, Object> template;
    private final String topic;
    private final String how;
    private final int count;
    private final int bigIndex;
    private final long waitMs;
    private final int pad;

    public Sender(
            KafkaTemplate<Object, Object> template,
            @Value("${lab.topic}") String topic,
            @Value("${lab.send:five}") String how,
            @Value("${lab.count:10000}") int count,
            @Value("${lab.bigIndex:-1}") int bigIndex,
            @Value("${lab.waitMs:3000}") long waitMs,
            @Value("${lab.pad:0}") int pad) {
        this.template = template;
        this.topic = topic;
        this.how = how;
        this.count = count;
        this.bigIndex = bigIndex;
        this.waitMs = waitMs;
        this.pad = pad;
    }

    @Override
    public void run(String... args) {
        if (how.equals("five")) {
            for (int i = 0; i < 5; i++) {
                String v = i == bigIndex ? i + "x".repeat(2 * 1024 * 1024) : String.valueOf(i);
                template.send(topic, v); // 반환값(CompletableFuture)을 버린다
                LabApp.info("send() 돌아옴: 값 " + i + (i == bigIndex ? " (2MB)" : ""));
            }
            LabApp.info("보냄 5건 — 예외 없음");
            LabApp.sleep(waitMs);
            LabApp.info("끝");
            return;
        }
        String tail = pad > 0 ? ":" + "x".repeat(pad) : "";
        long t0 = System.nanoTime();
        for (int i = 0; i < count; i++) {
            template.send(topic, i + tail); // 반환값을 버린다
        }
        LabApp.info("send() " + count + "번 돌아옴 · " + (System.nanoTime() - t0) / 1_000_000 + "ms");
        if (how.equals("halt")) {
            Runtime.getRuntime().halt(0);
        }
    }
}
