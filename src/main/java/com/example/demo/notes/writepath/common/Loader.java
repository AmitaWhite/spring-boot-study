package com.example.demo.notes.writepath.common;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.Random;

/**
 * 표 하나를 만들고 행을 넣는다.
 *
 * 행: id(PK, 종류별) · user_id BIGINT(무작위) · created_at DATETIME(6) · payload VARCHAR(100)(무작위 100자)
 * 보조 인덱스: (user_id) — 고를 수 있다
 *
 * 1,000행을 한 문장(rewriteBatchedStatements)으로 보내고 바로 커밋한다.
 */
public final class Loader {

    public static final int BATCH = 1000;
    static final char[] ALNUM = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789".toCharArray();

    private Loader() {
    }

    /** secondary = true 면 보조 인덱스 (user_id) 를 함께 만든다. */
    public static void createTable(Connection c, String table, Ids kind, boolean secondary) throws SQLException {
        try (Statement st = c.createStatement()) {
            st.execute("DROP TABLE IF EXISTS " + table);
            st.execute("CREATE TABLE " + table + " (id " + kind.sqlType + " NOT NULL PRIMARY KEY,"
                    + " user_id BIGINT NOT NULL, created_at DATETIME(6) NOT NULL, payload VARCHAR(100) NOT NULL"
                    + (secondary ? ", KEY ix_user (user_id)" : "") + ") ENGINE=InnoDB");
        }
    }

    /** 행 묶음 하나를 넣고 커밋한다 (autocommit 끈 커넥션). */
    public static void insertBatch(Connection c, String table, Ids kind, Ids.Gen gen, int n) throws SQLException {
        String sql = kind == Ids.AI
                ? "INSERT INTO " + table + " (user_id, created_at, payload) VALUES (?, ?, ?)"
                : "INSERT INTO " + table + " (id, user_id, created_at, payload) VALUES (?, ?, ?, ?)";
        Random r = gen.rnd();
        Timestamp now = new Timestamp(System.currentTimeMillis());
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < n; i++) {
                int k = 1;
                if (kind != Ids.AI) {
                    ps.setObject(k++, gen.next());
                }
                ps.setLong(k++, r.nextLong() & Long.MAX_VALUE);
                ps.setTimestamp(k++, now);
                ps.setString(k, payload(r));
                ps.addBatch();
            }
            ps.executeBatch();
        }
        c.commit();
    }

    static String payload(Random r) {
        char[] s = new char[100];
        for (int i = 0; i < s.length; i++) {
            s[i] = ALNUM[r.nextInt(ALNUM.length)];
        }
        return new String(s);
    }
}
