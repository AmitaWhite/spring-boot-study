package com.example.demo.notes.dt.sc;

import com.example.demo.notes.dt.common.Box;
import com.example.demo.notes.dt.common.Reps;
import com.example.demo.notes.dt.common.Text;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * 5절: "오늘 주문"의 경계.
 *
 * 서울 기준 주문 다섯 건(어제 둘, 오늘 새벽 · 아침 셋)을 DATETIME 열 둘에 심는다.
 *   orders_utc: UTC 벽시계로 저장(앱이 UTC 로 바꿔 넣은 경우)
 *   orders_kst: 서울 벽시계로 저장
 * "지금"은 둘: 서울 08:30 과 13:00. SQL 쪽은 SET timestamp, 자바 쪽은 Clock.fixed 로 묶는다.
 * 세는 법 다섯: WHERE created_at >= (시작) 의 "시작"만 다르다.
 */
public final class TodayLab {

    static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("MM-dd HH:mm");

    /** 서울 시각으로 적은 주문 */
    static final List<LocalDateTime> ORDERS = List.of(
            LocalDateTime.of(2026, 12, 23, 8, 0),
            LocalDateTime.of(2026, 12, 23, 20, 0),
            LocalDateTime.of(2026, 12, 24, 0, 10),
            LocalDateTime.of(2026, 12, 24, 3, 0),
            LocalDateTime.of(2026, 12, 24, 8, 0));

    static final List<LocalDateTime> NOWS =
            List.of(LocalDateTime.of(2026, 12, 24, 8, 30), LocalDateTime.of(2026, 12, 24, 13, 0));

    private TodayLab() {}

    public static void run(int reps) {
        System.out.println();
        System.out.println("주문 (서울 시각 → orders_kst 에 적힌 값 · orders_utc 에 적힌 값)");
        for (int i = 0; i < ORDERS.size(); i++) {
            LocalDateTime k = ORDERS.get(i);
            System.out.println("   #" + (i + 1) + "  서울 " + k.format(HM) + "  →  kst " + k.format(HM) + " · utc "
                    + utc(k).format(HM));
        }
        System.out.println("서울 12-24 의 \"오늘 주문\"은 #3 · #4 · #5 의 3건이다");
        Reps.run(reps, out -> {
            try (Connection c = Box.connect()) {
                body(c, out);
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        });
    }

    static LocalDateTime utc(LocalDateTime seoul) {
        return seoul.atZone(SEOUL).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
    }

    static void body(Connection c, List<String> out) throws SQLException {
        try (Statement s = c.createStatement()) {
            for (String t : List.of("orders_kst", "orders_utc")) {
                s.execute("DROP TABLE IF EXISTS " + t);
                s.execute("CREATE TABLE " + t + " (id INT PRIMARY KEY, created_at DATETIME NOT NULL)");
            }
        }
        try (PreparedStatement k = c.prepareStatement("INSERT INTO orders_kst VALUES (?, ?)");
                PreparedStatement u = c.prepareStatement("INSERT INTO orders_utc VALUES (?, ?)")) {
            for (int i = 0; i < ORDERS.size(); i++) {
                k.setInt(1, i + 1);
                k.setObject(2, ORDERS.get(i));
                k.executeUpdate();
                u.setInt(1, i + 1);
                u.setObject(2, utc(ORDERS.get(i)));
                u.executeUpdate();
            }
        }
        for (LocalDateTime nowSeoul : NOWS) {
            Instant now = nowSeoul.atZone(SEOUL).toInstant();
            out.add("");
            out.add("## 지금 = 서울 " + nowSeoul.format(HM) + " (UTC "
                    + LocalDateTime.ofInstant(now, ZoneOffset.UTC).format(HM) + ")");
            out.add("   " + Text.l("시작을 정하는 법", 34) + Text.l("시작", 13) + Text.l("orders_kst", 16) + "orders_utc");
            // SQL: 세션 시간대 둘
            for (String tz : List.of("+00:00", "+09:00")) {
                String[] k = countSql(c, "orders_kst", tz, now);
                String[] u = countSql(c, "orders_utc", tz, now);
                out.add(row("SQL CURDATE() · 세션 " + tz, k[0], k[1], u[1]));
            }
            // 자바: LocalDate.now(clock).atStartOfDay()
            for (ZoneId z : List.of(SEOUL, ZoneOffset.UTC)) {
                LocalDateTime start = LocalDate.now(Clock.fixed(now, z)).atStartOfDay();
                out.add(row(
                        "자바 LocalDate.now() · JVM " + (z == SEOUL ? "서울" : "UTC"),
                        start.format(HM),
                        countJava(c, "orders_kst", start),
                        countJava(c, "orders_utc", start)));
            }
            // 자바: 서울 자정을 순간으로 잡고 UTC 벽시계로 바꾼다 (UTC 로 저장한 표에 맞는 경계)
            LocalDateTime seoulMidnightInUtc = LocalDate.now(Clock.fixed(now, SEOUL))
                    .atStartOfDay(SEOUL)
                    .withZoneSameInstant(ZoneOffset.UTC)
                    .toLocalDateTime();
            out.add(row(
                    "자바 서울 자정 → UTC 벽시계",
                    seoulMidnightInUtc.format(HM),
                    countJava(c, "orders_kst", seoulMidnightInUtc),
                    countJava(c, "orders_utc", seoulMidnightInUtc)));
        }
    }

    static String row(String how, String start, String kst, String utc) {
        return "   " + Text.l(how, 34) + Text.l(start, 13) + Text.l(kst, 16) + utc;
    }

    /** SQL 의 CURDATE() 를 시작으로. 세션 시간대와 "지금"을 묶는다 */
    static String[] countSql(Connection c, String table, String tz, Instant now) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute("SET time_zone = '" + tz + "'");
            s.execute("SET timestamp = " + now.getEpochSecond());
            String day;
            try (ResultSet rs = s.executeQuery("SELECT CAST(CURDATE() AS CHAR)")) {
                rs.next();
                day = rs.getString(1).substring(5) + " 00:00";
            }
            List<Integer> ids =
                    ids(s.executeQuery("SELECT id FROM " + table + " WHERE created_at >= CURDATE() ORDER BY id"));
            s.execute("SET timestamp = DEFAULT");
            s.execute("SET time_zone = DEFAULT");
            return new String[] {day, fmt(ids)};
        }
    }

    static String countJava(Connection c, String table, LocalDateTime start) throws SQLException {
        try (PreparedStatement ps =
                c.prepareStatement("SELECT id FROM " + table + " WHERE created_at >= ? ORDER BY id")) {
            ps.setObject(1, start);
            return fmt(ids(ps.executeQuery()));
        }
    }

    static List<Integer> ids(ResultSet rs) throws SQLException {
        List<Integer> out = new ArrayList<>();
        try (rs) {
            while (rs.next()) {
                out.add(rs.getInt(1));
            }
        }
        return out;
    }

    static String fmt(List<Integer> ids) {
        StringBuilder sb = new StringBuilder(ids.size() + "건");
        if (!ids.isEmpty()) {
            sb.append(' ');
            for (int i = 0; i < ids.size(); i++) {
                sb.append(i == 0 ? "#" : ",").append(ids.get(i));
            }
        }
        return sb.toString();
    }
}
