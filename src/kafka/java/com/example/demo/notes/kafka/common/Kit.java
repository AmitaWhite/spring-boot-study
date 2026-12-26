package com.example.demo.notes.kafka.common;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.admin.TopicDescription;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.Node;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.TopicPartitionInfo;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;

/** 토픽 만들기 · 보내기 · 처음부터 다 읽기 · 커밋 위치 · 리더 찾기. 지휘자가 쓴다. */
public final class Kit {

    private Kit() {}

    /** 실행마다 새 이름(앞 실행의 찌꺼기와 섞이지 않게). */
    public static String fresh(String base) {
        return base + "-" + UUID.randomUUID().toString().substring(0, 6);
    }

    public static void topic(String name, int partitions, int rf, Map<String, String> configs) {
        try (Admin a = Box.admin()) {
            for (int i = 0; ; i++) {
                try {
                    a.createTopics(List.of(new NewTopic(name, partitions, (short) rf).configs(configs)))
                            .all()
                            .get();
                    break;
                } catch (ExecutionException e) {
                    if (e.getCause() instanceof org.apache.kafka.common.errors.TopicExistsException) {
                        break;
                    }
                    if (i >= 20) {
                        throw e;
                    }
                    Box.sleep(1000); // 막 다시 띄운 브로커가 아직 따라오는 중일 수 있다
                }
            }
            // 모든 파티션에 리더가 설 때까지
            for (int i = 0; i < 150; i++) {
                try {
                    TopicDescription d = a.describeTopics(List.of(name))
                            .allTopicNames()
                            .get()
                            .get(name);
                    if (d.partitions().stream()
                            .allMatch(p -> p.leader() != null && p.isr().size() == rf)) {
                        Box.sleep(500); // 브로커 셋의 메타데이터가 다 따라오게
                        return;
                    }
                } catch (ExecutionException e) {
                    // 막 만든 토픽은 잠깐 "모르는 토픽"일 수 있다
                }
                Box.sleep(200);
            }
        } catch (InterruptedException | ExecutionException e) {
            throw new IllegalStateException(e);
        }
    }

    public static TopicPartitionInfo partition(String topic, int p) {
        try (Admin a = Box.admin()) {
            return a.describeTopics(List.of(topic))
                    .allTopicNames()
                    .get()
                    .get(topic)
                    .partitions()
                    .get(p);
        } catch (InterruptedException | ExecutionException e) {
            throw new IllegalStateException(e);
        }
    }

    /** "리더 2 · ISR [2, 3, 1]" */
    public static String describe(String topic, int p) {
        TopicPartitionInfo i = partition(topic, p);
        return "리더 "
                + (i.leader() == null || i.leader().isEmpty()
                        ? "없음"
                        : i.leader().id()) + " · ISR "
                + i.isr().stream().map(Node::id).toList();
    }

    public static KafkaTemplate<String, String> template(Map<String, Object> extra) {
        Map<String, Object> p = new HashMap<>();
        p.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, Box.BOOTSTRAP);
        p.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        p.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        p.putAll(extra);
        return new KafkaTemplate<>(new DefaultKafkaProducerFactory<>(p));
    }

    /** 다 보내고 다 기다린다. 실패하면 예외. */
    public static void sendAll(String topic, List<String> keys, List<String> values) {
        KafkaTemplate<String, String> t = template(Map.of());
        try {
            List<java.util.concurrent.CompletableFuture<?>> fs = new ArrayList<>();
            for (int i = 0; i < values.size(); i++) {
                fs.add(t.send(topic, keys == null ? null : keys.get(i), values.get(i)));
            }
            for (var f : fs) {
                f.get();
            }
        } catch (InterruptedException | ExecutionException e) {
            throw new IllegalStateException(e);
        } finally {
            t.destroy();
        }
    }

    /** 토픽을 처음부터 끝(지금의 끝 오프셋)까지 읽는다. 값은 UTF-8 문자열로. */
    public static List<ConsumerRecord<String, String>> readAll(String topic) {
        Properties p = new Properties();
        p.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, Box.BOOTSTRAP);
        p.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, ByteArrayDeserializer.class);
        p.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, ByteArrayDeserializer.class);
        p.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
        List<ConsumerRecord<String, String>> out = new ArrayList<>();
        try (KafkaConsumer<byte[], byte[]> c = new KafkaConsumer<>(p)) {
            List<TopicPartition> tps = c.partitionsFor(topic, Duration.ofSeconds(30)).stream()
                    .map(i -> new TopicPartition(topic, i.partition()))
                    .toList();
            c.assign(tps);
            c.seekToBeginning(tps);
            Map<TopicPartition, Long> end = c.endOffsets(tps, Duration.ofSeconds(30));
            long until = System.currentTimeMillis() + 60_000;
            while (tps.stream().anyMatch(tp -> c.position(tp) < end.get(tp))) {
                for (var r : c.poll(Duration.ofMillis(500))) {
                    out.add(new ConsumerRecord<>(
                            r.topic(),
                            r.partition(),
                            r.offset(),
                            r.key() == null ? null : new String(r.key()),
                            r.value() == null ? null : new String(r.value())));
                }
                if (System.currentTimeMillis() > until) {
                    throw new IllegalStateException("60초 안에 끝까지 못 읽었다: " + topic);
                }
            }
        }
        return out;
    }

    /** 파티션별 끝 오프셋의 합(= 지금까지 쌓인 메시지 수, 지운 게 없을 때). */
    public static long endSum(String topic) {
        try (Admin a = Box.admin()) {
            var d = a.describeTopics(List.of(topic)).allTopicNames().get().get(topic);
            Map<TopicPartition, OffsetSpec> q = new HashMap<>();
            d.partitions().forEach(i -> q.put(new TopicPartition(topic, i.partition()), OffsetSpec.latest()));
            return a.listOffsets(q).all().get().values().stream()
                    .mapToLong(v -> v.offset())
                    .sum();
        } catch (InterruptedException | ExecutionException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 그룹이 커밋한 위치의 합. 커밋이 없는 파티션은 0. */
    public static long committedSum(String group) {
        return committed(group).values().stream().mapToLong(Long::longValue).sum();
    }

    public static Map<Integer, Long> committed(String group) {
        try (Admin a = Box.admin()) {
            Map<TopicPartition, OffsetAndMetadata> m = a.listConsumerGroupOffsets(group)
                    .partitionsToOffsetAndMetadata()
                    .get();
            Map<Integer, Long> out = new java.util.TreeMap<>();
            m.forEach((tp, o) -> out.put(
                    tp.partition(),
                    Optional.ofNullable(o).map(OffsetAndMetadata::offset).orElse(0L)));
            return out;
        } catch (InterruptedException | ExecutionException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String version() {
        String v = Box.cli("kafka-topics", "--version").trim();
        return v.isEmpty() ? "?" : v.lines().reduce((a, b) -> b).orElse(v);
    }
}
