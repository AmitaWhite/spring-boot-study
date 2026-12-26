package com.example.demo.notes.shard.sc;

import com.example.demo.notes.shard.common.Db;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.LongSupplier;

/** 6절 — 전역 ID: 샤드마다 AUTO_INCREMENT · 띄워 세기 · 시간순 ID(Snowflake 모양). */
public final class IdLab {

    private IdLab() {}

    public static void run(int reps, String only) throws Exception {
        if (only == null || only.contains("ai")) {
            autoIncrement();
        }
        if (only == null || only.contains("snow")) {
            snowflake(reps);
        }
    }

    // ------------------------------------------------------------------ AUTO_INCREMENT

    static void autoIncrement() throws SQLException {
        for (int s = 0; s < 2; s++) {
            Db.exec(
                    s,
                    "DROP TABLE IF EXISTS t_ai",
                    "DROP TABLE IF EXISTS t_ai_new",
                    "CREATE TABLE t_ai (id BIGINT AUTO_INCREMENT PRIMARY KEY, note VARCHAR(20))");
        }
        System.out.println("## 6-1 샤드마다 AUTO_INCREMENT — 주문 3건씩");
        for (int s = 0; s < 2; s++) {
            System.out.printf("  샤드 %d: id %s%n", s, insert3(s, "t_ai", 1, 1));
        }
        System.out.println();
        for (int s = 0; s < 2; s++) {
            Db.exec(s, "TRUNCATE t_ai");
        }
        System.out.println("## 6-1 띄워 세기 — auto_increment_increment = 2, offset = 샤드 번호 + 1");
        for (int s = 0; s < 2; s++) {
            System.out.printf("  샤드 %d: id %s%n", s, insert3(s, "t_ai", 2, s + 1));
        }
        System.out.println("## 6-1 샤드를 셋으로 — increment = 3 으로 바꾸고, 새 샤드는 offset = 3");
        for (int s = 0; s < 2; s++) {
            System.out.printf("  샤드 %d: 이어서 id %s%n", s, insert3(s, "t_ai", 3, s + 1));
        }
        // 새 샤드 = 샤드 0 서버 안의 새 표 t_ai_new 로 흉내 낸다
        Db.exec(0, "CREATE TABLE t_ai_new (id BIGINT AUTO_INCREMENT PRIMARY KEY, note VARCHAR(20))");
        System.out.printf("  새 샤드: id %s%n", insert3(0, "t_ai_new", 3, 3));
        System.out.println();
        for (int s = 0; s < 2; s++) {
            Db.exec(s, "DROP TABLE IF EXISTS t_ai", "DROP TABLE IF EXISTS t_ai_new");
        }
    }

    static String insert3(int shard, String table, int inc, int off) throws SQLException {
        List<Long> ids = new ArrayList<>();
        try (Connection c = Db.connect(shard);
                Statement s = c.createStatement()) {
            s.execute("SET SESSION auto_increment_increment = " + inc);
            s.execute("SET SESSION auto_increment_offset = " + off);
            for (int i = 0; i < 3; i++) {
                s.executeUpdate("INSERT INTO " + table + " (note) VALUES ('x')");
                ids.add(Db.num(c, "SELECT LAST_INSERT_ID()"));
            }
        }
        return ids.toString();
    }

    // ------------------------------------------------------------------ Snowflake 모양

    /** 2026-01-01T00:00:00Z 부터의 밀리초. 41비트면 약 69년. */
    static final long EPOCH = Instant.parse("2026-01-01T00:00:00Z").toEpochMilli();

    /** 1비트 부호(0) | 41비트 시각(ms) | 10비트 서버 번호 | 12비트 순번. */
    static final class Snowflake {
        final long worker;
        final LongSupplier clock;
        final boolean guard;
        long lastMs = -1;
        long seq;
        long waitedForSeq; // 같은 ms 에 4096개를 다 써서 다음 ms 를 기다린 횟수
        long waitedForClock; // 시계가 뒤로 가서 따라잡을 때까지 기다린 ms
        long rewindGap = -1; // 처음 시계가 뒤로 갔을 때 lastMs - now
        long rewindSeq = -1; // 그때의 순번(그 ms 에 이미 낸 마지막 순번)

