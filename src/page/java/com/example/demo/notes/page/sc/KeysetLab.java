package com.example.demo.notes.page.sc;

import com.example.demo.notes.page.common.Box;
import com.example.demo.notes.page.common.Q;
import com.example.demo.notes.page.common.Text;
import java.sql.Connection;
import java.sql.SQLException;

/**
 * 5절: keyset(seek) 페이징. "몇 개를 건너뛰나" 대신 "앞 페이지의 마지막 값보다 작은 것"을 묻는다.
 * 같은 뜻의 WHERE 를 세 가지로 써서 인덱스 범위(range)로 쓰이는지 본다.
 */
public final class KeysetLab {

    private KeysetLab() {}

    static final String HEAD = "SELECT * FROM posts WHERE board_id = 1 AND ";
    static final String TAIL = " ORDER BY created_at DESC, id DESC LIMIT 20";

    /** A: 행 생성자(row constructor) 비교 */
    public static String rowCtor(String ts, long id) {
        return HEAD + "(created_at, id) < ('" + ts + "', " + id + ")" + TAIL;
    }

    /** B: OR 로 풀어 쓴 꼴 */
    public static String or(String ts, long id) {
        return HEAD + "(created_at < '" + ts + "' OR (created_at = '" + ts + "' AND id < " + id + "))" + TAIL;
    }

    /** C: B 앞에 범위 조건 하나를 더 쓴 꼴 */
    public static String orRange(String ts, long id) {
        return HEAD + "created_at <= '" + ts + "' AND (created_at < '" + ts + "' OR id < " + id + ")" + TAIL;
    }

    public static void run(int reps) {
        try (Connection c = Box.connect()) {
            System.out.println();
            System.out.println("## 세 가지 꼴 (커서 = 앞 페이지 마지막 행의 created_at, id)");
            System.out.println(
                    "A " + Text.wrap(rowCtor("ts", 0).replace("'ts'", "?").replace(", 0)", ", ?)"), 76, "  "));
            System.out.println("B " + Text.wrap(or("ts", 0).replace("'ts'", "?").replace("< 0", "< ?"), 76, "  "));
            System.out.println(
                    "C " + Text.wrap(orRange("ts", 0).replace("'ts'", "?").replace("< 0", "< ?"), 76, "  "));

            long[] ns = {10_000, 100_000, 500_000, 590_000};
            System.out.println();
            System.out.println("## 계획 (n=100000 자리의 커서, EXPLAIN table | type | key | rows | Extra)");
            String[] cur = cursor(c, 100_000);
            System.out.println("커서: created_at=" + cur[0] + ", id=" + cur[1]);
            for (String[] f : forms(cur)) {
                System.out.println(f[0] + " " + Q.explain(c, f[1]).get(0));
            }

            System.out.println();
            System.out.println("## n 자리마다 (OFFSET n 과 같은 20행을 keyset 으로)");
            System.out.println(Text.l("n", 8) + Text.l("꼴", 4) + Text.l("ms (예열 뒤 " + reps + "회)", 20)
                    + Text.l("OFFSET과 같나", 14) + "읽은 행");
            for (long n : ns) {
                cur = cursor(c, n);
                var expect = Q.ids(c, OffsetLab.byBoard(n));
                for (String[] f : forms(cur)) {
                    double[] t = Q.times(c, f[1], reps);
                    boolean same = Q.ids(c, f[1]).equals(expect);
                    System.out.println(Text.l(n, 8)
                            + Text.l(f[0], 4)
                            + Text.l(Q.ms(t), 20)
                            + Text.l(same ? "같다" : "다르다", 14)
                            + Q.handlerLine(c, f[1]));
                }
            }

            System.out.println();
            System.out.println("## EXPLAIN ANALYZE (n=500000 자리, 시간 칸은 지움)");
            cur = cursor(c, 500_000);
            for (String[] f : forms(cur)) {
                System.out.println("-- " + f[0]);
                Q.analyze(c, f[1]).forEach(System.out::println);
            }

            System.out.println();
            System.out.println("## 다른 꼴 둘 (n=100000 자리 커서)");
            cur = cursor(c, 100_000);
            System.out.println("커서: created_at=" + cur[0] + ", id=" + cur[1] + ". 게시판 1에서 같은 초의 id: "
                    + Q.ids(
                            c,
                            "SELECT id FROM posts WHERE board_id = 1 AND created_at = '" + cur[0]
                                    + "' ORDER BY id DESC"));
            var expect100k = Q.ids(c, OffsetLab.byBoard(100_000));
            String[][] more = {
                {
                    "D",
                    HEAD + "(board_id, created_at, id) < (1, '" + cur[0] + "', " + cur[1] + ")" + TAIL,
                    "D: 인덱스 앞 열까지 넣은 행 생성자 (board_id, created_at, id) < (1, ?, ?)"
                },
                {"W", HEAD + "created_at < '" + cur[0] + "'" + TAIL, "W: created_at < ? 만 (id 를 뺀 커서)"}
            };
            for (String[] f : more) {
                System.out.println(f[2]);
                String[] e = Q.explain(c, f[1]).get(0).split(" \\| ");
                var got = Q.ids(c, f[1]);
                var missing =
                        expect100k.stream().filter(id -> !got.contains(id)).toList();
                System.out.println("   type=" + e[1] + " · OFFSET과 같나 " + (got.equals(expect100k) ? "같다" : "다르다")
                        + (missing.isEmpty() ? "" : " (빠진 id " + missing + ")") + " · 읽은 행 "
                        + Q.handlerLine(c, f[1]));
            }

            System.out.println();
            System.out.println("## PK 순서의 keyset: SELECT * FROM posts WHERE id > ? ORDER BY id LIMIT 20");
            System.out.println(
                    Text.l("n", 8) + Text.l("ms (예열 뒤 " + reps + "회)", 20) + Text.l("OFFSET과 같나", 14) + "읽은 행");
            for (long n : OffsetLab.N_ALL) {
                if (n == 0) {
                    continue;
                }
                long last = Q.ids(c, "SELECT id FROM posts ORDER BY id LIMIT 1 OFFSET " + (n - 1))
                        .get(0);
                String sql = "SELECT * FROM posts WHERE id > " + last + " ORDER BY id LIMIT 20";
                double[] t = Q.times(c, sql, reps);
                boolean same = Q.ids(c, sql).equals(Q.ids(c, OffsetLab.byId(n)));
                System.out.println(
                        Text.l(n, 8) + Text.l(Q.ms(t), 20) + Text.l(same ? "같다" : "다르다", 14) + Q.handlerLine(c, sql));
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 3절 (2)의 n 번째 페이지 바로 앞 행(= 앞 페이지의 마지막 행)의 created_at, id */
    static String[] cursor(Connection c, long n) {
        return Q.row(
                c,
                "SELECT DATE_FORMAT(created_at, '%Y-%m-%d %H:%i:%s.%f'), id FROM posts WHERE board_id = 1 "
                        + "ORDER BY created_at DESC, id DESC LIMIT 1 OFFSET " + (n - 1));
    }

    static String[][] forms(String[] cur) {
        long id = Long.parseLong(cur[1]);
        return new String[][] {{"A", rowCtor(cur[0], id)}, {"B", or(cur[0], id)}, {"C", orRange(cur[0], id)}};
    }
}
