package com.example.demo.notes.kafka.sc;

import com.example.demo.notes.kafka.common.Kit;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListSet;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.springframework.kafka.core.KafkaTemplate;

/**
 * 지휘자 쪽 프로듀서. 값 "0" ~ "n-1" 을 보내며 콜백으로 성공(ok) · 실패(fail)를 센다.
 * paceMicros 마다 하나씩 보낸다(0 이면 쉬지 않고). 보내는 도중에 일을 끼워 넣을 수 있다(at).
 */
public final class Send {

    public final Set<String> ok = new ConcurrentSkipListSet<>();
    public final Map<String, String> fail = new ConcurrentHashMap<>();
    public final AtomicLong sent = new AtomicLong();
    private final KafkaTemplate<String, String> t;
    public final boolean idempotent;

    public Send(Map<String, Object> extra) {
        this.t = Kit.template(extra);
        Map<String, Object> all = new java.util.HashMap<>(t.getProducerFactory().getConfigurationProperties());
        this.idempotent = new ProducerConfig(all).getBoolean(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG);
    }

    /** 메타데이터(리더가 누구인지)를 미리 받아 둔다. 브로커를 멈추기 전에 부른다. */
    public void warm(String topic) {
        t.partitionsFor(topic);
    }

    /** n 개를 보낸다. i 번째를 보내기 직전에 hook.accept(i). */
    public void run(String topic, int n, long paceMicros, java.util.function.IntConsumer hook) {
        long t0 = System.nanoTime();
        for (int i = 0; i < n; i++) {
            hook.accept(i);
            String v = String.valueOf(i);
            sent.incrementAndGet();
            t.send(topic, v).whenComplete((r, e) -> {
                if (e == null) {
                    ok.add(v);
                } else {
                    Throwable c = e.getCause() == null ? e : e.getCause();
                    fail.put(v, c.getClass().getSimpleName());
                }
            });
            if (paceMicros > 0) {
                long due = t0 + (i + 1) * paceMicros * 1000;
                while (System.nanoTime() < due) {
                    Thread.onSpinWait();
                }
            }
        }
    }

    /** 콜백이 다 올 때까지(최대 timeoutMs). */
    public boolean await(long timeoutMs) {
        long until = System.currentTimeMillis() + timeoutMs;
        while (ok.size() + fail.size() < sent.get()) {
            if (System.currentTimeMillis() > until) {
                return false;
            }
            sleep(100);
        }
        return true;
    }

    public void close() {
        t.getProducerFactory().reset();
    }

    public String failKinds() {
        Map<String, Long> m = new java.util.TreeMap<>();
        fail.values().forEach(k -> m.merge(k, 1L, Long::sum));
        return m.toString();
    }

    static void sleep(long ms) {
        try {
            TimeUnit.MILLISECONDS.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
