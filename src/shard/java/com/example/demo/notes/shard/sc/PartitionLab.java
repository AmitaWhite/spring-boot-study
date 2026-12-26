package com.example.demo.notes.shard.sc;

import com.example.demo.notes.shard.common.Db;
import com.example.demo.notes.shard.common.Gen;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;

/** 2절 — 샤딩 전에: 한 서버 안의 파티셔닝. 샤드 0 한 대만 쓴다. */
public final class PartitionLab {

    static final int PER_MONTH = 50_000;

    private PartitionLab() {}

    public static void run(int reps) throws SQLException {
        try (Connection c = Db.connect(0);
                Statement s = c.createStatement()) {
            s.execute("DROP TABLE IF EXISTS orders_p");
            System.out.println("## 2-1 PK 에 파티션 키(created_at)가 없으면");
            try {
                s.execute(ddl("PRIMARY KEY (id)"));
                System.out.println("  만들어졌다");
            } catch (SQLException e) {
                System.out.println("  " + e.getErrorCode() + " " + wrap(e.getMessage()));
            }
            s.execute(ddl("PRIMARY KEY (id, created_at)"));
            System.out.println("  PRIMARY KEY (id, created_at) 로 바꾸면 → 만들어졌다");
            System.out.println();

            long t0 = System.nanoTime();
            fill(c);
            System.out.printf(
                    "## 2-2 orders_p — 2026년 1 ~ 12월, 달마다 %,d행 = %,d행 (넣는 데 %.1f초)%n",
                    PER_MONTH, 12L * PER_MONTH, (System.nanoTime() - t0) / 1e9);
            explain(s, "created_at >= '2026-03-01' AND created_at < '2026-04-01'");
            explain(s, "created_at >= '2026-03-15' AND created_at < '2026-05-10'");
            explain(s, "YEAR(created_at) = 2026 AND MONTH(created_at) = 3");
            explain(s, "user_id = 42");
            System.out.println();

            System.out.println("## 2-3 한 달 치(" + String.format("%,d", PER_MONTH) + "행) 지우기 — DELETE vs DROP PARTITION");
            System.out.println("  (지운 행 = 서버가 센 Innodb_rows_deleted 의 차이)");
            System.out.println("  회차  DELETE 한 달    ms   지운 행   DROP PARTITION 다른 달    ms   지운 행");
            for (int rep = 1; rep <= reps; rep++) {
                int del = 2 * rep - 1;
                int drop = 2 * rep;
                String from = String.format("2026-%02d-01", del);
                String to = del == 12 ? "2027-01-01" : String.format("2026-%02d-01", del + 1);
                long d0 = deleted(c);
                long a = System.nanoTime();
                int n = s.executeUpdate(
                        "DELETE FROM orders_p WHERE created_at >= '" + from + "' AND created_at < '" + to + "'");
                double delMs = Db.ms(System.nanoTime() - a);
                long d1 = deleted(c);
                long before = Db.num(c, "SELECT COUNT(*) FROM orders_p");
                long b = System.nanoTime();
                s.execute(String.format("ALTER TABLE orders_p DROP PARTITION p2026%02d", drop));
                double dropMs = Db.ms(System.nanoTime() - b);
                long d2 = deleted(c);
                long after = Db.num(c, "SELECT COUNT(*) FROM orders_p");
                System.out.printf(
                        "  %4d  %2d월 %,d행 %5.0f %9s   %2d월 %,d행 %13.1f %9s%n",
                        rep,
                        del,
                        n,
                        delMs,
                        String.format("%,d", d1 - d0),
                        drop,
                        before - after,
                        dropMs,
                        String.format("%,d", d2 - d1));
            }
            System.out.printf("  남은 행: %,d%n%n", Db.num(c, "SELECT COUNT(*) FROM orders_p"));
            s.execute("DROP TABLE orders_p");
        }
    }

    static long deleted(Connection c) throws SQLException {
        return Db.num(
                c,
                "SELECT VARIABLE_VALUE FROM performance_schema.global_status"
                        + " WHERE VARIABLE_NAME = 'Innodb_rows_deleted'");
    }

    static String ddl(String pk) {
        StringBuilder b = new StringBuilder("CREATE TABLE orders_p (id BIGINT NOT NULL, user_id INT NOT NULL,"
                + " amount INT NOT NULL, created_at DATETIME(6) NOT NULL, " + pk + ", KEY idx_user (user_id))"
                + " PARTITION BY RANGE COLUMNS (created_at) (");
        for (int m = 1; m <= 12; m++) {
            String next = m == 12 ? "2027-01-01" : String.format("2026-%02d-01", m + 1);
            b.append(String.format("PARTITION p2026%02d VALUES LESS THAN ('%s'), ", m, next));
        }
        return b.append("PARTITION pmax VALUES LESS THAN (MAXVALUE))").toString();
    }

    static void fill(Connection c) throws SQLException {
        c.setAutoCommit(false);
        try (PreparedStatement ps =
                c.prepareStatement("INSERT INTO orders_p (id, user_id, amount, created_at) VALUES (?, ?, ?, ?)")) {
            long id = 0;
            for (int m = 1; m <= 12; m++) {
                LocalDateTime start = LocalDateTime.of(2026, m, 1, 0, 0);
                long secs =
                        java.time.Duration.between(start, start.plusMonths(1)).getSeconds();
                for (int k = 0; k < PER_MONTH; k++) {
                    id++;
                    ps.setLong(1, id);
                    ps.setInt(2, Gen.userOf(id));
                    ps.setInt(3, Gen.amountOf(id));
                    ps.setTimestamp(4, Timestamp.valueOf(start.plusSeconds(secs * k / PER_MONTH)));
                    ps.addBatch();
                    if (id % 5000 == 0) {
                        ps.executeBatch();
                        c.commit();
                    }
                }
            }
            ps.executeBatch();
            c.commit();
        } finally {
            c.setAutoCommit(true);
        }
    }

    static void explain(Statement s, String where) throws SQLException {
        List<String[]> r = Db.rows(s.getConnection(), "EXPLAIN SELECT COUNT(*) FROM orders_p WHERE " + where);
        String parts = r.get(0)[3];
        String[] p = parts == null ? new String[0] : parts.split(",");
        String shown = p.length <= 3 ? parts : p.length + "개 전부 (" + p[0] + " … " + p[p.length - 1] + ")";
        System.out.println("  WHERE " + where);
        System.out.println("    → partitions: " + shown);
    }

    static String wrap(String msg) {
        return msg.replace(" in the table's", "\n      in the table's").replace(" (prefixed", "\n      (prefixed");
    }
}
