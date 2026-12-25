package com.example.demo.notes.sched.common;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

/**
 * 실험용 MySQL 컨테이너 sched-lab-mysql (mysql:8.0, 127.0.0.1:18320).
 *
 * - 받아 둔 이미지 mysql:8.0 만 쓴다(--pull=never). 데이터는 컨테이너 메모리(tmpfs)라 지우면 남지 않는다.
 * - 이 랩이 만든 이름(sched-lab-mysql)만 지운다.
 */
public final class Box {

    public static final String NAME = "sched-lab-mysql";
    public static final int PORT = 18320;
    public static final String PASSWORD = "lab";
    public static final String DB = "schedlab";
    public static final String URL =
            "jdbc:mysql://127.0.0.1:" + PORT + "/" + DB + "?useSSL=false&allowPublicKeyRetrieval=true";

    private Box() {}

    public static void up() {
        if (!sh(List.of("docker", "inspect", "-f", "{{.State.Running}}", NAME), true)
                .trim()
                .equals("true")) {
            sh(List.of("docker", "rm", "-f", NAME), true);
            sh(
                    List.of(
                            "docker",
                            "run",
                            "-d",
                            "--pull=never",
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
                return;
            } catch (SQLException e) {
                if (System.nanoTime() > until) {
                    throw new IllegalStateException(
                            "MySQL 이 3분 안에 뜨지 않았다:\n" + sh(List.of("docker", "logs", "--tail", "30", NAME), true));
                }
                sleep(500);
            }
        }
    }

    public static void down() {
        System.out.println(sh(List.of("docker", "rm", "-f", NAME), true).trim() + " 를 지웠다");
    }

    public static Connection connect() throws SQLException {
        return DriverManager.getConnection(URL, "root", PASSWORD);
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

    public static long num(String sql) {
        try (Connection c = connect();
                ResultSet rs = c.createStatement().executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        } catch (SQLException e) {
            throw new IllegalStateException(sql, e);
        }
    }

    public static String string(String sql) {
        try (Connection c = connect();
                ResultSet rs = c.createStatement().executeQuery(sql)) {
            return rs.next() ? rs.getString(1) : null;
        } catch (SQLException e) {
            throw new IllegalStateException(sql, e);
        }
    }

    public static String version() {
        return string("SELECT VERSION()");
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
            throw new IllegalStateException(e);
        }
    }
}
