package com.example.demo.notes.dt.sc;

import com.example.demo.notes.dt.common.Box;
import com.example.demo.notes.dt.common.Text;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * 6절: 소수 초(fractional seconds). 반올림 · TIME_TRUNCATE_FRACTIONAL · 자바 now() 의 자릿수 · 왕복 equals.
 */
public final class FracLab {

    static final int N = 1000;

    private FracLab() {}

    public static void run(int reps) {
        try {
            literals();
            jdbcRound();
            for (int r = 1; r <= reps; r++) {
                digits(r);
            }
            for (int r = 1; r <= reps; r++) {
                roundTrip(r);
            }
            nanosCase();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    // (1) · (2) SQL 리터럴을 정밀도 0 열에
    static void literals() throws SQLException {
        System.out.println();
        System.out.println("## (1) 정밀도 0 열에 소수 초가 붙은 리터럴을 넣으면");
        try (Connection c = Box.connect();
                Statement s = c.createStatement()) {
            String mode = one(s, "SELECT @@session.sql_mode");
            for (String m : List.of(mode, mode + ",TIME_TRUNCATE_FRACTIONAL")) {
                s.execute("SET sql_mode = '" + m + "'");
                System.out.println(
                        m.contains("TRUNCATE") ? "sql_mode 에 TIME_TRUNCATE_FRACTIONAL 을 더하면" : "sql_mode 기본값");
                System.out.println("   " + Text.l("넣은 리터럴", 26) + Text.l("DATETIME", 21) + "TIMESTAMP");
                s.execute("DROP TABLE IF EXISTS fr");
                s.execute("CREATE TABLE fr (v VARCHAR(30), dt DATETIME, ts TIMESTAMP NULL)");
                s.execute("SET time_zone = '+00:00'");
                for (String v : List.of("2026-12-31 23:59:59.4", "2026-12-31 23:59:59.5", "2026-12-31 23:59:59.6")) {
                    s.execute("INSERT INTO fr VALUES ('" + v + "', '" + v + "', '" + v + "')");
                }
                try (ResultSet rs = s.executeQuery("SELECT v, CAST(dt AS CHAR), CAST(ts AS CHAR) FROM fr")) {
                    while (rs.next()) {
                        System.out.println("   " + Text.l("'" + rs.getString(1) + "'", 26) + Text.l(rs.getString(2), 21)
                                + rs.getString(3));
                    }
                }
            }
        }
    }

    // (3) JDBC 로 LocalDateTime 23:59:59.6 → 서버가 받은 리터럴과 남은 값
    static void jdbcRound() throws SQLException {
        System.out.println();
        System.out.println("## (2) 자바 LocalDateTime 23:59:59.600 을 setObject 로 DATETIME 에");
        Box.exec("DROP TABLE IF EXISTS fr2", "CREATE TABLE fr2 (id INT PRIMARY KEY, created_at DATETIME)");
        LocalDateTime v = LocalDateTime.of(2026, 12, 31, 23, 59, 59, 600_000_000);
        try (Connection c = Box.connect()) {
            Box.logOn();
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO fr2 VALUES (1, ?)")) {
                ps.setObject(1, v);
                ps.executeUpdate();
            }
            Box.logOff();
            for (String line : Box.logged("INSERT INTO fr2")) {
                System.out.println("   서버가 받은 문장: " + line);
            }
            try (Statement s = c.createStatement()) {
                System.out.println("   남은 값: " + one(s, "SELECT CAST(created_at AS CHAR) FROM fr2"));
                System.out.println("   WHERE created_at < '2027-01-01' 로 12-31 주문을 세면: "
                        + one(s, "SELECT COUNT(*) FROM fr2 WHERE created_at < '2027-01-01'") + "건");
            }
        }
    }

    // (4) 이 맥 · 이 JDK 의 Instant.now() 자릿수
    static void digits(int r) {
        if (r == 1) {
            System.out.println();
            System.out.println("## (3) Instant.now() 의 소수 자릿수 — 10만 번 부르기");
            System.out.println("   " + Text.l("회", 4) + Text.l("마이크로 아래(ns)가 0 아님", 30) + "예");
        }
        int sub = 0;
        List<Instant> sample = new ArrayList<>();
        for (int i = 0; i < 100_000; i++) {
            Instant t = Instant.now();
            if (t.getNano() % 1000 != 0) {
                sub++;
            }
            if (i % 33_333 == 0) {
                sample.add(t);
            }
        }
        StringBuilder ex = new StringBuilder();
        for (Instant t : sample) {
            ex.append(ex.isEmpty() ? "" : " ").append(String.format(".%09d", t.getNano()));
        }
        System.out.println("   " + Text.l(r, 4) + Text.l(sub + " / 100000", 30) + ex);
    }

    // (5) LocalDateTime.now() → DATETIME(0 · 3 · 6) → 다시 읽어 equals
    static void roundTrip(int r) throws SQLException {
        if (r == 1) {
            System.out.println();
            System.out.println("## (4) LocalDateTime.now() 를 넣고 다시 읽어 equals — " + N + "개씩");
            System.out.println(
                    "   " + Text.l("회", 4) + Text.l("DATETIME", 14) + Text.l("DATETIME(3)", 14) + "DATETIME(6)");
        }
        Box.exec(
                "DROP TABLE IF EXISTS rt",
                "CREATE TABLE rt (id INT PRIMARY KEY, d0 DATETIME, d3 DATETIME(3), " + "d6 DATETIME(6))");
        List<LocalDateTime> made = new ArrayList<>();
        try (Connection c = Box.connect()) {
            c.setAutoCommit(false);
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO rt VALUES (?, ?, ?, ?)")) {
                for (int i = 0; i < N; i++) {
                    LocalDateTime now = LocalDateTime.now();
                    made.add(now);
                    ps.setInt(1, i);
                    ps.setObject(2, now);
                    ps.setObject(3, now);
                    ps.setObject(4, now);
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            c.commit();
            int[] eq = new int[3];
            try (Statement s = c.createStatement();
                    ResultSet rs = s.executeQuery("SELECT id, d0, d3, d6 FROM rt ORDER BY id")) {
                while (rs.next()) {
                    LocalDateTime m = made.get(rs.getInt(1));
                    for (int k = 0; k < 3; k++) {
                        if (m.equals(rs.getObject(k + 2, LocalDateTime.class))) {
                            eq[k]++;
                        }
                    }
                }
            }
            System.out.println("   " + Text.l(r, 4) + Text.l(eq[0] + " / " + N, 14) + Text.l(eq[1] + " / " + N, 14)
                    + eq[2] + " / " + N);
        }
    }

    // (6) 나노초 자릿수가 있는 값(리눅스의 now() 처럼)을 DATETIME(6) 에
    static void nanosCase() throws SQLException {
        System.out.println();
        System.out.println("## (5) 나노초까지 있는 값을 DATETIME(6) 에 (리눅스 JDK 의 now() 를 흉내)");
        Box.exec("DROP TABLE IF EXISTS rt9", "CREATE TABLE rt9 (id INT PRIMARY KEY, d6 DATETIME(6))");
        LocalDateTime v = LocalDateTime.of(2026, 12, 24, 10, 0, 0, 123_456_789);
        try (Connection c = Box.connect()) {
            Box.logOn();
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO rt9 VALUES (?, ?)")) {
                ps.setInt(1, 1);
                ps.setObject(2, v);
                ps.executeUpdate();
                ps.setInt(1, 2);
                ps.setObject(2, v.truncatedTo(ChronoUnit.MICROS));
                ps.executeUpdate();
            }
            Box.logOff();
            for (String line : Box.logged("INSERT INTO rt9")) {
                System.out.println("   서버가 받은 문장: " + line);
            }
            try (Statement s = c.createStatement();
                    ResultSet rs = s.executeQuery("SELECT id, d6 FROM rt9 ORDER BY id")) {
                while (rs.next()) {
                    LocalDateTime sent = rs.getInt(1) == 1 ? v : v.truncatedTo(ChronoUnit.MICROS);
                    LocalDateTime back = rs.getObject(2, LocalDateTime.class);
                    System.out.println("   " + (rs.getInt(1) == 1 ? "그대로 넣음" : "truncatedTo(MICROS) 뒤에 넣음"));
                    System.out.println("      넣은 값 " + sent);
                    System.out.println("      읽은 값 " + back);
                    System.out.println("      equals " + sent.equals(back));
                }
            }
        }
    }

    static String one(Statement s, String sql) throws SQLException {
        try (ResultSet rs = s.executeQuery(sql)) {
            return rs.next() ? rs.getString(1) : null;
        }
    }
}
