package com.example.demo.notes.dt.sc;

import com.example.demo.notes.dt.common.Box;
import com.example.demo.notes.dt.common.Reps;
import com.example.demo.notes.dt.common.Text;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TimeZone;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.slf4j.LoggerFactory;

/**
 * 4-5절: 같은 값을 JPA(Hibernate) 엔티티로 저장하면 4-2(평범한 JDBC setObject)와 같은 글자가 가나.
 *
 * 쓰는 앱: JVM 기본 시간대 Asia/Seoul. LDT 10:00 · Instant X(= 01:00 UTC) · ODT 10:00+09:00 을 넣는다.
 * 서버: 컨테이너 기본값(UTC). 서울 서버는 전역 설정을 바꾸지 않고, 접속 문자열의 sessionVariables 로
 * 새 연결의 세션을 +09:00 으로 만들어 흉내 낸다(서버 전역이 서울이면 새 연결이 받는 세션과 같다).
 * 열의 글자와 서버 순간은 관찰용 연결(time_zone='+00:00')에서 DATE_FORMAT · UNIX_TIMESTAMP 로 본다.
 */
public final class JpaLab {

    static final Instant X = Instant.parse("2026-12-24T01:00:00Z");
    static final LocalDateTime WALL = LocalDateTime.of(2026, 12, 24, 10, 0);
    static final OffsetDateTime ODT = OffsetDateTime.of(WALL, ZoneOffset.ofHours(9));

    static final String SEOUL_SESSION = "sessionVariables=time_zone='%2B09:00'";

    /** url: 접속 문자열에 더할 것, jdbcTz: hibernate.jdbc.time_zone (없으면 null) */
    record Setting(String id, String url, String jdbcTz) {}

    static final List<Setting> SETTINGS = List.of(
            new Setting("(A)", "", null),
            new Setting("(C)", "serverTimezone=UTC", null),
            new Setting("(D)", "connectionTimeZone=SERVER", null),
            new Setting("(A)+j", "", "UTC"),
            new Setting("(A)+s", SEOUL_SESSION, null),
            new Setting("(A)+j+s", SEOUL_SESSION, "UTC"));

    @Entity(name = "JpaEv")
    @Table(name = "jev")
    public static class Ev {
        @Id
        public Long id;

        @Column(name = "ldt_dt", columnDefinition = "DATETIME")
        public LocalDateTime ldtDt;

        @Column(name = "ldt_ts", columnDefinition = "TIMESTAMP NULL")
        public LocalDateTime ldtTs;

        @Column(name = "ins_ts", columnDefinition = "TIMESTAMP NULL")
        public Instant insTs;

        @Column(name = "odt_dt", columnDefinition = "DATETIME")
        public OffsetDateTime odtDt;
    }

    private JpaLab() {}

    public static void run(int reps) {
        // Hibernate 의 시작 로그(INFO · WARN)가 표를 가리지 않게 한다
        ((ch.qos.logback.classic.Logger) LoggerFactory.getLogger("org.hibernate"))
                .setLevel(ch.qos.logback.classic.Level.ERROR);
        TimeZone start = TimeZone.getDefault();
        System.out.println("# 쓰는 앱: JVM Asia/Seoul · Hibernate " + org.hibernate.Version.getVersionString());
        System.out.println("# 넣는 값: LDT 10:00 · Instant X = " + X);
        System.out.println("#         ODT " + ODT);
        System.out.println("# 서버: @@global.time_zone = " + Box.string("SELECT @@global.time_zone")
                + ", @@system_time_zone = " + Box.string("SELECT @@system_time_zone"));
        System.out.println();
        System.out.println("설정");
        System.out.println("   (A) 없음 (기본값) · (C) serverTimezone=UTC · (D) connectionTimeZone=SERVER");
        System.out.println("   +j = hibernate.jdbc.time_zone=UTC");
        System.out.println("   +s = 접속 문자열 sessionVariables=time_zone='+09:00' (서울 서버 흉내)");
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
        System.out.println("세션 tz = 그 설정으로 연 연결의 @@session.time_zone");
        System.out.println("LDT→DT · ODT→DT = DATETIME 열에 적힌 시각");
        System.out.println("LDT→TS · Inst→TS = TIMESTAMP 열의 글자(세션 +00:00) (서버 순간 - X)");
        System.out.println("equals = 같은 설정의 JPA 로 다시 읽어 넣은 값과 같나");
        System.out.println("         (LDT · Instant · ODT 의 순간)");
    }

