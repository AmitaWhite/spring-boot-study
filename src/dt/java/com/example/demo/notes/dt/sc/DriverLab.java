package com.example.demo.notes.dt.sc;

import com.example.demo.notes.dt.common.Box;
import com.example.demo.notes.dt.common.Reps;
import com.example.demo.notes.dt.common.Text;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;

/**
 * 4-1절: 드라이버 기본 설정에서 자바 타입 다섯이 어떤 SQL 리터럴이 되나.
 *
 * JVM 기본 시간대는 Asia/Seoul 로 못 박는다(TimeZone.setDefault, 연결 전에). 서버는 컨테이너 기본값(UTC)이다.
 * 같은 순간 X = 2026-12-24 01:00:00 UTC (= 서울 10:00)를 타입 다섯으로 만들어 DATETIME · TIMESTAMP 두 열에 넣는다.
 * LocalDateTime 은 순간이 아니므로 "서울 벽시계 10:00"으로 만든다.
 */
public final class DriverLab {

    static final Instant X = Instant.parse("2026-12-24T01:00:00Z");
    static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private DriverLab() {}

    /** 넣을 값: 이름 → 객체 */
    static Map<String, Object> values() {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("LocalDateTime", LocalDateTime.ofInstant(X, SEOUL));
        v.put("Instant", X);
        v.put("OffsetDateTime", X.atOffset(ZoneOffset.ofHours(9)));
        v.put("ZonedDateTime", X.atZone(SEOUL));
        v.put("Timestamp", Timestamp.from(X));
        return v;
    }

    public static void run(int reps) {
        TimeZone.setDefault(TimeZone.getTimeZone(SEOUL));
        System.out.println("# 이 시나리오의 JVM 기본 시간대: " + TimeZone.getDefault().getID() + " (TimeZone.setDefault)");
        System.out.println("# 접속 문자열: 드라이버 설정 없음");
        System.out.println("# 넣는 순간 X = " + X + " (서울 2026-12-24 10:00)");
        Reps.run(reps, out -> {
            try {
                body(out);
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        });
    }

    static void body(List<String> out) throws SQLException {
        Box.exec(
                "DROP TABLE IF EXISTS drv",
                "CREATE TABLE drv (id INT PRIMARY KEY AUTO_INCREMENT, "
                        + "kind VARCHAR(20), dt DATETIME NULL, ts TIMESTAMP NULL)");
        Map<String, Object> vals = values();
        try (Connection c = Box.connect()) {
            out.add("");
            out.add("## (0) 이 연결의 세션 time_zone: " + str(c, "SELECT @@session.time_zone"));
            Box.logOn();
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO drv (kind, dt, ts) VALUES (?, ?, ?)")) {
                for (var e : vals.entrySet()) {
                    ps.setString(1, e.getKey());
                    ps.setObject(2, e.getValue());
                    ps.setObject(3, e.getValue());
                    ps.executeUpdate();
                }
            }
            Box.logOff();
            out.add("");
            out.add("## (1) setObject(값) → 서버가 받은 문장의 VALUES (general log)");
            for (String line : Box.logged("INSERT INTO drv")) {
                out.add("   " + line.substring(line.indexOf("VALUES") + 7));
            }

            out.add("");
            out.add("## (2) 서버에 남은 값 — 다른 연결에서 time_zone='+00:00' 으로, 문자열로 읽음");
            out.add("   " + Text.l("넣은 타입", 16) + Text.l("DATETIME", 21) + Text.l("TIMESTAMP (UTC)", 21) + "순간 - X");
            try (Connection o = Box.connect();
                    Statement s = o.createStatement()) {
                s.execute("SET time_zone = '+00:00'");
                try (ResultSet rs = s.executeQuery("SELECT kind, CAST(dt AS CHAR), CAST(ts AS CHAR), "
                        + "UNIX_TIMESTAMP(ts) - " + X.getEpochSecond() + " FROM drv ORDER BY id")) {
                    while (rs.next()) {
                        out.add("   " + Text.l(rs.getString(1), 16) + Text.l(rs.getString(2), 21)
                                + Text.l(rs.getString(3), 21) + hours(rs.getLong(4)));
                    }
                }
            }

            out.add("");
            out.add("## (3) 같은 연결로 다시 읽으면");
            out.add("   " + Text.l("넣은 타입", 16) + Text.l("dt → LDT", 17) + Text.l("ts → Timestamp 순간", 21)
                    + "ts → OffsetDateTime");
            try (Statement s = c.createStatement();
                    ResultSet rs = s.executeQuery("SELECT kind, dt, ts FROM drv ORDER BY id")) {
                while (rs.next()) {
                    out.add("   " + Text.l(rs.getString(1), 16)
                            + Text.l(rs.getObject("dt", LocalDateTime.class), 17)
                            + Text.l(rs.getTimestamp("ts").toInstant(), 21)
                            + rs.getObject("ts", OffsetDateTime.class));
                }
            }
            out.add("");
            out.add("## (4) 읽을 때 Instant · ZonedDateTime 으로 바로 받을 수 있나");
            out.add("   (ts 열, Timestamp 로 넣은 행)");
            try (Statement s = c.createStatement();
                    ResultSet rs = s.executeQuery("SELECT ts FROM drv WHERE kind = 'Timestamp'")) {
                rs.next();
                for (Class<?> k : List.of(Instant.class, java.time.ZonedDateTime.class, LocalDateTime.class)) {
                    try {
                        out.add("   getObject(ts, " + k.getSimpleName() + ") → " + rs.getObject("ts", k));
                    } catch (SQLException e) {
                        out.add("   getObject(ts, " + k.getSimpleName() + ") → 예외");
                        out.add("      " + Text.root(e));
                    }
                }
            }
        }
    }

    static String str(Connection c, String sql) throws SQLException {
        try (Statement s = c.createStatement();
                ResultSet rs = s.executeQuery(sql)) {
            return rs.next() ? rs.getString(1) : null;
        }
    }

    /** 초 → "0" · "+9h" · "-9h" */
    static String hours(long sec) {
        if (sec == 0) {
            return "0";
        }
        return sec % 3600 == 0 ? String.format("%+dh", sec / 3600) : String.format("%+ds", sec);
    }
}
