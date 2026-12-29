package com.example.demo.notes.kafka.sc;

import com.example.demo.notes.kafka.common.Box;
import com.example.demo.notes.kafka.common.Kit;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerConfig;

/**
 * acks: 파티션 하나 · 복제 3 토픽에 보내는 도중 리더 브로커를 죽인다(docker kill).
 * 콜백이 "성공"이라고 한 값 가운데 토픽에 남지 않은 것을 센다(= 보냈다고 믿었는데 잃은 것).
 *
 * [1] ~ [3] 리더만 죽이기 · acks=0 / 1 / all
 * [4] [5]   팔로워 둘을 멈춘(docker pause) 채 보내고 리더를 죽이기 · acks=1 / all
 * [6] ~ [8] 팔로워를 35초 멈춰 ISR 에서 빠진 뒤 보내고 리더를 죽이기
 *           · min.insync.replicas=1(기본) · unclean.leader.election.enable=true · min.insync.replicas=2
 */
public final class AcksLab {

    private AcksLab() {}

    public static void run(Lab lab) {
        System.out.println("토픽마다 파티션 1 · 복제 3. 값 \"0\" ~ 를 보내며 콜백으로 성공 · 실패를 센다.");
        System.out.println("다 끝나면 죽인 브로커를 다시 띄우고, 토픽을 처음부터 읽어 남은 값을 센다.");
        System.out.println();
        String[] acks = {"0", "1", "all"};
        for (int i = 0; i < 3; i++) {
            if (!lab.want(i + 1)) {
                continue;
            }
            lab.title(i + 1, "리더만 죽이기 · acks=" + acks[i] + " (그 밖은 기본값)");
            for (int r = 1; r <= lab.reps; r++) {
                killLeader(acks[i], r);
            }
            System.out.println();
        }
        String[] acks2 = {"1", "all"};
        for (int i = 0; i < 2; i++) {
            if (!lab.want(i + 4)) {
                continue;
            }
            lab.title(i + 4, "팔로워 둘을 멈추고 보낸 뒤 리더 죽이기 · acks=" + acks2[i]);
            for (int r = 1; r <= lab.reps; r++) {
                lagging(acks2[i], r);
            }
            System.out.println();
        }
        String[][] isr = {
            {"min.insync.replicas=1 (기본) · acks=all", "", ""},
            {"unclean.leader.election.enable=true · acks=all", "unclean.leader.election.enable", "true"},
            {"min.insync.replicas=2 · acks=all", "min.insync.replicas", "2"}
        };
        for (int i = 0; i < 3; i++) {
            if (!lab.want(i + 6)) {
                continue;
            }
            lab.title(i + 6, "팔로워가 ISR 에서 빠진 뒤 보내고 리더 죽이기 · " + isr[i][0]);
            for (int r = 1; r <= lab.reps; r++) {
                shrunk(isr[i][1], isr[i][2], r);
            }
            System.out.println();
        }
    }

    static int leader(String topic) {
        return Kit.partition(topic, 0).leader().id();
    }

    static List<Integer> followers(String topic, int leader) {
        return Kit.partition(topic, 0).replicas().stream()
                .map(n -> n.id())
                .filter(id -> id != leader)
                .toList();
    }

    /** 리더가 바뀔 때까지(또는 리더 없음이 될 때까지) 걸린 ms. */
    static long waitLeaderChange(String topic, int old, long timeoutMs) {
        long t0 = System.currentTimeMillis();
        while (System.currentTimeMillis() - t0 < timeoutMs) {
            try {
                var p = Kit.partition(topic, 0);
                if (p.leader() == null || p.leader().isEmpty() || p.leader().id() != old) {
                    return System.currentTimeMillis() - t0;
                }
            } catch (Exception e) {
                // 메타데이터를 잠깐 못 받을 수 있다
            }
            Box.sleep(100);
        }
        return -1;
    }

    static void restore(int broker) {
        Box.start(broker);
        Box.waitBrokers(3, 120_000);
    }

    /** 다시 띄운 브로커까지 ISR 에 다 들어올 때까지. */
    static void waitIsr(String topic, int n) {
        for (int i = 0; i < 300; i++) {
            try {
                if (Kit.partition(topic, 0).isr().size() >= n) {
                    return;
                }
            } catch (Exception e) {
                // 아직
            }
            Box.sleep(200);
        }
    }