        Snowflake(long worker, LongSupplier clock, boolean guard) {
            this.worker = worker;
            this.clock = clock;
            this.guard = guard;
        }

        long next() {
            long now = clock.getAsLong() - EPOCH;
            if (now < lastMs && rewindGap < 0) {
                rewindGap = lastMs - now;
                rewindSeq = seq;
            }
            if (guard && now < lastMs) {
                long start = now;
                while (now < lastMs) {
                    now = clock.getAsLong() - EPOCH;
                }
                waitedForClock += lastMs - start;
            }
            if (now == lastMs) {
                seq = (seq + 1) & 4095;
                if (seq == 0) {
                    waitedForSeq++;
                    while (now <= lastMs) {
                        now = clock.getAsLong() - EPOCH;
                    }
                }
            } else {
                seq = 0;
            }
            lastMs = now;
            return (now << 22) | (worker << 12) | seq;
        }
    }

    static final int N = 1_000_000;

    static void snowflake(int reps) {
        System.out.println("## 6-2 Snowflake 모양 ID — 서버 번호 1, 한 스레드에서 1,000,000개");
        long one = new Snowflake(1, System::currentTimeMillis, true).next();
        System.out.printf("  예: %d%n", one);
        System.out.printf(
                "    = 시각 %d ms (%s) | 서버 %d | 순번 %d%n",
                one >>> 22,
                Instant.ofEpochMilli((one >>> 22) + EPOCH)
                        .atZone(ZoneId.of("Asia/Seoul"))
                        .toLocalDateTime(),
                (one >>> 12) & 1023,
                one & 4095);
        System.out.println("  시계               지킴    ms     중복  거꾸로  순번 대기  시계 대기(ms)");
        for (int rep = 1; rep <= reps; rep++) {
            row("그대로", new Snowflake(1, System::currentTimeMillis, true), true);
        }
        for (int rep = 1; rep <= reps; rep++) {
            for (boolean guard : new boolean[] {false, true}) {
                // 50만 번째에 시계가 10ms 뒤로 간다(NTP 가 시계를 맞춘 것처럼)
                LongSupplier back = () -> System.currentTimeMillis() - SHIFT[0];
                row("50만 번째에 -10ms", new Snowflake(1, back, guard), guard);
            }
        }
        System.out.println("  (중복 = 이미 나온 값, 거꾸로 = 바로 앞 ID 보다 작은 것)");
        System.out.println();
    }

    /** 시계를 뒤로 미는 양(ms). row() 가 ID 50만 개를 만든 뒤 10 으로 바꾼다. */
    static final long[] SHIFT = {0};

    static void row(String label, Snowflake g, boolean guard) {
        boolean step = label.contains("-10ms");
        SHIFT[0] = 0;
        Set<Long> seen = new HashSet<>(N * 2);
        long dup = 0;
        long back = 0;
        long prev = -1;
        long t0 = System.nanoTime();
        long[] ids = new long[N];
        for (int i = 0; i < N; i++) {
            if (step && i == N / 2) {
                SHIFT[0] = 10;
            }
            ids[i] = g.next();
        }
        double ms = Db.ms(System.nanoTime() - t0);
        for (long id : ids) {
            if (!seen.add(id)) {
                dup++;
            }
            if (id < prev) {
                back++;
            }
            prev = id;
        }
        System.out.printf(
                "  %s %s %6.0f %8d %7d %9d %10d%n",
                com.example.demo.notes.shard.common.Text.pad(label, 18),
                guard ? "예    " : "아니오",
                ms,
                dup,
                back,
                g.waitedForSeq,
                g.waitedForClock);
        if (step && !guard) {
            System.out.printf(
                    "      되감긴 폭 %dms · 순번 %d → 꽉 채웠다면 %d × 4,096 + %d + 1 = %,d%n",
                    g.rewindGap, g.rewindSeq, g.rewindGap, g.rewindSeq, g.rewindGap * 4096 + g.rewindSeq + 1);
        }
    }
}
