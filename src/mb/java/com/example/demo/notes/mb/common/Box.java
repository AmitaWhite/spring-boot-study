package com.example.demo.notes.mb.common;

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
 * 실험용 MySQL 컨테이너 mb-lab-mysql (mysql:8.0, 127.0.0.1:18308).
 *
 * - 받아 둔 이미지 mysql:8.0 만 쓴다. 데이터는 컨테이너 메모리(tmpfs)라 지우면 남지 않는다.
 * - 이 랩이 만든 이름(mb-lab-mysql)만 지운다.
 * - 서버가 받은 문장 수는 전역 상태 변수(Com_select · Com_insert · Questions)의 전후 차이로 센다.
 *   SHOW GLOBAL STATUS 자체는 Com_select 를 올리지 않는다.
 */
public final class Box {

    public static final String NAME = "mb-lab-mysql";
    public static final int PORT = 18308;
    public static final String PASSWORD = "lab";
    public static final String DB = "mblab";

    private Box() {}

    /** 접속 문자열. extra 는 "rewriteBatchedStatements=true" 처럼 드라이버 설정을 더한다. */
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
                            "/var/lib/mysql:rw,size=768m",
                            "-e",
                            "MYSQL_ROOT_PASSWORD=" + PASSWORD,
                            "-e",
                            "MYSQL_DATABASE=" + DB,
                            "mysql:8.0",
                            "--skip-log-bin",
                            "--innodb-buffer-pool-size=256M"),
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
        exec("SET GLOBAL max_allowed_packet = 67108864");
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
        try (Connection c = connect();
                ResultSet rs = c.createStatement().executeQuery("SELECT VERSION()")) {
            rs.next();
            return rs.getString(1);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String driverVersion() {
        try (Connection c = connect()) {
            return c.getMetaData().getDriverVersion().replaceAll("^\\D*([0-9.]+).*$", "$1");
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    public static Connection connect() throws SQLException {
        return DriverManager.getConnection(jdbcUrl(null), "root", PASSWORD);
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

    public static long longValue(String sql) {
        try (Connection c = connect();
                ResultSet rs = c.createStatement().executeQuery(sql)) {
            return rs.next() ? rs.getLong(1) : -1;
        } catch (SQLException e) {
            throw new IllegalStateException(sql, e);
        }
    }

    /** 전역 상태 변수 하나 (예: Com_select). */
    public static long status(String name) {
        try (Connection c = connect();
                ResultSet rs = c.createStatement().executeQuery("SHOW GLOBAL STATUS LIKE '" + name + "'")) {
            return rs.next() ? rs.getLong(2) : -1;
        } catch (SQLException e) {
            throw new IllegalStateException(name, e);
        }
    }

    // ----- general log: 서버가 실제로 받은 문장 -----

    /** general log 를 테이블(mysql.general_log)로 켜고 비운다. */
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

    /** 켠 뒤 서버가 받은 Query · Prepare · Execute 중 like 를 담은 것. "종류 | 문장" 줄들. */
    public static List<String> logged(String like) {
        List<String> out = new ArrayList<>();
        String sql = "SELECT command_type, CONVERT(argument USING utf8mb4) FROM mysql.general_log "
                + "WHERE command_type IN ('Query', 'Prepare', 'Execute') "
                + "AND CONVERT(argument USING utf8mb4) LIKE ? "
                + "AND CONVERT(argument USING utf8mb4) NOT LIKE '%general_log%' ORDER BY event_time";
        try (Connection c = connect();
                var ps = c.prepareStatement(sql)) {
            ps.setString(1, "%" + like + "%");
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(rs.getString(1) + " | "
                            + rs.getString(2).replaceAll("\\s+", " ").trim());
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
        return out;
    }

    /** general log 전부: "스레드 종류 | 문장" (80자에서 자름) */
    public static void traceDump() {
        String sql = "SELECT thread_id, command_type, CONVERT(argument USING utf8mb4) FROM mysql.general_log "
                + "WHERE command_type IN ('Query', 'Prepare', 'Execute') ORDER BY event_time";
        try (Connection c = connect();
                ResultSet rs = c.createStatement().executeQuery(sql)) {
            while (rs.next()) {
                String a = rs.getString(3).replaceAll("\\s+", " ").trim();
                if (a.startsWith("SHOW")
                        || a.startsWith("TRUNCATE")
                        || a.contains("COUNT(*)")
                        || a.contains("general_log")) {
                    continue;
                }
                String line = rs.getLong(1) + " " + rs.getString(2) + " | " + a;
                System.out.println(line.length() > 78 ? line.substring(0, 75) + "..." : line);
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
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
