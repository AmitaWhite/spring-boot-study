package com.example.demo.notes.shard.sc;

import com.example.demo.notes.shard.common.Db;
import com.example.demo.notes.shard.common.Gen;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 1절 — 두 샤드에 나눠 둔 주문에서 "전체 최근 주문 20개"를 뽑는다. */
public final class FirstLab {

    /** (created_at, id, shard) 한 줄. */
    record Row(String createdAt, long id, int shard) {}

    static final Comparator<Row> NEWEST =
            Comparator.comparing(Row::createdAt).thenComparingLong(Row::id).reversed();

    private FirstLab() {}

    public static void run(int reps) throws SQLException {
        Gen.ensureOrders();
        System.out.println("## 1 샤드 둘에 주문 나눠 넣기 — user_id % 2");
        for (int s = 0; s < 2; s++) {
            System.out.printf("  샤드 %d: orders %,d행%n", s, Db.num(s, "SELECT COUNT(*) FROM orders"));
        }
        List<Long> truth = truth();
        int[] from = new int[2];
        for (Row r : top(20)) {
            from[r.shard()]++;
        }
        System.out.printf("  정답(두 샤드 전체를 앱에서 정렬한 최근 20개): 샤드 0에서 %d개, 샤드 1에서 %d개%n%n", from[0], from[1]);

        System.out.println("## 1 최근 주문 20개");
        System.out.println("  방법                          받은 행  거친 행(샤드 0 · 1)  정답과 같은 것");
        String first = null;
        for (int rep = 1; rep <= reps; rep++) {
            String out = line("샤드 0에만 LIMIT 20", new int[] {20, 0}, truth)
                    + line("샤드마다 LIMIT 10 → 합쳐 20", new int[] {10, 10}, truth)
                    + line("샤드마다 LIMIT 20 → 합쳐 20", new int[] {20, 20}, truth);
            if (first == null) {
                first = out;
                System.out.print(out);
            } else if (!out.equals(first)) {
                System.out.println("  회차 " + rep + " 이 달랐다:");
                System.out.print(out);
            }
        }
        System.out.println("  (" + reps + "회 돌려 처음과 다른 회차만 따로 찍는다)");
        System.out.println();
    }

    static String line(String label, int[] limits, List<Long> truth) throws SQLException {
        List<Row> got = new ArrayList<>();
        long[] read = new long[2];
        for (int s = 0; s < 2; s++) {
            if (limits[s] == 0) {
                continue;
            }
            try (Connection c = Db.connect(s)) {
                Db.flushStatus(c);
                for (String[] r : Db.rows(
                        c, "SELECT created_at, id FROM orders ORDER BY created_at DESC, id DESC LIMIT " + limits[s])) {
                    got.add(new Row(r[0], Long.parseLong(r[1]), s));
                }
                Map<String, Long> h = Db.handler(c);
                read[s] = Db.sum(h);
            }
        }
        int received = got.size();
        got.sort(NEWEST);
        Set<Long> answer = new HashSet<>();
        for (Row r : got.subList(0, Math.min(20, got.size()))) {
            answer.add(r.id());
        }
        int same = 0;
        for (long id : truth) {
            if (answer.contains(id)) {
                same++;
            }
        }
        return String.format(
                "  %s%7d %20s %14d/20%n",
                com.example.demo.notes.shard.common.Text.pad(label, 30), received, read[0] + " · " + read[1], same);
    }

    /** 두 샤드의 (created_at, id) 를 전부 받아 앱에서 정렬한 최근 20개 id. */
    static List<Long> truth() throws SQLException {
        List<Long> out = new ArrayList<>();
        for (Row r : top(20)) {
            out.add(r.id());
        }
        return out;
    }

    static List<Row> top(int n) throws SQLException {
        List<Row> all = new ArrayList<>();
        for (int s = 0; s < 2; s++) {
            try (Connection c = Db.connect(s)) {
                for (String[] r : Db.rows(c, "SELECT created_at, id FROM orders")) {
                    all.add(new Row(r[0], Long.parseLong(r[1]), s));
                }
            }
        }
        all.sort(NEWEST);
        return all.subList(0, n);
    }
}
