package com.example.demo.notes.page.sc;

import com.example.demo.notes.page.common.Box;
import com.example.demo.notes.page.common.Q;
import java.sql.Connection;
import java.sql.SQLException;

/**
 * 실험 데이터: posts 100만 행. 시드 없이 산술로만 만들어 언제 만들어도 같은 행이 나온다.
 *
 * - id 1 ~ 1,000,000 (넣는 순서 = id 순서 = 시간 순서)
 * - board_id: (id × 7919) % 1000 으로 나눈다. 1 = 60만, 2 = 30만, 3 = 9만, 4 = 9천, 5 = 1천
 * - created_at: 2026-01-01 00:00:00 부터 1초에 10행씩. 마이크로초는 0이다(같은 초 = 같은 값 = 동률)
 * - 인덱스: PK(id), idx_board_created(board_id, created_at)
 */
public final class DataLab {

    public static final long ROWS = 1_000_000;

    private DataLab() {}

    /** 다른 시나리오가 부른다: 데이터가 없거나 다르면 만든다. */
    public static void ensure() {
        long n;
        try {
            n = Box.longValue("SELECT COUNT(*) FROM posts");
        } catch (IllegalStateException e) {
            n = -1;
        }
        if (n != ROWS || Box.longValue("SELECT MAX(id) FROM posts") != ROWS) {
            System.out.println("(posts 가 없거나 달라서 다시 만든다. 1 ~ 2분 걸린다)");
            build(false);
        }
    }

    public static void run() {
        build(true);
    }

    static void build(boolean print) {
        long t0 = System.nanoTime();
        Box.exec(
                "DROP TABLE IF EXISTS posts",
                "DROP TABLE IF EXISTS seq1k",
                "CREATE TABLE seq1k (n INT PRIMARY KEY)",
                "INSERT INTO seq1k WITH RECURSIVE s(n) AS (SELECT 0 UNION ALL SELECT n + 1 FROM s WHERE n < 999) "
                        + "SELECT n FROM s",
                """
                CREATE TABLE posts (
                  id         BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
                  board_id   INT          NOT NULL,
                  author_id  INT          NOT NULL,
                  title      VARCHAR(100) NOT NULL,
                  content    VARCHAR(500) NOT NULL,
                  created_at DATETIME(6)  NOT NULL,
                  KEY idx_board_created (board_id, created_at)
                )""");
        // 10만 행씩 10번. 한 문장으로 100만 행을 넣으면 언두가 커진다
        for (int chunk = 0; chunk < 10; chunk++) {
            Box.exec("""
                    INSERT INTO posts (id, board_id, author_id, title, content, created_at)
                    SELECT s,
                           CASE WHEN h < 600 THEN 1 WHEN h < 900 THEN 2 WHEN h < 990 THEN 3
                                WHEN h < 999 THEN 4 ELSE 5 END,
                           MOD(s * 31, 5000) + 1,
                           CONCAT('글 ', s),
                           REPEAT('x', 150),
                           TIMESTAMP('2026-01-01') + INTERVAL ((s - 1) DIV 10) SECOND
                    FROM (SELECT a.n * 1000 + b.n + 1 AS s, MOD((a.n * 1000 + b.n + 1) * 7919, 1000) AS h
                          FROM seq1k a CROSS JOIN seq1k b
                          WHERE a.n BETWEEN %d AND %d) x
                    ORDER BY s""".formatted(chunk * 100, chunk * 100 + 99));
        }
        long insertMs = (System.nanoTime() - t0) / 1_000_000;
        Box.exec("ANALYZE TABLE posts");
        if (!print) {
            return;
        }
        System.out.println();
        System.out.println("## posts 만들기");
        System.out.println("만드는 데 걸린 시간: " + insertMs + " ms (CREATE + INSERT … SELECT 10번, 1회)");
        try (Connection c = Box.connect()) {
            System.out.println("행 수: " + Q.row(c, "SELECT COUNT(*) FROM posts")[0]);
            String[] sz = Q.row(
                    c,
                    "SELECT ROUND(data_length / 1048576), ROUND(index_length / 1048576) "
                            + "FROM information_schema.TABLES WHERE table_schema = DATABASE() AND table_name = 'posts'");
            System.out.println("크기(통계 기준, MB): 테이블(클러스터드 인덱스) " + sz[0] + " · 보조 인덱스 " + sz[1]);
            System.out.println();
            System.out.println("게시판별 행 수:");
            for (long b = 1; b <= 5; b++) {
                System.out.println(
                        "  board_id=" + b + "  " + Q.row(c, "SELECT COUNT(*) FROM posts WHERE board_id = " + b)[0]);
            }
            System.out.println();
            String[] t = Q.row(c, "SELECT MIN(created_at), MAX(created_at), COUNT(DISTINCT created_at) FROM posts");
            System.out.println("created_at: " + t[0] + " ~ " + t[1] + ", 서로 다른 값 " + t[2] + "개");
            System.out.println("같은 created_at 을 가진 행 수(전체): "
                    + Q.row(
                                    c,
                                    "SELECT CONCAT(MIN(k), ' ~ ', MAX(k)) FROM "
                                            + "(SELECT COUNT(*) k FROM posts GROUP BY created_at) g")[0]);
            System.out.println("같은 created_at 을 가진 행 수(board_id=1): "
                    + Q.row(
                                    c,
                                    "SELECT CONCAT(MIN(k), ' ~ ', MAX(k), ', 평균 ', ROUND(AVG(k), 1)) FROM "
                                            + "(SELECT COUNT(*) k FROM posts WHERE board_id = 1 GROUP BY created_at) g")[
                            0]);
            System.out.println();
            System.out.println("맨 뒤(가장 최근) 5행:");
            try (var rs = c.createStatement()
                    .executeQuery("SELECT id, board_id, title, created_at FROM posts ORDER BY id DESC LIMIT 5")) {
                while (rs.next()) {
                    System.out.println("  " + rs.getLong(1) + " | board " + rs.getInt(2) + " | " + rs.getString(3)
                            + " | " + rs.getString(4));
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }
}
