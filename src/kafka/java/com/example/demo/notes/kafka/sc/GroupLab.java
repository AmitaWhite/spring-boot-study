package com.example.demo.notes.kafka.sc;

import com.example.demo.notes.kafka.common.Box;
import com.example.demo.notes.kafka.common.Kit;
import com.example.demo.notes.kafka.common.Proc;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * rebalance · slow · lag: 컨슈머 그룹에 컨슈머가 들어오고 나갈 때, 처리가 너무 느릴 때, 밀릴 때.
 */
public final class GroupLab {

    private GroupLab() {}

    /** 배경에서 키를 돌려 가며 초당 약 perSec 개를 보낸다. */
    static final class Feeder {
        final AtomicBoolean on = new AtomicBoolean(true);
        final Send s = new Send(Map.of());
        final Thread t;

        Feeder(String topic, int perSec) {
            t = new Thread(() -> {
                long t0 = System.nanoTime();
                int i = 0;
                var tpl = Kit.template(Map.of());
                while (on.get()) {
                    String v = String.valueOf(i);
                    tpl.send(topic, "k" + (i % 60), v);
                    s.sent.incrementAndGet();
                    i++;
                    long due = t0 + (long) i * 1_000_000_000L / perSec;
                    long wait = due - System.nanoTime();
                    if (wait > 0) {
                        Box.sleep(wait / 1_000_000);
                    }
                }
                tpl.flush();
                tpl.destroy();
            });
            t.start();
        }

        long stop() {
            on.set(false);
            try {
                t.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return s.sent.get();
        }
    }

    // ------------------------------------------------------------------ rebalance

    public static void rebalance(Lab lab) {
        System.out.println("파티션 6 · 초당 50개(키 60가지) · 컨슈머 A · B (프로세스 둘, 각 스레드 1) · 한 건 10ms");
        System.out.println("보내기 시작 10초 뒤에 일을 하나 일으키고, 처리가 멈춘 가장 긴 틈과 중복을 잰다.");
        System.out.println();
        String[] titles = {"C 가 새로 들어온다 (컨슈머를 하나 더 띄움)", "B 가 SIGTERM 으로 내려간다 (배포 · 정상 종료)", "B 를 kill -9 (프로세스가 죽음)"};
        for (int v = 1; v <= 3; v++) {
            if (!lab.want(v)) {
                continue;
            }
            lab.title(v, titles[v - 1]);
            for (int r = 1; r <= lab.reps; r++) {
                rebalanceOnce(lab, v, r);
            }
            System.out.println();
        }
    }