    static void body(List<String> out) throws SQLException {
        out.add("");
        out.add(Text.l("설정", 9) + Text.l("세션 tz", 9) + Text.l("LDT→DT", 8) + Text.l("LDT→TS", 13)
                + Text.l("Inst→TS", 13) + Text.l("ODT→DT", 8) + "equals");
        Set<String> backs = new LinkedHashSet<>();
        for (Setting st : SETTINGS) {
            Box.exec(
                    "DROP TABLE IF EXISTS jev",
                    "CREATE TABLE jev (id BIGINT PRIMARY KEY, ldt_dt DATETIME NULL, "
                            + "ldt_ts TIMESTAMP NULL, ins_ts TIMESTAMP NULL, odt_dt DATETIME NULL)");
            String session;
            try (Connection c = Box.connect(st.url);
                    Statement s = c.createStatement();
                    ResultSet rs = s.executeQuery("SELECT @@session.time_zone")) {
                rs.next();
                session = rs.getString(1);
            }
            Configuration cfg = new Configuration()
                    .addAnnotatedClass(Ev.class)
                    .setProperty("hibernate.connection.url", Box.jdbcUrl(st.url))
                    .setProperty("hibernate.connection.username", "root")
                    .setProperty("hibernate.connection.password", Box.PASSWORD)
                    .setProperty("hibernate.hbm2ddl.auto", "none");
            if (st.jdbcTz != null) {
                cfg.setProperty("hibernate.jdbc.time_zone", st.jdbcTz);
            }
            String equals;
            try (SessionFactory sf = cfg.buildSessionFactory()) {
                sf.inTransaction(em -> {
                    Ev e = new Ev();
                    e.id = 1L;
                    e.ldtDt = WALL;
                    e.ldtTs = WALL;
                    e.insTs = X;
                    e.odtDt = ODT;
                    em.persist(e);
                });
                Ev r = sf.fromSession(em -> em.find(Ev.class, 1L));
                equals = r.ldtDt.equals(WALL) + "·" + r.insTs.equals(X) + "·"
                        + r.odtDt.toInstant().equals(ODT.toInstant());
                backs.add(r.ldtDt + " · " + r.insTs + " · " + r.odtDt);
            }
            try (Connection o = Box.connect();
                    Statement s = o.createStatement()) {
                s.execute("SET time_zone = '+00:00'");
                try (ResultSet rs = s.executeQuery("SELECT DATE_FORMAT(ldt_dt, '%H:%i'), "
                        + "DATE_FORMAT(ldt_ts, '%H:%i'), UNIX_TIMESTAMP(ldt_ts) - " + X.getEpochSecond()
                        + ", DATE_FORMAT(ins_ts, '%H:%i'), UNIX_TIMESTAMP(ins_ts) - " + X.getEpochSecond()
                        + ", DATE_FORMAT(odt_dt, '%H:%i') FROM jev")) {
                    rs.next();
                    out.add(Text.l(st.id, 9)
                            + Text.l(session, 9)
                            + Text.l(rs.getString(1), 8)
                            + Text.l(rs.getString(2) + " (" + h(rs.getLong(3)) + ")", 13)
                            + Text.l(rs.getString(4) + " (" + h(rs.getLong(5)) + ")", 13)
                            + Text.l(rs.getString(6), 8)
                            + equals);
                }
            }
        }
        out.add("");
        out.add("JPA 로 다시 읽은 값 (LDT · Instant · ODT)" + (backs.size() == 1 ? ", 여섯 설정 모두 같다" : ""));
        for (String b : new ArrayList<>(backs)) {
            out.add("   " + b);
        }
    }

    static String h(long sec) {
        return DriverLab.hours(sec);
    }
}
