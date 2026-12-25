package com.example.demo.notes.dt.sc;

import com.example.demo.notes.dt.common.Box;
import com.example.demo.notes.dt.common.Reps;
import com.example.demo.notes.dt.common.Text;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLWarning;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;

/**
 * 3절: MySQL DATETIME vs TIMESTAMP, 세션 time_zone, NOW(), 2038 한도.
 *
 * 드라이버가 끼어들지 않게 값은 SQL 리터럴로 넣고, 읽을 때도 CAST(... AS CHAR) 로 문자열을 받는다.
 * NOW() 는 SET timestamp 로 한 순간(2026-12-24 01:00:00 UTC)에 묶어 실행마다 같게 한다.
 */
public final class ColumnLab {

    /** 서울 2026-12-24 10:00 = UTC 01:00 */
    static final long FIXED = Instant.parse("2026-12-24T01:00:00Z").getEpochSecond();

    private ColumnLab() {}

    public static void run(int reps) {
        Reps.run(reps, out -> {
            try (Connection c = Box.connect();
                    Statement s = c.createStatement()) {
                body(s, out);
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        });
    }

    static void body(Statement s, List<String> out) throws SQLException {
        out.add("");
        out.add("## (1) 서버의 시간대 기본값");
        out.add("   @@system_time_zone   " + one(s, "SELECT @@system_time_zone"));
        out.add("   @@global.time_zone   " + one(s, "SELECT @@global.time_zone"));
        out.add("   @@session.time_zone  " + one(s, "SELECT @@session.time_zone"));
        out.add("   이름 있는 시간대 표   " + one(s, "SELECT COUNT(*) FROM mysql.time_zone_name")
                + "개 (Asia/Seoul 같은 이름을 쓸 수 있나)");

        s.execute("DROP TABLE IF EXISTS col");
        s.execute("CREATE TABLE col (id INT PRIMARY KEY AUTO_INCREMENT, label VARCHAR(20), "
                + "dt DATETIME NULL, ts TIMESTAMP NULL)");
        s.execute("SET time_zone = '+09:00'");
        s.execute("SET timestamp = " + FIXED);
        s.execute("INSERT INTO col (label, dt, ts) VALUES ('리터럴', '2026-12-24 10:00:00', '2026-12-24 10:00:00')");
        s.execute("INSERT INTO col (label, dt, ts) VALUES ('NOW()', NOW(), NOW())");
        s.execute("SET timestamp = DEFAULT");

        out.add("");
        out.add("## (2) time_zone='+09:00' 에서 넣은 두 행을, 세션 시간대를 바꿔 가며 읽는다");
        out.add("   넣은 것: 리터럴 '2026-12-24 10:00:00' 을 두 열에 · NOW() 를 두 열에");
        out.add("           (NOW() 는 SET timestamp 로 서울 10:00 = UTC 01:00 에 묶었다)");
        for (String tz : List.of("+09:00", "+00:00", "-05:00")) {
            s.execute("SET time_zone = '" + tz + "'");
            out.add("time_zone = '" + tz + "'");
            out.add("   " + Text.l("행", 9) + Text.l("DATETIME", 22) + "TIMESTAMP");
            try (ResultSet rs =
                    s.executeQuery("SELECT label, CAST(dt AS CHAR), CAST(ts AS CHAR) FROM col ORDER BY id")) {
                while (rs.next()) {
                    out.add("   " + Text.l(rs.getString(1), 9) + Text.l(rs.getString(2), 22) + rs.getString(3));
                }
            }
        }

        out.add("");
        out.add("## (3) NOW() · CURDATE() 도 세션 시간대를 따르나 (같은 순간에 묶음)");
        out.add("   " + Text.l("time_zone", 11) + Text.l("NOW()", 21) + Text.l("UTC_TIMESTAMP()", 21)
                + Text.l("CURDATE()", 12) + "UNIX");
        for (String tz : List.of("+09:00", "+00:00", "SYSTEM")) {
            s.execute("SET time_zone = '" + tz + "'");
            s.execute("SET timestamp = " + FIXED);
            try (ResultSet rs = s.executeQuery("SELECT CAST(NOW() AS CHAR), CAST(UTC_TIMESTAMP() AS CHAR), "
                    + "CAST(CURDATE() AS CHAR), UNIX_TIMESTAMP()")) {
                rs.next();
                out.add("   " + Text.l(tz, 11) + Text.l(rs.getString(1), 21) + Text.l(rs.getString(2), 21)
                        + Text.l(rs.getString(3), 12) + rs.getString(4));
            }
            s.execute("SET timestamp = DEFAULT");
        }

        out.add("");
        out.add("## (4) TIMESTAMP 의 끝 — 2038-01-19 03:14:07 UTC");
        out.add("   sql_mode = "
                + Text.wrap(one(s, "SELECT @@session.sql_mode").replace(",", ", "), 64, "              "));
        s.execute("SET time_zone = '+00:00'");
        tryInsert(s, out, "+00:00", "ts", "2038-01-19 03:14:07");
        tryInsert(s, out, "+00:00", "ts", "2038-01-19 03:14:08");
        s.execute("SET time_zone = '+09:00'");
        tryInsert(s, out, "+09:00", "ts", "2038-01-19 12:14:08");
        tryInsert(s, out, "+09:00", "dt", "2038-01-19 12:14:08");
        tryInsert(s, out, "+09:00", "dt", "9999-12-31 23:59:59");
        s.execute("SET time_zone = '+00:00'");
        tryInsert(s, out, "+00:00", "ts", "1970-01-01 00:00:00");
        String mode = one(s, "SELECT @@session.sql_mode");
        s.execute("SET sql_mode = ''");
        out.add("   sql_mode = '' (엄격 모드를 끄면)");
        tryInsert(s, out, "+00:00", "ts", "2038-01-19 03:14:08");
        s.execute("SET sql_mode = '" + mode + "'");
    }

    static void tryInsert(Statement s, List<String> out, String tz, String col, String value) {
        String head = "   " + Text.l(tz, 7) + Text.l(col.equals("ts") ? "TIMESTAMP" : "DATETIME", 10)
                + Text.l("'" + value + "'", 22);
        try {
            s.execute("DELETE FROM col WHERE label = '한도'");
            s.execute("INSERT INTO col (label, " + col + ") VALUES ('한도', '" + value + "')");
            SQLWarning w = s.getWarnings();
            String stored = one(s, "SELECT CAST(" + col + " AS CHAR) FROM col WHERE label = '한도'");
            out.add(head + "→ 들어감: " + stored);
            if (w != null) {
                out.add("         경고 " + w.getErrorCode() + ": " + w.getMessage());
            }
            s.clearWarnings();
        } catch (SQLException e) {
            out.add(head + "→ 오류 " + e.getErrorCode());
            out.add("         " + Text.wrap(e.getMessage(), 66, "         "));
        }
    }

    static String one(Statement s, String sql) throws SQLException {
        try (ResultSet rs = s.executeQuery(sql)) {
            return rs.next() ? rs.getString(1) : null;
        }
    }
}
