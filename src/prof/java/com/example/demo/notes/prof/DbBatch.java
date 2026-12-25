package com.example.demo.notes.prof;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashMap;
import java.util.Map;
import java.util.StringJoiner;

/**
 * 4절 — 기다리느라 느린 배치.
 * 주문 2만 건마다 고객 이름이 필요하다.
 * 느린 판: 주문마다 SELECT 한 번 (N+1).
 * 고친 판: 고객 id 1,000개씩 IN (...)으로 한 번에.
 * DB는 prof-lab-mysql(127.0.0.1:3313, docs/notes/profiling/docker-compose.yml).
 */
class DbBatch {

    // 접속은 Connector/J 기본값(sslMode=PREFERRED)이라 TLS로 암호화된다.
    // -Dprof.nossl=true 면 sslMode=DISABLED (4-5절 대조)
    static final String URL = "jdbc:mysql://127.0.0.1:"
            + System.getProperty("prof.port", "3313") + "/prof"
            + (Boolean.getBoolean("prof.nossl") ? "?sslMode=DISABLED" : "");
    static final int ORDERS = 20_000;
    static final int CUSTOMERS = 5_000;
    static final int CHUNK = 1_000;

    static int customerOf(int order) {
        return 1 + (int) ((order * 2654435761L) % CUSTOMERS);
    }

    static Connection connect() throws SQLException {
        return DriverManager.getConnection(URL, "root", "prof");
    }

    static void prepare(Connection c) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute("CREATE TABLE IF NOT EXISTS customer (" + "id INT PRIMARY KEY, name VARCHAR(40) NOT NULL)");
            try (ResultSet rs = s.executeQuery("SELECT COUNT(*) FROM customer")) {
                rs.next();
                if (rs.getInt(1) == CUSTOMERS) return;
            }
            s.execute("TRUNCATE customer");
        }
        c.setAutoCommit(false);
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO customer VALUES (?, ?)")) {
            for (int i = 1; i <= CUSTOMERS; i++) {
                ps.setInt(1, i);
                ps.setString(2, "고객-" + i);
                ps.addBatch();
            }
            ps.executeBatch();
        }
        c.commit();
        c.setAutoCommit(true);
    }

    static long slow(Connection c) {
        long h = 0;
        try (PreparedStatement ps = c.prepareStatement("SELECT name FROM customer WHERE id = ?")) {
            for (int o = 0; o < ORDERS; o++) {
                ps.setInt(1, customerOf(o));
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    h = h * 31 + rs.getString(1).hashCode();
                }
            }
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
        return h;
    }

    static long fast(Connection c) {
        long h = 0;
        try {
            for (int from = 0; from < ORDERS; from += CHUNK) {
                int to = Math.min(ORDERS, from + CHUNK);
                Map<Integer, String> names = new HashMap<>();
                StringJoiner q = new StringJoiner(",", "SELECT id, name FROM customer WHERE id IN (", ")");
                for (int o = from; o < to; o++) q.add("?");
                try (PreparedStatement ps = c.prepareStatement(q.toString())) {
                    for (int o = from; o < to; o++) ps.setInt(o - from + 1, customerOf(o));
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) names.put(rs.getInt(1), rs.getString(2));
                    }
                }
                for (int o = from; o < to; o++)
                    h = h * 31 + names.get(customerOf(o)).hashCode();
            }
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
        return h;
    }

    static void run(String variant) {
        try (Connection c = connect()) {
            prepare(c);
            int rounds = Recorder.rounds(3, 2, 2); // 프로파일할 땐 2라운드 예열 뒤 2라운드만 기록
            System.out.printf(
                    "## 4절 · 주문 %,d건에 고객 이름 붙이기 (고객 %,d명), %d라운드%s%n",
                    ORDERS, CUSTOMERS, rounds, Boolean.getBoolean("prof.nossl") ? " · TLS 끔" : "");
            ProfLab.header();
            for (int round = 1; round <= rounds; round++) {
                Recorder.round(round, 2);
                if (!variant.equals("fast")) ProfLab.row("느린 판 " + round, ProfLab.measure(() -> slow(c)));
                if (!variant.equals("slow")) ProfLab.row("고친 판 " + round, ProfLab.measure(() -> fast(c)));
            }
            Recorder.stop();
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
    }
}
