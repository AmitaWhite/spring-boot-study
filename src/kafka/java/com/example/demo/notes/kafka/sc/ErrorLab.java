package com.example.demo.notes.kafka.sc;

import com.example.demo.notes.kafka.common.Box;
import com.example.demo.notes.kafka.common.Kit;
import com.example.demo.notes.kafka.common.Proc;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;

/**
 * error: 리스너가 값 "4" 에서 매번 예외를 던진다. 기본 오류 처리기 · DLT.
 * poison: JSON 메시지 사이에 JSON 이 아닌 값 하나. 역직렬화 실패(독 메시지)를 어떻게 넘기나.
 */
public final class ErrorLab {

    static final int WATCH_S = 5;

    private ErrorLab() {}

    public static void error(Lab lab) {
        System.out.println("파티션 1 · 값 \"0\" ~ \"9\" · 한 건 처리 0ms · 값 \"4\" 는 매번 IllegalStateException");
        System.out.println();
        String[][] vs = {
            {"기본 (오류 처리기 빈 없음)", ""},
            {"DefaultErrorHandler(DeadLetterPublishingRecoverer, FixedBackOff(1000ms, 2))", "dlt"}
        };
        for (int v = 1; v <= 2; v++) {
            if (!lab.want(v)) {
                continue;
            }
            lab.title(v, vs[v - 1][0]);
            for (int r = 1; r <= lab.reps; r++) {
                String topic = Kit.fresh("err");
                String group = Kit.fresh("g");
                Kit.topic(topic, 1, 3, Map.of());
                List<String> args = Lab.args("--lab.topic=" + topic, "--lab.group=" + group, "--lab.failValue=4");
                if (!vs[v - 1][1].isEmpty()) {
                    args.add("--lab.errors=" + vs[v - 1][1]);
                }
                Proc a = lab.app("v" + v + "-" + r, args);
                a.awaitCount("assign", 1, 60_000);
                Kit.sendAll(
                        topic,
                        null,
                        java.util.stream.IntStream.range(0, 10)
                                .mapToObj(String::valueOf)
                                .toList());
                a.awaitCount("done", 9, 60_000);
                Box.sleep(3000);
                long committed = Kit.committedSum(group);
                a.stop();
                var fails =
                        a.events().stream().filter(e -> e.kind().equals("fail")).toList();
                StringBuilder gaps = new StringBuilder();
                for (int i = 1; i < fails.size(); i++) {
                    gaps.append(i == 1 ? "" : ", ")
                            .append(fails.get(i).epoch() - fails.get(i - 1).epoch());
                }
                long fiveAt = a.events().stream()
                        .filter(e -> e.kind().equals("done") && e.value().equals("5"))
                        .mapToLong(e -> e.epoch() - fails.get(0).epoch())
                        .findFirst()
                        .orElse(-1);
                System.out.printf(
                        "  %d회: \"4\" 시도 %d번 · 간격 ms [%s] · \"5\" 처리는 첫 실패 %sms 뒤%n"
                                + "       done %d (\"4\" 빼고 다) · 커밋 위치 %d%n",
                        r, fails.size(), gaps, fiveAt, a.count("done"), committed);
                if (r == 1) {
                    a.lines().stream()
                            .filter(l -> l.contains("ERROR") || l.contains(" WARN "))
                            .limit(3)
                            .forEach(l -> System.out.println("       " + SendLab.cut(l)));
                }
                if (vs[v - 1][1].equals("dlt")) {
                    dlt(topic + "-dlt", r == 1);
                }
            }
            System.out.println();
        }
    }

