package com.example.demo.notes.kafka.sc;

import com.example.demo.notes.kafka.common.Box;
import com.example.demo.notes.kafka.common.Kit;
import java.util.HashMap;
import java.util.Map;
import org.apache.kafka.clients.producer.ProducerConfig;

/**
 * retry: 응답이 늦어 프로듀서가 다시 보낼 때 생기는 중복.
 * 보내는 도중 리더를 6초 멈춘다(docker pause). 요청 시간 초과(request.timeout.ms)를 2초로 줄여 두어,
 * 멈춘 사이에 프로듀서가 "응답이 없다"며 다시 보내게 한다. 리더는 풀리고 나서 쌓여 있던 요청을 처리한다.
 *
 * [1] enable.idempotence=false · acks=all
 * [2] 기본값(멱등 프로듀서 켜짐) · acks=all
 * [3] 멱등 프로듀서로 100개 보내고 닫은 뒤, 새 프로듀서로 같은 100개를 또 보내기(앱이 다시 보냄)
 */
public final class RetryLab {

    private RetryLab() {}

    public static void run(Lab lab) {
        System.out.println("파티션 1 · 복제 3. 0.5ms 에 하나씩 4,000개(약 2초). 1,000번째 직전에 리더를 6초 멈춘다.");
        System.out.println("request.timeout.ms=2000 (기본 30000) · delivery.timeout.ms=60000 (기본 120000)");
        System.out.println();
        for (int v = 1; v <= 2; v++) {
            if (!lab.want(v)) {
                continue;
            }
            lab.title(v, v == 1 ? "enable.idempotence=false · acks=all" : "기본값 (enable.idempotence=true · acks=all)");
            for (int r = 1; r <= lab.reps; r++) {
                once(v == 1, r);
            }
            System.out.println();
        }
        if (lab.want(3)) {
            lab.title(3, "멱등 프로듀서 A 가 100개 → 닫음 → 새 프로듀서 B 가 같은 100개");
            for (int r = 1; r <= lab.reps; r++) {
                resend(r);
            }
            System.out.println();
        }
    }

    static void once(boolean noIdem, int rep) {
        String topic = Kit.fresh("retry");
        Kit.topic(topic, 1, 3, Map.of());
        int leader = Kit.partition(topic, 0).leader().id();
        Map<String, Object> p = new HashMap<>(Map.of(
                ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, 2000, ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, 60_000));
        if (noIdem) {
            p.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, false);
            p.put(ProducerConfig.ACKS_CONFIG, "all");
        }
        Send s = new Send(p);
        s.warm(topic);
        Thread unpauser = new Thread(() -> {
            Box.sleep(6000);
            Box.unpause(leader);
        });
        s.run(topic, 4_000, 500, i -> {
            if (i == 1_000) {
                Box.pause(leader);
                unpauser.start();
            }
        });
        try {
            unpauser.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        s.await(120_000);
        s.close();
        var all = Kit.readAll(topic);
        java.util.Set<String> present = new java.util.HashSet<>();
        long back = 0;
        long prev = -1;
        for (var r : all) {
            long v = Long.parseLong(r.value());
            if (present.add(r.value())) {
                if (v < prev) {
                    back++; // 처음 나온 값이 앞 값보다 작다 = 순서가 뒤바뀐 곳
                }
                prev = Math.max(prev, v);
            }
        }
        long dup = all.size() - present.size();
        long lost = s.ok.stream().filter(v -> !present.contains(v)).count();
        System.out.printf(
                "  %d회: 성공 콜백 %s · 실패 콜백 %s%s · 성공인데 없음 %s%n" + "       토픽 %s줄 · 서로 다른 값 %s · 중복 %s · 순서가 뒤바뀐 곳 %s%n",
                rep,
                Lab.n(s.ok.size()),
                Lab.n(s.fail.size()),
                s.fail.isEmpty() ? "" : " " + s.failKinds(),
                Lab.n(lost),
                Lab.n(all.size()),
                Lab.n(present.size()),
                Lab.n(dup),
                Lab.n(back));
    }

    static void resend(int rep) {
        String topic = Kit.fresh("resend");
        Kit.topic(topic, 1, 3, Map.of());
        for (int k = 0; k < 2; k++) {
            Send s = new Send(Map.of());
            s.run(topic, 100, 0, i -> {});
            s.await(30_000);
            s.close();
        }
        int[] dup = {0};
        var present = AcksLab.present(topic, dup);
        System.out.printf(
                "  %d회: 토픽 %s줄 · 서로 다른 값 %s · 중복 %s%n",
                rep, Lab.n(present.size() + dup[0]), Lab.n(present.size()), Lab.n(dup[0]));
    }
}
