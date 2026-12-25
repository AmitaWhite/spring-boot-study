package com.example.demo.notes.sched.sc;

import com.example.demo.notes.sched.common.Box;
import com.example.demo.notes.sched.common.Proc;
import com.example.demo.notes.sched.common.Text;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * 5절 — 같은 앱을 java 프로세스 둘(서버 A · B)로 띄우고, 같은 cron(같은 초 하나)으로 같은 일을 시킨다.
 *
 *   twice   일 = 정산(안 끝난 주문 100건을 읽어 한 건씩 지급 행을 넣는다, 한 건 20ms)
 *   atleast 일 = 보고(오늘 보고서 행 하나, 금방 끝남). B 는 0.5초 늦게 깨어난다
 */
public final class TwiceLab {

    private TwiceLab() {}

    record V(String name, String lock, List<String> both, List<String> onlyB) {}

    public static void run(Lab lab, boolean atLeast) {
        List<V> variants = new ArrayList<>();
        if (!atLeast) {
            variants.add(new V("막지 않음", "none", List.of(), List.of()));
            variants.add(new V("GET_LOCK", "getlock", List.of(), List.of()));
            variants.add(new V("SKIP LOCKED", "skiplocked", List.of(), List.of()));
            variants.add(new V("ShedLock", "shedlock", List.of(), List.of()));
            variants.add(new V(
                    "ShedLock 앱 시계 · B 시계 +60초 · B 0.3초 늦게",
                    "shedlock",
                    List.of("--sched.dbTime=false"),
                    List.of("--sched.clockSkewMs=60000", "--sched.skewMs=300")));
            variants.add(new V(
                    "ShedLock DB 시계 · B 시계 +60초 · B 0.3초 늦게",
                    "shedlock",
                    List.of("--sched.dbTime=true"),
                    List.of("--sched.clockSkewMs=60000", "--sched.skewMs=300")));
            // 정산의 UPDATE 에 상태 조건(AND settled = 0)을 붙이고 바뀐 행이 1일 때만 지급
            variants.add(new V("막지 않음 + 상태 조건", "none", List.of("--sched.guard=true"), List.of()));
            variants.add(new V(
                    "ShedLock 앱 시계 · B 시계 +60초 · B 0.3초 늦게 + 상태 조건",
                    "shedlock",
                    List.of("--sched.dbTime=false", "--sched.guard=true"),
                    List.of("--sched.clockSkewMs=60000", "--sched.skewMs=300")));
        } else {
            variants.add(new V("막지 않음", "none", List.of(), List.of()));
            variants.add(new V("GET_LOCK", "getlock", List.of(), List.of()));
            variants.add(new V("ShedLock lockAtLeastFor=0s", "shedlock", List.of("--sched.atLeast=0s"), List.of()));
            variants.add(new V("ShedLock lockAtLeastFor=5s", "shedlock", List.of("--sched.atLeast=5s"), List.of()));
            variants.add(new V("막지 않음 + UNIQUE(day)", "none", List.of("--sched.unique=true"), List.of()));
        }
        if (atLeast) {
            System.out.println("일: 보고 — INSERT INTO report(day, ...) VALUES (CURDATE(), ...) 한 행, 그 뒤 50ms");
            System.out.println("B 는 cron 시각보다 500ms 늦게 깨어난다(--sched.skewMs=500). 시각은 cron 이 가리킨 초부터");
        } else {
            System.out.println("일: 정산 — 안 끝난 주문 100건, 한 건 = 트랜잭션 하나(지급 INSERT + 주문 UPDATE) + 20ms");
            System.out.println("서버 A · B = 같은 jar 의 java 프로세스 둘. 둘 다 같은 cron(같은 초 하나). 시각은 그 초부터");
        }
        for (V v : variants) {
            if (lab.skip(v.name())) {
                continue;
            }
            for (int rep = 1; rep <= lab.reps; rep++) {
                reset(atLeast, v.both().contains("--sched.unique=true"));
                // 8초 뒤의 한 초를 cron 으로 준다. 두 프로세스가 그 안에 다 뜬다
                ZonedDateTime fire =
                        ZonedDateTime.now().truncatedTo(ChronoUnit.SECONDS).plusSeconds(8);
                String cron = fire.getSecond() + " " + fire.getMinute() + " " + fire.getHour() + " * * *";
                long t0 = fire.toInstant().toEpochMilli();
                List<Proc> ps = new ArrayList<>();
                for (String s : List.of("A", "B")) {
                    List<String> args = Lab.db("lock");
                    args.addAll(List.of(
                            "--logging.level.root=WARN",
                            "--sched.server=" + s,
                            "--sched.lock=" + v.lock(),
                            "--sched.work=" + (atLeast ? "report" : "settle"),
                            "--sched.cron=" + cron,
                            "--sched.t0=" + t0,
                            "--sched.rowMs=20"));
                    args.addAll(v.both());
                    if (s.equals("B")) {
                        args.addAll(v.onlyB());
                        if (atLeast) {
                            args.add("--sched.skewMs=500");
                        }
                    }
                    ps.add(Proc.start(s, lab.log(v.name(), rep, s), args));
                }
                try {
                    for (Proc p : ps) {
                        boolean ok = p.await(
                                evs -> evs.stream()
                                        .anyMatch(e -> e.what().startsWith("끝")
                                                || e.what().startsWith("건너뜀")
                                                || e.what().startsWith("넣음")),
                                40_000);
                        if (!ok) {
                            throw new IllegalStateException(p.name + " 가 끝나지 않았다:\n" + p.raw());
                        }
                    }
                    Box.sleep(300);
                } finally {
                    ps.forEach(Proc::kill);
                    ps.forEach(p -> p.waitExit(10_000));
                }
                if (rep == 1) {
                    for (Proc p : ps) {
                        p.infos().stream()
                                .filter(s -> s.startsWith("ShedLock"))
                                .forEach(s -> System.out.println("   " + p.name + ": " + s));
                    }
                    List<Proc.Ev> all = new ArrayList<>();
                    ps.forEach(p -> all.addAll(p.events()));
                    all.stream()
                            .filter(e -> !e.what().endsWith("건째") || e.what().startsWith("50건째"))
                            .sorted((a, b) -> Long.compare(a.epoch(), b.epoch()))
                            .forEach(e -> System.out.println("   " + Text.ev(e, true)));
                }
                if (atLeast) {
                    System.out.println("   " + rep + "회: 보고 행 " + Box.num("SELECT COUNT(*) FROM report") + " (A "
                            + Box.num("SELECT COUNT(*) FROM report WHERE server='A'") + " · B "
                            + Box.num("SELECT COUNT(*) FROM report WHERE server='B'") + ")");
                } else {
                    long total = Box.num("SELECT COUNT(*) FROM payout");
                    long distinct = Box.num("SELECT COUNT(DISTINCT order_id) FROM payout");
                    System.out.println("   " + rep + "회: 지급 행 " + total + " (A "
                            + Box.num("SELECT COUNT(*) FROM payout WHERE server='A'") + " · B "
                            + Box.num("SELECT COUNT(*) FROM payout WHERE server='B'") + ") · 주문 " + distinct
                            + "건 · 두 번 지급된 주문 "
                            + Box.num("SELECT COUNT(*) FROM (SELECT order_id FROM payout GROUP BY order_id "
                                    + "HAVING COUNT(*) > 1) d")
                            + "건 · 안 끝난 주문 " + Box.num("SELECT COUNT(*) FROM orders WHERE settled = 0"));
                }
            }
        }
        System.out.println();
        System.out.println("# cron 은 JVM 기본 시간대(" + ZoneId.systemDefault() + ")의 벽시계로 읽힌다");
    }

