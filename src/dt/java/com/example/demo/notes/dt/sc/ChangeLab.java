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
import java.util.List;
import java.util.TimeZone;

/**
 * 4-4절 뒷부분: 데이터가 쌓인 뒤에 설정을 바꾸면 이미 적힌 행은 어떻게 읽히나.
 *
 * 서버: 컨테이너 기본값(UTC). 서버 전역 설정은 바꾸지 않는다.
 * "서버 전역 time_zone 을 서울로 바꾼 뒤의 새 연결"은 (A) 연결에서 SET time_zone='+09:00' 으로 흉내 낸다.
 * (1) 서울 JVM 앱이 (A) · (C)로 한 행씩 넣고, 설정이 다른 서울 JVM 앱이 getTimestamp 로 읽는다.
 * (2) connectionTimeZone=SERVER 연결에서 SET time_zone 을 보낸 뒤 넣는다(커넥션 풀 초기화 SQL 흉내).
 * (3) forceConnectionTimeZoneToSession=true 로 JVM 시간대가 다른 두 앱이 붙으면 세션과 NOW()는.
 *     NOW()는 SET timestamp 로 X 에 묶는다.
 */
public final class ChangeLab {

    static final Instant X = Instant.parse("2026-12-24T01:00:00Z");
    static final LocalDateTime WALL = LocalDateTime.of(2026, 12, 24, 10, 0);

    /** sessionTz: 연결한 뒤 SET time_zone 으로 보낼 값 (없으면 null) */
    record Reader(String id, String url, String sessionTz) {}

    static final List<Reader> READERS = List.of(
            new Reader("(A)", "", null),
            new Reader("(A)+s", "", "+09:00"),
            new Reader("(B)", "serverTimezone=Asia/Seoul", null),
            new Reader("(C)", "serverTimezone=UTC", null),
            new Reader("(D)", "connectionTimeZone=SERVER", null),
            new Reader("(E)", "forceConnectionTimeZoneToSession=true", null));

    private ChangeLab() {}

    public static void run(int reps) {
        TimeZone start = TimeZone.getDefault();
        System.out.println("# 앱: JVM Asia/Seoul ((3)만 Asia/Seoul · UTC 둘)");
        System.out.println("# 넣는 값: Timestamp X = " + X + " (서울 10:00) · LDT 10:00");
        System.out.println("# 서버: @@global.time_zone = " + Box.string("SELECT @@global.time_zone")
                + ", @@system_time_zone = " + Box.string("SELECT @@system_time_zone"));
        System.out.println();
        System.out.println("설정 (4-2 와 같은 이름)");
        System.out.println("   (A) 없음 · (B) serverTimezone=Asia/Seoul · (C) serverTimezone=UTC");
        System.out.println("   (D) connectionTimeZone=SERVER · (E) forceConnectionTimeZoneToSession=true");
        System.out.println("   (A)+s = (A)로 연결한 뒤 SET time_zone='+09:00' (서버 전역을 서울로 바꾼 뒤의");
        System.out.println("           새 연결 흉내)");
        Reps.run(reps, out -> {
            try {
                TimeZone.setDefault(TimeZone.getTimeZone("Asia/Seoul"));
                body(out);
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            } finally {
                TimeZone.setDefault(start);
            }
        });
        System.out.println();
        System.out.println("A행 · C행 = (A) · (C)로 Timestamp X 를 넣은 행");
        System.out.println("TS · DT = TIMESTAMP 열 · DATETIME 열");
        System.out.println("표의 값 = 그 설정의 서울 JVM 앱이 getTimestamp 로 읽은 순간 - X");
        System.out.println("LDT행 DT = (A)로 LDT 10:00 을 넣은 DATETIME 열을");
        System.out.println("           getObject(LocalDateTime)로 읽은 값");
    }

