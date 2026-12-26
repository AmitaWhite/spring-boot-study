package com.example.demo.notes.kafka.sc;

import com.example.demo.notes.kafka.common.Box;
import com.example.demo.notes.kafka.common.Kit;
import com.example.demo.notes.kafka.common.Proc;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

/**
 * first · commit · dedup: 메시지 1,000개를 보내고, 컨슈머가 처리하는 도중 kill -9, 다시 띄워 끝까지.
 * 값마다 done 이 몇 번 찍혔나로 중복 · 빠짐을 센다. 죽인 순간 그룹이 커밋한 위치도 찍는다.
 */
public final class CommitLab {

    static final int N = 1000;
    static final int KILL_AT = 600;
    static final long WORK_MS = 10;

    private CommitLab() {}

    record Variant(int no, String title, List<String> args) {}

    public static void run(Lab lab) {
        List<Variant> vs = new ArrayList<>();
        vs.add(new Variant(1, "Spring Kafka 기본 (AckMode BATCH · enable.auto.commit=false)", List.of()));
        if (!lab.scenario.equals("first")) {
            vs.add(new Variant(2, "AckMode RECORD (한 건마다 커밋)", List.of("--spring.kafka.listener.ack-mode=record")));
            vs.add(new Variant(
                    3,
                    "enable.auto.commit=true (클라이언트가 5초마다 커밋)",
                    List.of("--spring.kafka.consumer.enable-auto-commit=true")));
            vs.add(new Variant(
                    4,
                    "auto commit + 일을 다른 스레드에 넘기고 바로 돌아옴",
                    List.of("--spring.kafka.consumer.enable-auto-commit=true", "--lab.mode=async")));
            vs.add(new Variant(
                    5,
                    "받자마자 커밋(MANUAL_IMMEDIATE · acknowledge 먼저) 뒤 처리",
                    List.of("--spring.kafka.listener.ack-mode=manual_immediate", "--lab.mode=ackFirst")));
        }
        if (lab.scenario.equals("dedup")) {
            vs.clear();
            vs.add(new Variant(1, "Spring Kafka 기본 + 유니크 키 먼저 INSERT(H2 파일 DB)", List.of("--lab.mode=dedup")));
        }
        System.out.println("메시지 " + N + "개(키 없음) · 파티션 3 · 복제 3 · 한 건 처리 " + WORK_MS + "ms · 컨슈머 하나(스레드 1)");
        System.out.println("처리(done)가 " + KILL_AT + "번 찍히면 kill -9, 같은 그룹으로 다시 띄워 끝까지 처리한다.");
        System.out.println("auto-offset-reset=earliest (커밋이 없는 파티션은 처음부터. 기본 latest 는 2절)");
        System.out.println();
        for (Variant v : vs) {
            if (!lab.want(v.no())) {
                continue;
            }
            lab.title(v.no(), v.title());
            for (int r = 1; r <= lab.reps; r++) {
                once(lab, v, r);
            }
            System.out.println();
        }
    }

    static void once(Lab lab, Variant v, int rep) {
        String topic = Kit.fresh("commit");
        String group = Kit.fresh("g");
        Kit.topic(topic, 3, 3, Map.of());
        // 커밋이 하나도 없는 파티션은 처음부터 읽게 한다. 기본(latest)이면 끝으로 건너뛰어 "빠짐"이 커밋 방식과 섞인다(2절)
        List<String> args = Lab.args(
                "--lab.topic=" + topic,
                "--lab.group=" + group,
                "--lab.workMs=" + WORK_MS,
                "--spring.kafka.consumer.auto-offset-reset=earliest");
        args.addAll(v.args());
        String db = null;
        if (lab.scenario.equals("dedup")) {
            db = "jdbc:h2:file:" + lab.workDir.resolve("db-" + topic).toAbsolutePath();
            args.add("--spring.datasource.url=" + db);
            args.add("--spring.datasource.username=sa");
        }
        Proc a = lab.app("v" + v.no() + "-" + rep + "-a", args);
        if (!a.awaitCount("assign", 1, 60_000)) {
            throw new IllegalStateException("파티션을 못 받았다:\n" + a.raw());
        }
        Kit.sendAll(topic, null, IntStream.range(0, N).mapToObj(String::valueOf).toList());
        // 처리가 KILL_AT 번 될 때까지, 커밋 위치가 바뀌는 순간을 적어 둔다
        int changes = 0;
        String first = null;
        String last = null;
        long lastCommitted = 0;
        long deadline = System.currentTimeMillis() + 120_000;
        while (a.count("done") < KILL_AT) {
            if (System.currentTimeMillis() > deadline) {
                throw new IllegalStateException(KILL_AT + "건을 처리하지 못했다:\n" + a.raw());
            }
            long c = Kit.committedSum(group);
            if (c != lastCommitted) {
                changes++;
                String at = Lab.n(c) + "(처리 " + a.count("done") + ")";
                if (first == null) {
                    first = at;
                }
                last = at;
                lastCommitted = c;
            }
            Box.sleep(200);
        }
        a.kill();
        a.waitExit(10_000);
        long doneBefore = a.count("done");
        long committedAtKill = Kit.committedSum(group);
        String commitLine = changes == 0
                ? "한 번도 안 바뀜"
                : changes == 1 ? "1번 · " + first : changes + "번 · 처음 " + first + " · 마지막 " + last;

        long restartAt = System.currentTimeMillis();
        Proc b = lab.app("v" + v.no() + "-" + rep + "-b", args);
        long until = System.currentTimeMillis() + 120_000;
        long lastChange = System.currentTimeMillis();
        long lastCount = -1;
        while (System.currentTimeMillis() < until) {
            long c = b.count("done") + b.count("dup");
            if (c != lastCount) {
                lastCount = c;
                lastChange = System.currentTimeMillis();
            }
            if (Kit.committedSum(group) >= N && System.currentTimeMillis() - lastChange > 3000) {
                break;
            }
            Box.sleep(500);
        }
        b.stop();
        long firstAfter = b.events().stream()
                .filter(e -> e.kind().equals("done") || e.kind().equals("dup"))
                .mapToLong(e -> e.epoch() - restartAt)
                .min()
                .orElse(-1);
        Map<String, Integer> done = Lab.doneCounts(List.of(a, b), "done");
        long calls = done.values().stream().mapToLong(Integer::longValue).sum();
        long dup = calls - done.size();
        long missing = N - done.size();
        StringBuilder line = new StringBuilder(String.format(
                "  %d회: 죽일 때 처리 %s · 커밋 %s | 다시 띄우고 첫 처리까지 %.1f초%n" + "       끝까지: 처리 %s · 중복 %s · 빠짐 %s",
                rep,
                Lab.n(doneBefore),
                Lab.n(committedAtKill),
                firstAfter / 1000.0,
                Lab.n(calls),
                Lab.n(dup),
                Lab.n(missing)));
        line.append(String.format("%n       죽이기 전 커밋 위치(0.2초마다 봄): %s", commitLine));
        if (db != null) {
            line.append(String.format(" · 걸러 냄 %s · total %s", Lab.n(b.count("dup")), Lab.n(total(db))));
        }
        System.out.println(line);
    }

    static long total(String url) {
        try (Connection c = DriverManager.getConnection(url, "sa", "");
                ResultSet rs = c.createStatement().executeQuery("SELECT n FROM total WHERE id = 1")) {
            rs.next();
            return rs.getLong(1);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
