package com.example.demo.notes.page.sc;

import com.example.demo.notes.page.common.Box;
import com.example.demo.notes.page.common.Q;
import com.example.demo.notes.page.common.Text;
import java.sql.Connection;
import java.sql.SQLException;

/**
 * 8절 앞부분: 전체 건수(COUNT)는 얼마짜리인가. 게시판 크기별로 목록 1페이지와 COUNT(*) 를 잰다.
 */
public final class CountLab {

    private CountLab() {}

    public static void run(int reps) {
        long[][] boards = {{5, 1_000}, {4, 9_000}, {3, 90_000}, {2, 300_000}, {1, 600_000}};
        try (Connection c = Box.connect()) {
            System.out.println();
            System.out.println("목록 = SELECT * FROM posts WHERE board_id = ? ORDER BY created_at DESC LIMIT 20");
            System.out.println("건수 = SELECT COUNT(*) FROM posts WHERE board_id = ?");
            System.out.println();
            System.out.println(Text.l("게시판(행 수)", 16) + Text.l("목록 ms", 20) + Text.l("건수 ms", 22) + "건수의 읽은 행");
            for (long[] b : boards) {
                String list = "SELECT * FROM posts WHERE board_id = " + b[0] + " ORDER BY created_at DESC LIMIT 20";
                String cnt = "SELECT COUNT(*) FROM posts WHERE board_id = " + b[0];
                double[] tl = Q.times(c, list, reps);
                double[] tc = Q.times(c, cnt, reps);
                System.out.println(Text.l(b[0] + " (" + b[1] + ")", 16)
                        + Text.l(Q.ms(tl), 20)
                        + Text.l(Q.ms(tc), 22)
                        + Q.handlerLine(c, cnt));
            }
            String all = "SELECT COUNT(*) FROM posts";
            System.out.println(Text.l("전체 (1000000)", 16)
                    + Text.l("-", 20)
                    + Text.l(Q.ms(Q.times(c, all, reps)), 22)
                    + Q.handlerLine(c, all));
            System.out.println();
            System.out.println("## 상한까지만 세기 — SELECT COUNT(*) FROM (SELECT 1 FROM posts WHERE board_id = 1 LIMIT k) t");
            for (int k : new int[] {1001, 10001}) {
                String cap = "SELECT COUNT(*) FROM (SELECT 1 FROM posts WHERE board_id = 1 LIMIT " + k + ") t";
                System.out.println(Text.l("LIMIT " + k, 16)
                        + Text.l("결과 " + Q.row(c, cap)[0], 12)
                        + Text.l(Q.ms(Q.times(c, cap, reps)), 22)
                        + Q.handlerLine(c, cap));
            }
            System.out.println("(시간은 예열 1회 뒤 " + reps + "회)");
            System.out.println();
            System.out.println("## 계획 (EXPLAIN type | key | rows | Extra)");
            System.out.println("건수, board_id = 1 : "
                    + tail(Q.explain(c, "SELECT COUNT(*) FROM posts WHERE board_id = 1")
                            .get(0)));
            System.out.println("건수, 전체         : " + tail(Q.explain(c, all).get(0)));
            System.out.println("EXPLAIN ANALYZE 건수, board_id = 1 (시간 칸은 지움):");
            Q.analyze(c, "SELECT COUNT(*) FROM posts WHERE board_id = 1").forEach(System.out::println);
            System.out.println("EXPLAIN ANALYZE 건수, 전체:");
            Q.analyze(c, all).forEach(System.out::println);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    static String tail(String explainLine) {
        return explainLine.substring(explainLine.indexOf(" | ") + 3);
    }

    public static void run() {
        run(3);
    }
}