    /** DLT 를 읽어 값 · 머리글 몇 개를 찍는다. */
    static void dlt(String topic, boolean detail) {
        Properties p = new Properties();
        p.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, Box.BOOTSTRAP);
        p.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, ByteArrayDeserializer.class);
        p.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, ByteArrayDeserializer.class);
        try (KafkaConsumer<byte[], byte[]> c = new KafkaConsumer<>(p)) {
            var parts = c.partitionsFor(topic, Duration.ofSeconds(20));
            if (parts == null || parts.isEmpty()) {
                System.out.println("       " + topic + " 없음");
                return;
            }
            var tps = parts.stream()
                    .map(i -> new TopicPartition(topic, i.partition()))
                    .toList();
            c.assign(tps);
            c.seekToBeginning(tps);
            int n = 0;
            long until = System.currentTimeMillis() + 10_000;
            while (System.currentTimeMillis() < until && n == 0) {
                for (var r : c.poll(Duration.ofMillis(500))) {
                    n++;
                    System.out.println("       " + topic + " 에 1건: 값 " + new String(r.value(), StandardCharsets.UTF_8)
                            + " · 파티션 " + r.partition());
                    if (detail) {
                        for (var h : r.headers()) {
                            if (List.of(
                                            "kafka_dlt-exception-fqcn",
                                            "kafka_dlt-exception-message",
                                            "kafka_dlt-original-offset")
                                    .contains(h.key())) {
                                String hv = h.key().endsWith("offset")
                                        ? String.valueOf(java.nio.ByteBuffer.wrap(h.value())
                                                .getLong())
                                        : new String(h.value(), StandardCharsets.UTF_8);
                                System.out.println("         " + h.key() + " = " + SendLab.cut(hv));
                            }
                        }
                    }
                }
            }
            if (detail) {
                System.out.println("       " + topic + " 의 모양: "
                        + LogLab.compactDescribe(Box.cli(
                                        "kafka-topics",
                                        "--bootstrap-server",
                                        "kafka-lab-1:19092",
                                        "--describe",
                                        "--topic",
                                        topic))
                                .lines()
                                .findFirst()
                                .orElse("")
                                .replaceFirst("Topic: \\S+\\s+", ""));
            }
        }
    }

    public static void poison(Lab lab) {
        System.out.println("파티션 1 · JSON 값 {\"id\":N,\"type\":\"CREATED\"} 여섯 개 사이에 JSON 이 아닌 \"not-json\" 하나(세 번째 뒤)");
        System.out.println("리스너는 OrderEvent 로 받는다. 보낸 뒤 " + WATCH_S + "초 동안 본다.");
        System.out.println();
        String json = "--spring.kafka.consumer.properties.spring.json.value.default.type="
                + "com.example.demo.notes.kafka.app.OrderEvent";
        String[][] vs = {
            {
                "value-deserializer=JsonDeserializer (오류 처리 없음)",
                "--spring.kafka.consumer.value-deserializer=org.springframework.kafka.support.serializer.JsonDeserializer"
            },
            {
                "ErrorHandlingDeserializer 로 감싸기 (오류 처리기는 기본)",
                "--spring.kafka.consumer.value-deserializer=org.springframework.kafka.support.serializer.ErrorHandlingDeserializer"
            },
            {
                "ErrorHandlingDeserializer + DLT",
                "--spring.kafka.consumer.value-deserializer=org.springframework.kafka.support.serializer.ErrorHandlingDeserializer"
            }
        };
        for (int v = 1; v <= 3; v++) {
            if (!lab.want(v)) {
                continue;
            }
            lab.title(v, vs[v - 1][0]);
            for (int r = 1; r <= lab.reps; r++) {
                String topic = Kit.fresh("poison");
                String group = Kit.fresh("g");
                Kit.topic(topic, 1, 3, Map.of());
                List<String> args = Lab.args("--lab.topic=" + topic, "--lab.group=" + group, vs[v - 1][1], json);
                if (v >= 2) {
                    args.add("--spring.kafka.consumer.properties.spring.deserializer.value.delegate.class="
                            + "org.springframework.kafka.support.serializer.JsonDeserializer");
                }
                if (v == 3) {
                    args.add("--lab.errors=dlt");
                }
                Proc a = lab.app("v" + v + "-" + r, args);
                a.awaitCount("assign", 1, 60_000);
                List<String> values = new java.util.ArrayList<>();
                for (int i = 1; i <= 6; i++) {
                    values.add("{\"id\":" + i + ",\"type\":\"CREATED\"}");
                    if (i == 3) {
                        values.add("not-json");
                    }
                }
                long t0 = System.currentTimeMillis();
                Kit.sendAll(topic, null, values);
                Box.sleep(WATCH_S * 1000L);
                long committed = Kit.committedSum(group);
                a.stop();
                long errs = a.countLines(l -> l.contains(" ERROR "));
                long total = a.countLines(l -> true);
                long mb = a.log.toFile().length() / 1_000_000;
                System.out.printf(
                        "  %d회: %d초 동안 done %d · ERROR 줄 %s · 로그 %s줄(%sMB) · 커밋 위치 %d / 7%n",
                        r, WATCH_S, a.count("done"), Lab.n(errs), Lab.n(total), Lab.n(mb), committed);
                if (v == 1) {
                    // 오류 처리기(DefaultErrorHandler)가 남기는 처방 문구 — 오류 처리기까지 오기는 한다는 증거
                    long eh = a.countLines(l -> l.contains("cannot process 'SerializationException's directly"));
                    System.out.printf(
                            "       그중 \"cannot process 'SerializationException's directly\" 줄 %s%n", Lab.n(eh));
                }
                if (r == 1) {
                    a.firstLines(l -> l.contains(" ERROR ") || l.contains(" WARN "), 1)
                            .forEach(l -> System.out.println("       " + SendLab.cut(l)));
                    a.scan(st -> st.filter(l -> l.startsWith("Caused by:"))
                                    .distinct()
                                    .limit(3)
                                    .toList())
                            .forEach(l -> System.out.println("       " + SendLab.cut(l)));
                }
                if (mb > 50) {
                    a.log.toFile().delete(); // 디스크를 아끼려고 큰 로그는 센 뒤 지운다
                }
                if (v == 3) {
                    dlt(topic + "-dlt", r == 1);
                }
            }
            System.out.println();
        }
    }
}