    static Set<String> present(String topic, int[] dup) {
        List<ConsumerRecord<String, String>> all = Kit.readAll(topic);
        Set<String> s = new HashSet<>();
        for (var r : all) {
            s.add(r.value());
        }
        dup[0] = all.size() - s.size();
        return s;
    }

    static String report(int rep, Send s, Set<String> present, int dup) {
        long lost = s.ok.stream().filter(v -> !present.contains(v)).count();
        long failedButThere = s.fail.keySet().stream().filter(present::contains).count();
        return String.format(
                "  %d회: 보냄 %s · 성공 콜백 %s · 실패 콜백 %s%s%n       토픽에 남음 %s · 성공인데 없음 %s · 실패인데 있음 %s · 중복 %s",
                rep,
                Lab.n(s.sent.get()),
                Lab.n(s.ok.size()),
                Lab.n(s.fail.size()),
                s.fail.isEmpty() ? "" : " " + s.failKinds(),
                Lab.n(present.size()),
                Lab.n(lost),
                Lab.n(failedButThere),
                Lab.n(dup));
    }

    static void killLeader(String acks, int rep) {
        String topic = Kit.fresh("acks");
        Kit.topic(topic, 1, 3, Map.of());
        int leader = leader(topic);
        Send s = new Send(Map.of(ProducerConfig.ACKS_CONFIG, acks));
        long[] killedAt = {0};
        // 0.2ms 에 하나씩 20,000개(약 4초). 5,000번째를 보내기 직전에 리더를 죽인다.
        s.run(topic, 20_000, 200, i -> {
            if (i == 5_000) {
                Box.kill(leader);
                killedAt[0] = System.currentTimeMillis();
            }
        });
        // 기다리기는 보내기 반복(약 4초)이 끝난 뒤에 시작한다. 그래서 죽인 순간부터 잰 값과 반복이 끝난 뒤부터 잰 값을 둘 다 찍는다
        long afterLoop = waitLeaderChange(topic, leader, 60_000);
        long change = afterLoop < 0 ? -1 : System.currentTimeMillis() - killedAt[0];
        s.await(180_000);
        s.close();
        restore(leader);
        waitIsr(topic, 3);
        int[] dup = {0};
        Set<String> present = present(topic, dup);
        System.out.println(report(rep, s, present, dup[0])
                + String.format(
                        "%n       (멱등 프로듀서 %s · 죽인 리더 %d · 죽이고 새 리더가 보이기까지 %.1f초 · 보내기가 끝난 뒤로는 %.1f초)",
                        s.idempotent ? "켜짐" : "꺼짐", leader, change / 1000.0, afterLoop / 1000.0));
    }

    static void lagging(String acks, int rep) {
        String topic = Kit.fresh("lag");
        Kit.topic(topic, 1, 3, Map.of());
        int leader = leader(topic);
        List<Integer> fs = followers(topic, leader);
        Send s = new Send(Map.of(ProducerConfig.ACKS_CONFIG, acks));
        s.warm(topic);
        String isrBefore = Kit.describe(topic, 0);
        fs.forEach(Box::pause);
        s.run(topic, 1_000, 1000, i -> {});
        Box.sleep(1000);
        long okBefore = s.ok.size();
        Box.kill(leader);
        fs.forEach(Box::unpause);
        long change = waitLeaderChange(topic, leader, 60_000);
        s.await(180_000);
        s.close();
        restore(leader);
        waitIsr(topic, 3);
        int[] dup = {0};
        Set<String> present = present(topic, dup);
        System.out.println(report(rep, s, present, dup[0])
                + String.format(
                        "%n       (죽이기 직전 성공 콜백 %s · 그때 %s · 새 리더까지 %.1f초)",
                        Lab.n(okBefore), isrBefore, change / 1000.0));
    }

