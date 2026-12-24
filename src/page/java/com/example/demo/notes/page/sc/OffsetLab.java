package com.example.demo.notes.page.sc;

import java.sql.Connection;
import java.sql.SQLException;

import com.example.demo.notes.page.common.Box;
import com.example.demo.notes.page.common.Q;
import com.example.demo.notes.page.common.Text;

/**
 * 3절: 뒤 페이지가 느린 이유 — LIMIT 20 OFFSET n 에서 n 을 키운다.
 * (1) 클러스터드 인덱스(PK) 순서, (2) 보조 인덱스 (board_id, created_at) 순서.
 */
public final class OffsetLab {

    static final long[] N_ALL = {0, 10_000, 100_000, 500_000, 990_000};
    static final long[] N_BOARD = {0, 10_000, 100_000, 300_000, 500_000, 590_000};

    private OffsetLab() {
    }

    public static String byId(long n) {
        return "SELECT * FROM posts ORDER BY id LIMIT 20 OFFSET " + n;
    }

    public static String byBoard(long n) {
        return "SELECT * FROM posts WHERE board_id = 1 ORDER BY created_at DESC LIMIT 20 OFFSET " + n;
    }

    public static void run(int reps) {
        try (Connection c = Box.connect()) {
            System.out.println();
            System.out.println("## (1) " + byId(0).replace(" 0", " n"));
            table(c, N_ALL, reps, true);
            System.out.println();
            System.out.println("## (2) " + byBoard(0).replace("OFFSET 0", "OFFSET n"));
            table(c, N_BOARD, reps, false);

            System.out.println();
            System.out.println("## (3) EXPLAIN ANALYZE, n = 100000 (시간 칸은 지움)");
            System.out.println("-- (1)");
            Q.analyze(c, byId(100_000)).forEach(System.out::println);
            System.out.println("-- (2)");
            Q.analyze(c, byBoard(100_000)).forEach(System.out::println);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    static void table(Connection c, long[] ns, int reps, boolean all) {
        System.out.println(Text.l("n", 8) + Text.l("ms (예열 뒤 " + reps + "회)", 24) + "읽은 행(Handler_read_*)");
        for (long n : ns) {
            String sql = all ? byId(n) : byBoard(n);
            double[] t = Q.times(c, sql, reps);
            System.out.println(Text.l(n, 8) + Text.l(Q.ms(t), 24) + Q.handlerLine(c, sql));
        }
        System.out.println("계획(EXPLAIN type | key | Extra):");
        for (long n : ns) {
            String sql = all ? byId(n) : byBoard(n);
            for (String e : Q.explain(c, sql)) {
                String[] f = e.split(" \\| ");
                System.out.println("  n=" + Text.l(n, 7) + f[1] + " | " + f[2] + " | " + f[4]);
            }
        }
    }
}
