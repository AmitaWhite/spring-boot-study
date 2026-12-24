package com.example.demo.notes.page.sc;

import java.sql.Connection;
import java.sql.SQLException;

import com.example.demo.notes.page.common.Box;
import com.example.demo.notes.page.common.Q;
import com.example.demo.notes.page.common.Text;

/**
 * 4절: 지연 조인(deferred join). 건너뛰기는 id 만 담긴 인덱스에서 하고, 행 전체는 남은 20개만 읽는다.
 */
public final class DeferredLab {

    private DeferredLab() {
    }

    public static String board(long n) {
        return "SELECT p.* FROM posts p JOIN (SELECT id FROM posts WHERE board_id = 1 "
                + "ORDER BY created_at DESC LIMIT 20 OFFSET " + n + ") t ON t.id = p.id "
                + "ORDER BY p.created_at DESC, p.id DESC";
    }

    public static String byId(long n) {
        return "SELECT p.* FROM posts p JOIN (SELECT id FROM posts ORDER BY id LIMIT 20 OFFSET " + n
                + ") t ON t.id = p.id ORDER BY p.id";
    }

    public static void run(int reps) {
        try (Connection c = Box.connect()) {
            System.out.println();
            System.out.println("## (1) 보조 인덱스 순서 — 3절 (2)를 지연 조인으로");
            System.out.println(Text.wrap(board(0).replace("OFFSET 0", "OFFSET n"), 78, "  "));
            System.out.println(Text.l("n", 8) + Text.l("ms (예열 뒤 " + reps + "회)", 22) + Text.l("3절과 같나", 12)
                    + "읽은 행(Handler_read_*)");
            for (long n : OffsetLab.N_BOARD) {
                String sql = board(n);
                double[] t = Q.times(c, sql, reps);
                boolean same = Q.ids(c, sql).equals(Q.ids(c, OffsetLab.byBoard(n)));
                System.out.println(Text.l(n, 8) + Text.l(Q.ms(t), 22) + Text.l(same ? "같다" : "다르다", 12)
                        + Q.handlerLine(c, sql));
            }
            System.out.println("계획(n=100000, EXPLAIN table | type | key | rows | Extra):");
            Q.explain(c, board(100_000)).forEach(e -> System.out.println("  " + e));
            System.out.println("EXPLAIN ANALYZE(n=100000, 시간 칸은 지움):");
            Q.analyze(c, board(100_000)).forEach(System.out::println);

            System.out.println();
            System.out.println("## (2) PK 순서 — 3절 (1)을 지연 조인으로");
            System.out.println(Text.wrap(byId(0).replace("OFFSET 0", "OFFSET n"), 78, "  "));
            System.out.println(Text.l("n", 8) + Text.l("ms (예열 뒤 " + reps + "회)", 22) + Text.l("3절과 같나", 12)
                    + "읽은 행(Handler_read_*)");
            for (long n : OffsetLab.N_ALL) {
                String sql = byId(n);
                double[] t = Q.times(c, sql, reps);
                boolean same = Q.ids(c, sql).equals(Q.ids(c, OffsetLab.byId(n)));
                System.out.println(Text.l(n, 8) + Text.l(Q.ms(t), 22) + Text.l(same ? "같다" : "다르다", 12)
                        + Q.handlerLine(c, sql));
            }
            System.out.println("계획(n=100000):");
            Q.explain(c, byId(100_000)).forEach(e -> System.out.println("  " + e));
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }
}
