package com.example.demo.notes.dt.common;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * 실험용 MySQL 컨테이너 dt-lab-mysql (mysql:8.0, 127.0.0.1:18309).
 *
 * - 받아 둔 이미지 mysql:8.0 만 쓴다. 데이터는 컨테이너 메모리(tmpfs)라 지우면 남지 않는다.
 * - 컨테이너의 시간대는 건드리지 않는다(이미지 기본값 그대로). 3절이 그 기본값을 찍는다.
 * - 이 랩이 만든 이름(dt-lab-mysql)만 지운다.
 */
public final class Box {

    public static final String NAME = "dt-lab-mysql";
    public static final int PORT = 18309;
    public static final String PASSWORD = "lab";
    public static final String DB = "dtlab";

    private Box() {}

    /** 접속 문자열. extra 는 "connectionTimeZone=SERVER" 처럼 드라이버 설정을 더한다. */
    public static String jdbcUrl(String extra) {
        String base = "jdbc:mysql://127.0.0.1:" + PORT + "/" + DB + "?useSSL=false&allowPublicKeyRetrieval=true";
        return extra == null || extra.isBlank() ? base : base + "&" + extra;
    }

    /** 컨테이너를 준비한다. 이미 떠 있으면 다시 쓴다. */
    public static void up() {
        if (!running()) {
            sh(List.of("docker", "rm", "-f", NAME), true);
            sh(
                    List.of(
                            "docker",
                            "run",
                            "-d",
                            "--name",
                            NAME,
                            "--memory",
                            "1g",
                            "-p",
                            "127.0.0.1:" + PORT + ":3306",
                            "--tmpfs",
                            "/var/lib/mysql:rw,size=512m",
                            "-e",
                            "MYSQL_ROOT_PASSWORD=" + PASSWORD,
                            "-e",
                            "MYSQL_DATABASE=" + DB,
                            "mysql:8.0",
                            "--skip-log-bin",
                            "--innodb-buffer-pool-size=128M"),
                    false);
        }
        long until = System.nanoTime() + 180_000_000_000L;
        while (true) {
            try (Connection c = connect()) {
                c.createStatement().execute("SELECT 1");
                break;
            } catch (SQLException e) {
                if (System.nanoTime() > until) {
                    throw new IllegalStateException(
                            "MySQL 이 3분 안에 뜨지 않았다:\n" + sh(List.of("docker", "logs", "--tail", "30", NAME), true));
                }
                sleep(500);
            }
        }
        // 앞 실험이 바꿨을 수 있는 전역 설정을 되돌린다
        exec("SET GLOBAL general_log = OFF");
    }

    static boolean running() {
        return sh(List.of("docker", "inspect", "-f", "{{.State.Running}}", NAME), true)
                .trim()
                .equals("true");
    }

    public static void down() {
        System.out.println(sh(List.of("docker", "rm", "-f", NAME), true).trim() + " 를 지웠다");
    }

    public static String version() {
        return string("SELECT VERSION()");
    }

    public static String driverVersion() {
        try (Connection c = connect()) {
            return c.getMetaData().getDriverVersion().replaceAll("^\\D*([0-9.]+).*$", "$1");
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 드라이버 설정 없이 연결한다. */
    public static Connection connect() throws SQLException {
        return connect(null);
    }

    public static Connection connect(String extra) throws SQLException {
        return DriverManager.getConnection(jdbcUrl(extra), "root", PASSWORD);
    }

    public static void exec(String... sqls) {
        try (Connection c = connect();
                Statement s = c.createStatement()) {
            for (String sql : sqls) {
                s.execute(sql);
            }
        } catch (SQLException e) {
            throw new IllegalStateException(String.join("; ", sqls), e);
        }
    }

    /** 첫 행 첫 열을 문자열로. 시간 값은 SQL 에서 CAST(... AS CHAR) 로 받아야 드라이버 변환이 없다. */
    public static String string(String sql) {
        try (Connection c = connect();
                ResultSet rs = c.createStatement().executeQuery(sql)) {
            return rs.next() ? rs.getString(1) : null;
        } catch (SQLException e) {
            throw new IllegalStateException(sql, e);
        }
    }

    // ----- general log: 서버가 실제로 받은 문장 -----

    /** general log 를 테이블(mysql.general_log)로 켜고 비운다. 서버 전체의 로그라 다른 연결의 문장도 섞인다. */
    public static void logOn() {
        exec(
                "SET GLOBAL log_output = 'TABLE'",
                "SET GLOBAL general_log = OFF",
                "TRUNCATE TABLE mysql.general_log",
                "SET GLOBAL general_log = ON");
    }

    public static void logOff() {
        exec("SET GLOBAL general_log = OFF");
    }

    /** 켠 뒤 서버가 받은 Query 중 like 를 담은 것. 문장만. */
    public static List<String> logged(String like) {
        List<String> out = new ArrayList<>();
        String sql = "SELECT CONVERT(argument USING utf8mb4) FROM mysql.general_log "
                + "WHERE command_type IN ('Query', 'Execute') AND CONVERT(argument USING utf8mb4) LIKE ? "
                + "AND CONVERT(argument USING utf8mb4) NOT LIKE '%general_log%' ORDER BY event_time";
        try (Connection c = connect();
                var ps = c.prepareStatement(sql)) {
            ps.setString(1, "%" + like + "%");
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(rs.getString(1).replaceAll("\\s+", " ").trim());
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
        return out;
    }

    public static String sh(List<String> cmd, boolean quiet) {
        try {
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            int code = p.waitFor();
            if (code != 0 && !quiet) {
                throw new IllegalStateException(String.join(" ", cmd) + " → " + code + "\n" + out);
            }
            return out;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    public static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