    static void rebalanceOnce(Lab lab, int v, int rep) {
        String topic = Kit.fresh("rb");
        String group = Kit.fresh("g");
        Kit.topic(topic, 6, 3, Map.of());
        List<String> args = Lab.args("--lab.topic=" + topic, "--lab.group=" + group, "--lab.workMs=10");
        Proc a = lab.app("v" + v + "-" + rep + "-A", args);
        Proc b = lab.app("v" + v + "-" + rep + "-B", args);
        List<Proc> all = new ArrayList<>(List.of(a, b));
        // 둘 다 파티션을 받을 때까지 (첫 합류는 group.initial.rebalance.delay.ms 3초를 기다린다)
        long until = System.currentTimeMillis() + 60_000;
        while (System.currentTimeMillis() < until && !(lastAssignNonEmpty(a) && lastAssignNonEmpty(b))) {
            Box.sleep(200);
        }
        Feeder f = new Feeder(topic, 50);
        Box.sleep(10_000);
        long ev = System.currentTimeMillis();
        Proc c = null;
        switch (v) {
            case 1 -> {
                c = lab.app("v" + v + "-" + rep + "-C", args);
                all.add(c);
            }
            case 2 -> b.term();
            default -> b.kill();
        }
        String joined = "";
        if (c != null) {
            // C 가 뜨는 데 걸리는 시간은 맥의 부하에 따라 수 초 ~ 20초를 넘는다. 파티션을 받을 때까지 본다
            long until3 = System.currentTimeMillis() + 90_000;
            while (System.currentTimeMillis() < until3 && !lastAssignNonEmpty(c)) {
                Box.sleep(200);
            }
            Proc cc = c;
            joined = cc.events().stream()
                    .filter(e -> e.kind().equals("assign") && !e.extra().equals("[]"))
                    .findFirst()
                    .map(e -> String.format(" (C 가 파티션을 받은 때 +%.1f초)", (e.epoch() - ev) / 1000.0))
                    .orElse(" (C 가 파티션을 못 받음)");
            Box.sleep(10_000);
        } else {
            Box.sleep(v == 3 ? 60_000 : 20_000);
        }
        long sent = f.stop();
        // 남은 것을 다 처리할 때까지
        long until2 = System.currentTimeMillis() + 60_000;
        while (System.currentTimeMillis() < until2 && Kit.committedSum(group) < sent) {
            Box.sleep(500);
        }
        long stopAt = System.currentTimeMillis();
        for (Proc p : all) {
            p.stop();
        }
        // 처리 시각을 파티션별로 (일 1초 전 ~ 내리기 직전)
        Map<Integer, List<Long>> byPart = new TreeMap<>();
        List<Long> any = new ArrayList<>();
        Map<String, Integer> counts = new HashMap<>();
        for (Proc p : all) {
            for (var e : p.events()) {
                if (e.kind().equals("done")) {
                    counts.merge(e.value(), 1, Integer::sum);
                    if (e.epoch() >= ev - 1000 && e.epoch() <= stopAt) {
                        byPart.computeIfAbsent(e.partition(), k -> new ArrayList<>())
                                .add(e.epoch());
                        any.add(e.epoch());
                    }
                }
            }
        }
        long whole = gap(any);
        StringBuilder stalled = new StringBuilder();
        for (var en : byPart.entrySet()) {
            long g = gap(en.getValue());
            if (g > 1000) {
                stalled.append(stalled.isEmpty() ? "" : " · ")
                        .append(String.format("p%d %.1f", en.getKey(), g / 1000.0));
            }
        }
        long dups = counts.values().stream()
                .filter(n -> n > 1)
                .mapToLong(n -> n - 1)
                .sum();
        long missing = sent - counts.size();
        System.out.printf(
                "  %d회: 그룹 전체가 멈춘 가장 긴 틈 %.1f초 · 1초 넘게 멈춘 파티션 %s%n" + "       보냄 %s · 처리 %s · 중복 %s · 빠짐 %s%s%n",
                rep,
                whole / 1000.0,
                stalled.isEmpty() ? "없음" : stalled + "초",
                Lab.n(sent),
                Lab.n(counts.values().stream().mapToLong(Integer::longValue).sum()),
                Lab.n(dups),
                Lab.n(missing),
                joined);
        if (rep == 1) {
            List<String> tl = new ArrayList<>();
            for (Proc p : all) {
                for (var e : p.events()) {
                    if ((e.kind().equals("assign")
                                    || e.kind().equals("revoke")
                                    || e.kind().equals("lost"))
                            && e.epoch() >= ev - 1000
                            && e.epoch() < stopAt) {
                        tl.add(String.format(
                                "%013d       %+7.1f초  %s %-6s %s",
                                e.epoch(),
                                (e.epoch() - ev) / 1000.0,
                                p.name.substring(p.name.length() - 1),
                                e.kind(),
                                e.extra()));
                    }
                }
            }
            tl.stream().sorted().forEach(l -> System.out.println(l.substring(13)));
        }
    }

    static boolean lastAssignNonEmpty(Proc p) {
        return p.events().stream()
                .filter(e -> e.kind().equals("assign"))
                .reduce((x, y) -> y)
                .map(e -> !e.extra().equals("[]"))
                .orElse(false);
    }

    /** 이어진 두 처리 사이의 가장 긴 틈(ms). */
    static long gap(List<Long> ts) {
        List<Long> s = ts.stream().sorted().toList();
        long best = 0;
        for (int i = 1; i < s.size(); i++) {
            best = Math.max(best, s.get(i) - s.get(i - 1));
        }
        return best;
    }

    // ------------------------------------------------------------------ slow

    public static void slow(Lab lab) {
        System.out.println("파티션 1 · 메시지 30개 · 한 건 1,500ms · max.poll.interval.ms=10000 (기본 300000) · 45초 동안 본다");
        System.out.println();
        String[][] vs = {{"max.poll.records=10 (한 번에 15초어치)", "10"}, {"max.poll.records=5 (한 번에 7.5초어치)", "5"}};
        for (int v = 1; v <= 2; v++) {
            if (!lab.want(v)) {
                continue;
            }
            lab.title(v, vs[v - 1][0]);
            for (int r = 1; r <= lab.reps; r++) {
                String topic = Kit.fresh("slow");
                String group = Kit.fresh("g");
                Kit.topic(topic, 1, 3, Map.of());
                Proc a = lab.app(
                        "v" + v + "-" + r,
                        Lab.args(
                                "--lab.topic=" + topic,
                                "--lab.group=" + group,
                                "--lab.workMs=1500",
                                "--spring.kafka.consumer.max-poll-records=" + vs[v - 1][1],
                                "--spring.kafka.consumer.properties.max.poll.interval.ms=10000"));
                a.awaitCount("assign", 1, 60_000);
                Kit.sendAll(
                        topic,
                        null,
                        java.util.stream.IntStream.range(0, 30)
                                .mapToObj(String::valueOf)
                                .toList());
                Box.sleep(45_000);
                long committed = Kit.committedSum(group);
                a.stop();
                Map<String, Integer> counts = Lab.doneCounts(List.of(a), "done");
                long calls =
                        counts.values().stream().mapToLong(Integer::longValue).sum();
                long kicked = a.countLines(l -> l.contains("poll timeout has expired"));
                long commitFail = a.countLines(l -> l.contains("CommitFailedException") && !l.startsWith("\t"));
                System.out.printf(
                        "  %d회: 처리 호출 %d · 서로 다른 값 %d · 중복 %d · 커밋 위치 %d / 30%n"
                                + "       로그: \"poll timeout has expired\" %d줄 · CommitFailedException %d줄%n",
                        r, calls, counts.size(), calls - counts.size(), committed, kicked, commitFail);
                if (r == 1) {
                    a.firstLines(l -> l.contains("poll timeout has expired") || l.contains("CommitFailedException"), 2)
                            .forEach(l -> System.out.println("       " + SendLab.cut(l)));
                }
            }
            System.out.println();
        }
    }