    static void shrunk(String key, String value, int rep) {
        String topic = Kit.fresh("isr");
        Kit.topic(topic, 1, 3, key.isEmpty() ? Map.of() : Map.of(key, value));
        int leader = leader(topic);
        List<Integer> fs = followers(topic, leader);
        Send s = new Send(Map.of(
                ProducerConfig.ACKS_CONFIG,
                "all",
                ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG,
                15_000,
                ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG,
                5_000));
        s.warm(topic);
        fs.forEach(Box::pause);
        // 멈춘 팔로워가 ISR 에서 빠질 때까지. 멈춘 브로커가 섞여 있으면 Admin 이 묻다가 멈추므로,
        // 리더의 로그에서 "Leader <토픽>-0 … ISR [리더]" 줄을 기다린다.
        long t0 = System.currentTimeMillis();
        String shrinkLine = "";
        while (System.currentTimeMillis() - t0 < 90_000) {
            shrinkLine = Box.sh(List.of("docker", "logs", Box.name(leader)), true)
                    .lines()
                    .filter(l -> l.contains("Leader " + topic + "-0 ") && l.contains("ISR [" + leader + "],"))
                    .findFirst()
                    .orElse("");
            if (!shrinkLine.isEmpty()) {
                break;
            }
            Box.sleep(500);
        }
        long shrinkMs = System.currentTimeMillis() - t0;
        String isrBefore = shrinkLine.isEmpty() ? "ISR 이 안 줄었다" : "ISR [" + leader + "]";
        s.run(topic, 100, 1000, i -> {});
        s.await(30_000);
        long okBefore = s.ok.size();
        Box.kill(leader);
        fs.forEach(Box::unpause);
        long change = waitLeaderChange(topic, leader, 30_000);
        Box.sleep(3000);
        String after = Kit.describe(topic, 0);
        s.close();
        String extra = "";
        if (key.equals("min.insync.replicas")) {
            List<String> nes = Box.sh(List.of("docker", "logs", Box.name(leader)), true)
                    .lines()
                    .filter(l -> l.contains(topic) || l.contains("NotEnoughReplicas"))
                    .filter(l -> l.contains("NotEnoughReplicasException"))
                    .toList();
            extra = String.format("%n       (리더 로그의 NotEnoughReplicasException %d줄)", nes.size());
        }
        if (key.equals("unclean.leader.election.enable") && after.startsWith("리더 없음")) {
            // 설정만으로 안 뽑히면, 운영자가 손으로 "깨끗하지 않은 선출"을 시킨다
            int f = fs.get(0);
            String out = Box.sh(
                    List.of(
                            "docker",
                            "exec",
                            Box.name(f),
                            "kafka-leader-election",
                            "--bootstrap-server",
                            Box.name(f) + ":19092",
                            "--election-type",
                            "unclean",
                            "--topic",
                            topic,
                            "--partition",
                            "0"),
                    true);
            Box.sleep(2000);
            String manual = Kit.describe(topic, 0);
            int[] d0 = {0};
            Set<String> seen = present(topic, d0);
            extra = String.format(
                    "%n       (손으로 unclean 선출 → %s · %s · 이때 읽힌 성공 값 %s)",
                    out.contains("Successfully") ? "성공" : out.trim(),
                    manual,
                    Lab.n(s.ok.stream().filter(seen::contains).count()));
        }
        // 리더가 없으면 읽을 수 없다. 남은 값은 다시 띄운 뒤에 센다
        Set<String> beforeRestart = null;
        int[] dup = {0};
        if (!after.startsWith("리더 없음")) {
            beforeRestart = present(topic, dup);
        }
        restore(leader);
        waitIsr(topic, 3);
        Set<String> present = present(topic, dup);
        System.out.println(report(rep, s, present, dup[0])
                + String.format(
                        "%n       (팔로워를 멈추고 %s 까지 %.1f초 · 그때 보낸 100 중 성공 %s)"
                                + "%n       (리더를 죽인 뒤 %.1f초: %s · 다시 띄우기 전에 읽힌 성공 값 %s)",
                        isrBefore,
                        shrinkMs / 1000.0,
                        Lab.n(okBefore),
                        (change < 0 ? 30_000 : change) / 1000.0,
                        after,
                        beforeRestart == null
                                ? "읽을 수 없음"
                                : Lab.n(s.ok.stream()
                                        .filter(beforeRestart::contains)
                                        .count()))
                + extra);
    }
}
