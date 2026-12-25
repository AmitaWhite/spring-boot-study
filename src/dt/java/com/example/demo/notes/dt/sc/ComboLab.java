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
import java.time.ZoneId;
import java.util.List;
import java.util.TimeZone;

/**
 * 4-2 · 4-3절: 드라이버 설정 조합 여섯에서 "9시간 밀림"이 어디서 생기나.
 *
 * 쓰는 앱: JVM 기본 시간대 Asia/Seoul. Timestamp X(= 01:00 UTC, 서울 10:00)와 LocalDateTime 10:00 을 넣는다.
 * 서버: 컨테이너 기본값(UTC). 서버 쪽 값은 관찰용 연결(time_zone='+00:00')에서 UNIX_TIMESTAMP 로 본다.
 * 읽는 앱 둘: 같은 설정의 서울 JVM, 같은 설정의 UTC JVM(컨테이너에서 TZ 없이 뜬 앱을 흉내).
 */
public final class ComboLab {

    static final Instant X = Instant.parse("2026-12-24T01:00:00Z");
    static final LocalDateTime WALL = LocalDateTime.of(2026, 12, 24, 10, 0);

    record Combo(String id, String url) {}

    static final List<Combo> COMBOS = List.of(
            new Combo("A", ""),
            new Combo("B", "serverTimezone=Asia/Seoul"),
            new Combo("C", "serverTimezone=UTC"),
            new Combo("D", "connectionTimeZone=SERVER"),
            new Combo("E", "forceConnectionTimeZoneToSession=true"),
            new Combo("F", "serverTimezone=UTC&preserveInstants=false"));

    private ComboLab() {}

    /** server: null 이면 서버 기본값(SYSTEM = UTC). "+09:00" 이면 실험 동안 SET GLOBAL time_zone 으로 바꾸고, 끝나면 처음 값으로 */
    public static void run(int reps, String server) {
        // 처음 값을 읽어 두었다가 끝나면 그 값으로 되돌린다
        String before = Box.string("SELECT @@global.time_zone");
        if (server != null) {
            Box.exec("SET GLOBAL time_zone = '" + server + "'");
        }
        try {
            run(reps);
        } finally {
            if (server != null) {
                Box.exec("SET GLOBAL time_zone = '" + before + "'");
                System.out.println("(@@global.time_zone 을 " + before + " 으로 되돌렸다)");
            }
        }
    }

    public static void run(int reps) {
        TimeZone start = TimeZone.getDefault();
        System.out.println("# 쓰는 앱: JVM Asia/Seoul");
        System.out.println("# 넣는 값: Timestamp X = " + X + " (서울 10:00) · LDT 10:00");
        System.out.println("# 서버: @@global.time_zone = " + Box.string("SELECT @@global.time_zone")
                + ", @@system_time_zone = " + Box.string("SELECT @@system_time_zone"));
        System.out.println();
        System.out.println("설정 (접속 문자열에 더한 것)");
        for (Combo c : COMBOS) {
            System.out.println("   (" + c.id + ") " + (c.url.isEmpty() ? "없음 (기본값)" : c.url));
        }
        Reps.run(reps, out -> {
            try {
                body(out);
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            } finally {
                TimeZone.setDefault(start);
            }
        });
        System.out.println();
        System.out.println("TS · DT = Timestamp X 를 넣은 TIMESTAMP 열 · DATETIME 열");
        System.out.println("서버 = 서버가 가진 순간 - X (UNIX_TIMESTAMP, 관찰용 연결)");
        System.out.println("세션 tz = 쓰는 앱 연결의 @@session.time_zone");
        System.out.println("서울앱 · UTC앱 = 같은 설정에 JVM 시간대만 다른 앱이 getTimestamp 로 읽은");
        System.out.println("                순간 - X");
        System.out.println("DT값 = DATETIME 열에 적힌 시각");
        System.out.println("LDT→TS = LocalDateTime 10:00 을 넣은 TIMESTAMP 열의 서버 순간 - X");
        System.out.println("LDT→DT = LocalDateTime 10:00 을 넣은 DATETIME 열에 적힌 시각");
    }