    // ------------------------------------------------------------------ lag

    public static void lag(Lab lab) {
        System.out.println("파티션 3 · 초당 200개 20초 · 한 프로세스 concurrency=4 · 한 건 20ms (스레드 하나가 초당 50개)");
        System.out.println();
        lab.title(1, "LAG 이 느는 모양 · 파티션보다 많은 컨슈머");
        for (int r = 1; r <= lab.reps; r++) {
            String topic = Kit.fresh("lag");
            String group = Kit.fresh("g");
            Kit.topic(topic, 3, 3, Map.of());
            Proc a = lab.app(
                    "lag-" + r,
                    Lab.args(
                            "--lab.topic=" + topic,
                            "--lab.group=" + group,
                            "--lab.workMs=20",
                            "--spring.kafka.listener.concurrency=4"));
            a.awaitCount("assign", 4, 60_000);
            Box.sleep(1000);
            Feeder f = new Feeder(topic, 200);
            List<String> lags = new ArrayList<>();
            String firstDescribe = "";
            String members = "";
            for (int s = 5; s <= 20; s += 5) {
                Box.sleep(5000);
                String d = Box.cli(
                        "kafka-consumer-groups", "--bootstrap-server", LogLab.BS, "--describe", "--group", group);
                lags.add(s + "초 " + Lab.n(totalLag(d)));
                if (s == 10) {
                    firstDescribe = LogLab.compactGroups(d);
                    members = compactMembers(Box.cli(
                            "kafka-consumer-groups",
                            "--bootstrap-server",
                            LogLab.BS,
                            "--describe",
                            "--group",
                            group,
                            "--members"));
                }
            }
            long sent = f.stop();
            long t0 = System.currentTimeMillis();
            while (Kit.committedSum(group) < sent && System.currentTimeMillis() - t0 < 120_000) {
                Box.sleep(500);
            }
            long drain = System.currentTimeMillis() - t0;
            a.stop();
            Map<String, Integer> byThread = new TreeMap<>();
            a.events().stream()
                    .filter(e -> e.kind().equals("done"))
                    .forEach(e -> byThread.merge(e.thread(), 1, Integer::sum));
            System.out.printf(
                    "  %d회: LAG 합 %s · 보냄 %s · 다 따라잡기까지 %.1f초%n",
                    r, String.join(" → ", lags), Lab.n(sent), drain / 1000.0);
            System.out.printf("       스레드별 처리 %s%n", byThread);
            if (r == 1) {
                System.out.println("       10초 때 kafka-consumer-groups --describe:");
                firstDescribe.lines().forEach(l -> System.out.println("         " + l));
                System.out.println("       10초 때 kafka-consumer-groups --describe --members:");
                members.lines().forEach(l -> System.out.println("         " + l));
            }
        }
        System.out.println();
    }

    static long totalLag(String describe) {
        long sum = 0;
        for (String l : describe.split("\n")) {
            String[] f = l.trim().split("\\s+");
            if (f.length >= 9 && f[5].matches("\\d+")) {
                sum += Long.parseLong(f[5]);
            }
        }
        return sum;
    }

    /** GROUP CONSUMER-ID HOST CLIENT-ID #PARTITIONS 에서 둘만. */
    static String compactMembers(String out) {
        StringBuilder b = new StringBuilder();
        for (String l : out.split("\n")) {
            String[] f = l.trim().split("\\s+");
            if (f.length >= 5) {
                b.append(String.format("%-28s %s%n", LogLab.shortId(f[1]), f[4]));
            }
        }
        return b.toString();
    }
}
