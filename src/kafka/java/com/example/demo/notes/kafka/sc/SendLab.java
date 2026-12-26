package com.example.demo.notes.kafka.sc;

import com.example.demo.notes.kafka.common.Kit;
import com.example.demo.notes.kafka.common.Proc;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * send: Spring Boot 가 만든 KafkaTemplate · 리스너 컨테이너의 기본값을 앱 로그(ProducerConfig · ConsumerConfig)로 확인하고,
 * send() 의 반환값을 버리는 흔한 코드가 무엇을 모르고 지나가나 본다.
 *
 * [1] 기본값 — 앱 하나가 보내기 하나 · 받기 하나를 띄워 설정 로그에서 줄을 뽑는다
 * [2] 2MB 짜리 하나 섞어 보내기(반환값 버림)
 * [3] 받을 수 없는 토픽(min.insync.replicas=4, 복제 3)에 보내기(반환값 버림)
 * [4] 100,000 번 send() 하고 곧바로 Runtime.halt(0) (kill -9 와 같다)
 * [5] 100,000 번 send() 하고 정상 종료
 */
public final class SendLab {

    static final List<String> PRODUCER_KEYS = List.of(
            "acks",
            "enable.idempotence",
            "retries",
            "max.in.flight.requests.per.connection",
            "linger.ms",
            "batch.size",
            "request.timeout.ms",
            "delivery.timeout.ms",
            "max.block.ms",
            "max.request.size",
            "partitioner.class");
    static final List<String> CONSUMER_KEYS = List.of(
            "enable.auto.commit",
            "auto.commit.interval.ms",
            "auto.offset.reset",
            "max.poll.records",
            "max.poll.interval.ms",
            "session.timeout.ms",
            "heartbeat.interval.ms",
            "partition.assignment.strategy",
            "isolation.level");

    static final int MANY = 100_000;

    private SendLab() {}

    public static void run(Lab lab) {
        if (lab.want(1)) {
            lab.title(1, "Boot 가 만든 프로듀서 · 컨슈머의 실제 설정 (앱 로그에서)");
            defaults(lab);
            System.out.println();
        }
        if (lab.want(2)) {
            lab.title(2, "값 0 ~ 4 를 보내는데 2 만 2MB (max.request.size 1MB 넘음) · 반환값을 버림");
            for (int r = 1; r <= lab.reps; r++) {
                five(lab, r, 2, Map.of(), List.of());
            }
            System.out.println();
        }
        if (lab.want(3)) {
            lab.title(3, "min.insync.replicas=4 인 토픽(복제 3)에 값 0 ~ 4 · 반환값을 버림");
            System.out.println("  (delivery.timeout.ms=15000 으로 줄였다. 기본 120000 이면 2분 뒤에 같은 일이 난다)");
            for (int r = 1; r <= lab.reps; r++) {
                five(
                        lab,
                        r,
                        -1,
                        Map.of("min.insync.replicas", "4"),
                        List.of(
                                "--spring.kafka.producer.properties.delivery.timeout.ms=15000",
                                "--spring.kafka.producer.properties.request.timeout.ms=5000",
                                "--lab.waitMs=20000"));
            }
            System.out.println();
        }
        if (lab.want(4)) {
            lab.title(4, "send() " + Lab.n(MANY) + "번(값 100바이트) → 곧바로 Runtime.halt(0) (종료 훅 없음 = kill -9)");
            for (int r = 1; r <= lab.reps; r++) {
                many(lab, r, "halt");
            }
            System.out.println();
        }
        if (lab.want(5)) {
            lab.title(5, "send() " + Lab.n(MANY) + "번(값 100바이트) → 정상 종료 (컨텍스트가 닫히며 프로듀서를 닫는다)");
            for (int r = 1; r <= lab.reps; r++) {
                many(lab, r, "close");
            }
            System.out.println();
        }
    }

    static void defaults(Lab lab) {
        String topic = Kit.fresh("defaults");
        Kit.topic(topic, 1, 3, Map.of());
        Proc s = lab.app(
                "defaults-send",
                Lab.args(
                        "--lab.role=send",
                        "--lab.send=close",
                        "--lab.count=1",
                        "--lab.topic=" + topic,
                        "--logging.level.org.apache.kafka.clients.producer.ProducerConfig=INFO"));
        s.waitExit(60_000);
        Proc c = lab.app(
                "defaults-consume",
                Lab.args(
                        "--lab.topic=" + topic,
                        "--lab.group=" + Kit.fresh("g"),
                        "--logging.level.org.apache.kafka.clients.consumer.ConsumerConfig=INFO"));
        c.awaitCount("assign", 1, 60_000);
        c.stop();
        System.out.println("  프로듀서 (ProducerConfig values):");
        pick(s, PRODUCER_KEYS);
        System.out.println("  컨슈머 (ConsumerConfig values):");
        pick(c, CONSUMER_KEYS);
        System.out.println("  리스너 컨테이너:");
        c.events().stream().filter(e -> e.kind().equals("info")).forEach(e -> System.out.println("    " + e.extra()));
    }