    static void body(List<String> out) throws SQLException {
        out.add("");
        out.add(Text.l("설정", 5) + Text.l("세션 tz", 12) + Text.l("TS:서버", 9) + Text.l("TS:서울앱", 10)
                + Text.l("TS:UTC앱", 9) + Text.l("DT값", 7) + Text.l("DT:서울앱", 10) + Text.l("DT:UTC앱", 9)
                + "LDT→TS");
        StringBuilder ldtDt = new StringBuilder("LDT→DT ");
        List<String> sets = new java.util.ArrayList<>();
        for (Combo combo : COMBOS) {
            Box.exec(
                    "DROP TABLE IF EXISTS cmb",
                    "CREATE TABLE cmb (kind VARCHAR(10) PRIMARY KEY, " + "dt DATETIME NULL, ts TIMESTAMP NULL)");
            TimeZone.setDefault(TimeZone.getTimeZone(ZoneId.of("Asia/Seoul")));
            String session;
            long tsSeoul;
            long dtSeoul;
            Box.logOn();
            try (Connection c = Box.connect(combo.url)) {
                session = str(c, "SELECT @@session.time_zone");
                try (PreparedStatement ps = c.prepareStatement("INSERT INTO cmb VALUES (?, ?, ?)")) {
                    ps.setString(1, "ts");
                    ps.setObject(2, Timestamp.from(X));
                    ps.setObject(3, Timestamp.from(X));
                    ps.executeUpdate();
                    ps.setString(1, "ldt");
                    ps.setObject(2, WALL);
                    ps.setObject(3, WALL);
                    ps.executeUpdate();
                }
                tsSeoul = read(c, "ts");
                dtSeoul = read(c, "dt");
            }
            Box.logOff();
            for (String line : Box.logged("time_zone")) {
                // 접속 때의 변수 묶음 SELECT(@@time_zone · @@system_time_zone 포함)는 여섯 설정 모두 같아서 뺀다
                if (line.startsWith("SET")) {
                    sets.add("(" + combo.id + ") " + line);
                }
            }
            long tsServer;
            long ldtServer;
            String dtValue;
            try (Connection o = Box.connect();
                    Statement s = o.createStatement()) {
                s.execute("SET time_zone = '+00:00'");
                try (ResultSet rs = s.executeQuery("SELECT kind, UNIX_TIMESTAMP(ts) - " + X.getEpochSecond()
                        + ", DATE_FORMAT(dt, '%H:%i') FROM cmb ORDER BY kind DESC")) {
                    rs.next();
                    tsServer = rs.getLong(2);
                    dtValue = rs.getString(3);
                    rs.next();
                    ldtServer = rs.getLong(2);
                    ldtDt.append(" (").append(combo.id).append(") ").append(rs.getString(3));
                }
            }
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
            long tsUtc;
            long dtUtc;
            try (Connection c = Box.connect(combo.url)) {
                tsUtc = read(c, "ts");
                dtUtc = read(c, "dt");
            }
            out.add(Text.l("(" + combo.id + ")", 5)
                    + Text.l(session, 12)
                    + Text.l(h(tsServer), 9)
                    + Text.l(h(tsSeoul), 10)
                    + Text.l(h(tsUtc), 9)
                    + Text.l(dtValue, 7)
                    + Text.l(h(dtSeoul), 10)
                    + Text.l(h(dtUtc), 9)
                    + h(ldtServer));
        }
        out.add(ldtDt.toString());
        out.add("");
        out.add("쓰는 앱이 연결하는 동안 드라이버가 보낸 SET ... time_zone (general log)");
        if (sets.isEmpty()) {
            out.add("   (없음)");
        }
        for (String line : sets) {
            out.add("   " + Text.wrap(line, 74, "       "));
        }
    }

    /** kind='ts' 행의 열 col 을 getTimestamp 로 읽은 순간 - X (초) */
    static long read(Connection c, String col) throws SQLException {
        try (Statement s = c.createStatement();
                ResultSet rs = s.executeQuery("SELECT " + col + " FROM cmb WHERE kind = 'ts'")) {
            rs.next();
            return rs.getTimestamp(1).toInstant().getEpochSecond() - X.getEpochSecond();
        }
    }

    static String str(Connection c, String sql) throws SQLException {
        try (Statement s = c.createStatement();
                ResultSet rs = s.executeQuery(sql)) {
            return rs.next() ? rs.getString(1) : null;
        }
    }

    static String h(long sec) {
        return DriverLab.hours(sec);
    }
}