    static void reset(boolean report, boolean unique) {
        Box.exec(
                "DROP TABLE IF EXISTS orders",
                "DROP TABLE IF EXISTS payout",
                "DROP TABLE IF EXISTS report",
                "DROP TABLE IF EXISTS shedlock",
                "CREATE TABLE orders (id INT PRIMARY KEY, amount INT NOT NULL, settled TINYINT NOT NULL DEFAULT 0)",
                "CREATE TABLE payout (id BIGINT AUTO_INCREMENT PRIMARY KEY, order_id INT NOT NULL, "
                        + "server CHAR(1) NOT NULL, round INT NOT NULL, at_ms BIGINT NOT NULL)",
                "CREATE TABLE report (id BIGINT AUTO_INCREMENT PRIMARY KEY, day DATE NOT NULL, server CHAR(1) NOT NULL, "
                        + "at_ms BIGINT NOT NULL" + (unique ? ", UNIQUE KEY uk_day (day)" : "") + ")",
                // ShedLock README 의 MySQL 표
                "CREATE TABLE shedlock (name VARCHAR(64) NOT NULL, lock_until TIMESTAMP(3) NOT NULL, "
                        + "locked_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3), "
                        + "locked_by VARCHAR(255) NOT NULL, PRIMARY KEY (name))");
        StringBuilder sb = new StringBuilder("INSERT INTO orders(id, amount) VALUES ");
        for (int i = 1; i <= 100; i++) {
            sb.append(i > 1 ? "," : "")
                    .append("(")
                    .append(i)
                    .append(",")
                    .append(1000 * i)
                    .append(")");
        }
        Box.exec(sb.toString());
    }
}