    static void pick(Proc p, List<String> keys) {
        List<String> ls = p.lines();
        for (String k : keys) {
            ls.stream()
                    .filter(l -> l.trim().startsWith(k + " = "))
                    .findFirst()
                    .ifPresent(l -> System.out.println(
                            "    " + l.trim().replace("class org.apache.kafka.clients.consumer.", "")));
        }
    }

    static void five(Lab lab, int rep, int bigIndex, Map<String, String> topicConf, List<String> extra) {
        String topic = Kit.fresh("five");
        Kit.topic(topic, 1, 3, topicConf);
        List<String> args =
                Lab.args("--lab.role=send", "--lab.send=five", "--lab.bigIndex=" + bigIndex, "--lab.topic=" + topic);
        args.addAll(extra);
        long t0 = System.currentTimeMillis();
        Proc s = lab.app("five-" + (bigIndex >= 0 ? "big" : "isr") + "-" + rep, args);
        int code = s.waitExit(90_000);
        Set<String> there = new java.util.TreeSet<>();
        Kit.readAll(topic)
                .forEach(r -> there.add(r.value().length() > 10 ? r.value().charAt(0) + "…(2MB)" : r.value()));
        long errors = s.countLines(l -> l.contains(" ERROR "));
        if (rep == 1) {
            int shown = 0; // ERROR 는 첫 줄과 그 바로 밑의 예외 한 줄만
            for (String l : s.lines()) {
                if (l.startsWith("EV|") && l.contains("|info|")) {
                    System.out.println("    " + l.substring(l.lastIndexOf('|') + 1));
                } else if (l.contains(" ERROR ") && shown == 0) {
                    System.out.println("    " + cut(l));
                    shown = 1;
                } else if (shown == 1 && !l.startsWith("\tat ")) {
                    System.out.println("      " + cut(l));
                    shown = 2;
                }
            }
        }
        // "보냄 5건" 을 찍은 때부터 첫 ERROR 줄까지
        long sentAt = s.events().stream()
                .filter(e -> e.kind().equals("info") && e.extra().startsWith("보냄"))
                .findFirst()
                .map(Proc.Ev::epoch)
                .orElse(-1L);
        String after = s.firstLines(l -> l.contains(" ERROR "), 1).stream()
                .findFirst()
                .filter(l -> sentAt > 0)
                .map(l -> {
                    long at = java.time.LocalTime.parse(l.substring(0, 12))
                            .atDate(java.time.LocalDate.now())
                            .atZone(java.time.ZoneId.systemDefault())
                            .toInstant()
                            .toEpochMilli();
                    return String.format(" · \"보냄\" 뒤 첫 ERROR 까지 %.1f초", (at - sentAt) / 1000.0);
                })
                .orElse("");
        System.out.printf("  %d회: 종료 코드 %d · ERROR 로그 %d줄%s · 토픽에 남은 값 %s%n", rep, code, errors, after, there);
    }

    /**
     * 로그 한 줄을 화면 폭에 맞춘다. 클라이언트 이름표([Consumer clientId=…, groupId=…])는 빼고,
     * 66자씩 접어 넉 줄까지만 보인다(2MB 값이 그대로 찍히지 않게).
     */
    static String cut(String l) {
        String t = l.replaceAll("\\[(Consumer|Producer) clientId=[^\\]]*\\] ", "");
        int total = t.length();
        StringBuilder b = new StringBuilder();
        for (int i = 0, n = 0; i < t.length() && n < 4; i += 66, n++) {
            b.append(n == 0 ? "" : "\n           ").append(t, i, Math.min(t.length(), i + 66));
        }
        if (total > 66 * 4) {
            b.append("…(").append(Lab.n(total)).append("자)");
        }
        return b.toString();
    }

    static void many(Lab lab, int rep, String how) {
        String topic = Kit.fresh("many");
        Kit.topic(topic, 1, 3, Map.of());
        Proc s = lab.app(
                how + "-" + rep,
                Lab.args(
                        "--lab.role=send",
                        "--lab.send=" + how,
                        "--lab.count=" + MANY,
                        "--lab.pad=100",
                        "--lab.topic=" + topic));
        int code = s.waitExit(60_000);
        String info = s.events().stream()
                .filter(e -> e.kind().equals("info"))
                .map(Proc.Ev::extra)
                .reduce((a, b) -> b)
                .orElse("?");
        long n = Kit.readAll(topic).size();
        System.out.printf("  %d회: %s · 종료 코드 %d → 토픽에 남음 %s / %s%n", rep, info, code, Lab.n(n), Lab.n(MANY));
    }
}