    static void body(List<String> out) throws SQLException {
        Box.exec(
                "DROP TABLE IF EXISTS chg",
                "CREATE TABLE chg (kind VARCHAR(10) PRIMARY KEY, " + "dt DATETIME NULL, ts TIMESTAMP NULL)");
        insert("", "A", Timestamp.from(X));
        insert("serverTimezone=UTC", "C", Timestamp.from(X));
        insert("", "LDT", WALL);

        out.add("");
        out.add("## (1) 쓴 설정과 읽는 설정이 다르면");
        out.add("   " + Text.l("읽는 설정", 11) + Text.l("A행 TS", 9) + Text.l("A행 DT", 9) + Text.l("C행 TS", 9)
                + Text.l("C행 DT", 9) + "LDT행 DT");
        for (Reader rd : READERS) {
            try (Connection c = Box.connect(rd.url);
                    Statement s = c.createStatement()) {
                if (rd.sessionTz != null) {
                    s.execute("SET time_zone = '" + rd.sessionTz + "'");
                }
                StringBuilder line = new StringBuilder("   " + Text.l(rd.id, 11));
                for (String kind : List.of("A", "C")) {
                    try (ResultSet rs = s.executeQuery("SELECT ts, dt FROM chg WHERE kind = '" + kind + "'")) {
                        rs.next();
                        line.append(Text.l(h(rs.getTimestamp(1).toInstant().getEpochSecond() - X.getEpochSecond()), 9));
                        line.append(Text.l(h(rs.getTimestamp(2).toInstant().getEpochSecond() - X.getEpochSecond()), 9));
                    }
                }
                try (ResultSet rs = s.executeQuery("SELECT dt FROM chg WHERE kind = 'LDT'")) {
                    rs.next();
                    line.append(rs.getObject(1, LocalDateTime.class));
                }
                out.add(line.toString());
            }
        }

        out.add("");
        out.add("## (2) (D)로 연결한 뒤 SET time_zone='+09:00' 을 보내고 X 를 TIMESTAMP 열에");
        Box.exec("DROP TABLE IF EXISTS chg2", "CREATE TABLE chg2 (id INT PRIMARY KEY, ts TIMESTAMP NULL)");
        for (String set : new String[] {"+09:00", null}) {
            Box.exec("DELETE FROM chg2");
            try (Connection c = Box.connect("connectionTimeZone=SERVER");
                    Statement s = c.createStatement()) {
                if (set != null) {
                    s.execute("SET time_zone = '" + set + "'");
                }
                try (PreparedStatement ps = c.prepareStatement("INSERT INTO chg2 VALUES (1, ?)")) {
                    ps.setObject(1, Timestamp.from(X));
                    ps.executeUpdate();
                }
                try (ResultSet rs = s.executeQuery("SELECT @@session.time_zone, UNIX_TIMESTAMP(ts) - "
                        + X.getEpochSecond() + ", CAST(ts AS CHAR) FROM chg2")) {
                    rs.next();
                    out.add("  " + Text.l(set == null ? "SET 없음" : "SET 보냄", 9) + "세션 " + Text.l(rs.getString(1), 8)
                            + "서버 순간 - X " + Text.l(h(rs.getLong(2)), 5) + "세션에서 본 글자 " + rs.getString(3));
                }
            }
        }

        out.add("");
        out.add("## (3) (E)로 JVM 시간대가 다른 두 앱이 붙으면 (NOW()는 X 에 묶음)");
        for (String tz : List.of("Asia/Seoul", "UTC")) {
            TimeZone.setDefault(TimeZone.getTimeZone(tz));
            try (Connection c = Box.connect("forceConnectionTimeZoneToSession=true");
                    Statement s = c.createStatement()) {
                s.execute("SET timestamp = " + X.getEpochSecond());
                try (ResultSet rs = s.executeQuery("SELECT @@session.time_zone, CAST(NOW() AS CHAR)")) {
                    rs.next();
                    out.add("   JVM " + Text.l(tz, 11) + "세션 " + Text.l(rs.getString(1), 11) + "NOW() "
                            + rs.getString(2));
                }
            }
        }
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Seoul"));
    }

    /** url 설정의 서울 JVM 앱이 kind 행의 dt · ts 에 같은 값을 넣는다 */
    static void insert(String url, String kind, Object value) throws SQLException {
        try (Connection c = Box.connect(url);
                PreparedStatement ps = c.prepareStatement("INSERT INTO chg VALUES (?, ?, ?)")) {
            ps.setString(1, kind);
            ps.setObject(2, value);
            ps.setObject(3, value);
            ps.executeUpdate();
        }
    }

    static String h(long sec) {
        return DriverLab.hours(sec);
    }
}
