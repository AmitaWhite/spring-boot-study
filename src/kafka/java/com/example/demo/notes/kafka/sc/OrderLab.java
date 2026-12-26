package com.example.demo.notes.kafka.sc;

import com.example.demo.notes.kafka.common.Box;
import com.example.demo.notes.kafka.common.Kit;
import com.example.demo.notes.kafka.common.Proc;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * order: 주문 300개마다 CREATED → PAID → CANCELLED 세 사건. 모든 CREATED, 그다음 모든 PAID, 그다음 모든 CANCELLED 순서로 보낸다
 * (실제로는 사건 사이에 몇 초 ~ 몇 분이 있다는 것을 줄여 흉내 낸 것). 파티션 3, 리스너 스레드 3(concurrency=3), 한 건 2ms.
 * 다 보낸 뒤 컨슈머를 띄워(earliest) 처리한 순서가 주문마다 CREATED < PAID < CANCELLED 인지 본다.
 *
 * [1] 키 없이 · 값 약 1KB  [2] 키 = 주문 ID · 값 약 1KB  [3] 키 없이 · 값 10바이트 안팎
 */
public final class OrderLab {

    static final int ORDERS = 300;
    static final String[] TYPES = {"CREATED", "PAID", "CANCELLED"};

    private OrderLab() {}

    public static void run(Lab lab) {
        System.out.println("주문 " + ORDERS + "개 × 사건 3 · 파티션 3 · concurrency=3 · 한 건 2ms · auto-offset-reset=earliest");
        System.out.println();
        String[] titles = {
            "키 없이 send(topic, 값) · 값 약 1KB", "키 = 주문 ID  send(topic, 주문 ID, 값) · 값 약 1KB", "키 없이 · 값 10바이트 안팎(덧붙임 없음)"
        };
        for (int v = 1; v <= 3; v++) {
            if (!lab.want(v)) {
                continue;
            }
            lab.title(v, titles[v - 1]);
            for (int r = 1; r <= lab.reps; r++) {
                once(lab, v == 2, v != 3, v, r);
            }
            System.out.println();
        }
    }

    static void once(Lab lab, boolean keyed, boolean pad, int v, int rep) {
        String topic = Kit.fresh("order");
        Kit.topic(topic, 3, 3, Map.of());
        List<String> keys = new ArrayList<>();
        List<String> values = new ArrayList<>();
        // i 번째 차례에 주문 i 생성 · 주문 i-5 결제 · 주문 i-10 취소. 주문 하나의 사건 셋이 열댓 건 사이에 흩어진다
        for (int i = 1; i <= ORDERS + 10; i++) {
            int[] who = {i, i - 5, i - 10};
            for (int t = 0; t < 3; t++) {
                int o = who[t];
                if (o < 1 || o > ORDERS) {
                    continue;
                }
                keys.add(keyed ? "order-" + o : null);
                // 흔한 JSON 이벤트 크기(약 1KB)를 흉내 내는 덧붙임
                values.add(o + ":" + TYPES[t] + (pad ? ":" + "x".repeat(1000) : ""));
            }
        }
        Kit.sendAll(topic, keyed ? keys : null, values);
        // 주문마다 사건이 몇 개의 파티션에 흩어졌나
        Map<String, Set<Integer>> parts = new HashMap<>();
        int[] perPartition = new int[3];
        for (var r : Kit.readAll(topic)) {
            parts.computeIfAbsent(r.value().split(":")[0], k -> new HashSet<>()).add(r.partition());
            perPartition[r.partition()]++;
        }
        long spread = parts.values().stream().filter(s -> s.size() > 1).count();
        Proc a = lab.app(
                "v" + v + "-" + rep,
                Lab.args(
                        "--lab.topic=" + topic,
                        "--lab.group=" + Kit.fresh("g"),
                        "--lab.workMs=2",
                        "--spring.kafka.listener.concurrency=3",
                        "--spring.kafka.consumer.auto-offset-reset=earliest"));
        a.awaitCount("done", ORDERS * 3L, 120_000);
        Box.sleep(500);
        a.stop();
        Map<String, List<String>> seen = new HashMap<>();
        Set<String> threads = new HashSet<>();
        for (var e : a.events()) {
            if (e.kind().equals("done")) {
                String[] f = e.value().split(":");
                seen.computeIfAbsent(f[0], k -> new ArrayList<>()).add(f[1]);
                threads.add(e.thread());
            }
        }
        long wrong =
                seen.values().stream().filter(l -> !l.equals(List.of(TYPES))).count();
        long paidFirst = seen.values().stream()
                .filter(l -> l.indexOf("PAID") < l.indexOf("CREATED"))
                .count();
        System.out.printf(
                "  %d회: 파티션별 %d / %d / %d건 · 사건이 둘 이상 파티션에 흩어진 주문 %d%n"
                        + "       처리 순서가 CREATED→PAID→CANCELLED 가 아닌 주문 %d (그중 PAID 가 CREATED 보다 먼저 %d) · 리스너 스레드 %d%n",
                rep, perPartition[0], perPartition[1], perPartition[2], spread, wrong, paidFirst, threads.size());
    }
}
