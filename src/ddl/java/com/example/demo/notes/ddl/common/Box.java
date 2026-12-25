package com.example.demo.notes.ddl.common;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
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
 * 실험용 MySQL 컨테이너 ddl-lab-mysql (mysql:8.0, 127.0.0.1:18307).
 *
 * - 데이터는 VM 메모리(tmpfs). 디스크보다 빨라서 테이블 재구성 시간은 실제 서버보다 짧게 나온다.
 * - binlog 끔, 버퍼 풀 512MB(orders 100만 행이 다 들어간다).
 * - 이 랩이 만든 이름(ddl-lab-*)만 지운다.
 */
public final class Box {

    public static final String MYSQL = "ddl-lab-mysql";
    public static final int PORT = 18307;
    public static final String PASSWORD = "lab";
    public static final String DB = "ddllab";

    private Box() {}

    public static String jdbcUrl() {
        return "jdbc:mysql://127.0.0.1:" + PORT + "/" + DB
                + "?useSSL=false&allowPublicKeyRetrieval=true&rewriteBatchedStatements=true";
    }

    /** 컨테이너를 준비한다. 이미 떠 있으면 다시 쓴다. */
    public static void up() {
        if (!running()) {
            sh(List.of("docker", "rm", "-f", MYSQL), true);
            sh(
                    List.of(
                            "docker",
                            "run",
                            "-d",
                            "--name",
                            MYSQL,
                            "--memory",
                            "2g",
                            "-p",
                            "127.0.0.1:" + PORT + ":3306",
                            "--tmpfs",
                            "/var/lib/mysql:rw,size=1536m",
                            "-e",
                            "MYSQL_ROOT_PASSWORD=" + PASSWORD,
                            "-e",
                            "MYSQL_DATABASE=" + DB,
                            "mysql:8.0",
                            "--skip-log-bin",
                            "--max-connections=500",
                            "--innodb-buffer-pool-size=512M"),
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
                            "MySQL 이 3분 안에 뜨지 않았다:\n" + sh(List.of("docker", "logs", "--tail", "30", MYSQL), true));
                }
                sleep(500);
            }
        }
        // 앞 실험이 바꾼 전역 설정을 기본값으로
        exec("SET GLOBAL innodb_online_alter_log_max_size = 134217728");
        exec("SET GLOBAL lock_wait_timeout = 31536000");
        exec("SET GLOBAL innodb_adaptive_hash_index = ON");
    }

    static boolean running() {
        return sh(List.of("docker", "inspect", "-f", "{{.State.Running}}", MYSQL), true)
                .trim()
                .equals("true");
    }

    /**
     * orders 를 rows 행으로 다시 만든다. 값은 id 로 정해져서 매번 같다.
     * memo 는 VARCHAR(50) utf8mb4 — 최대 200바이트라 길이 바이트가 1바이트다(255바이트 이하).
     */
    public static void seed(int rows) {
        try (Connection c = connect();
                Statement s = c.createStatement()) {
            s.execute("DROP TABLE IF EXISTS orders");
            s.execute("DROP TABLE IF EXISTS seq1000");
            s.execute("""
                    CREATE TABLE orders (
                      id BIGINT NOT NULL PRIMARY KEY,
                      user_id BIGINT NOT NULL,
                      status VARCHAR(20) NOT NULL,
                      amount INT NOT NULL,
                      memo VARCHAR(50) NOT NULL,
                      created_at DATETIME(6) NOT NULL,
                      KEY idx_user_created (user_id, created_at)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4""");
            s.execute("CREATE TABLE seq1000 (n INT PRIMARY KEY)");
            s.execute("SET SESSION cte_max_recursion_depth = 2000");
            s.execute(
                    "INSERT INTO seq1000 WITH RECURSIVE q(n) AS (SELECT 0 UNION ALL SELECT n + 1 FROM q WHERE n < 999) "
                            + "SELECT n FROM q");
            // seq1000 × seq1000 은 100만까지라, 100만이 넘으면 100만씩 더해 간다
            for (int base = 0; base < rows; base += 100_000) {
                int hi = Math.min(rows, base + 100_000);
                int off = base / 1_000_000 * 1_000_000;
                s.execute("INSERT INTO orders (id, user_id, status, amount, memo, created_at) "
                        + "SELECT x, x % 50000, ELT(1 + x % 4, 'PAID', 'READY', 'SHIPPED', 'DONE'), 1000 + (x * 37) % 9000, "
                        + "CONCAT('memo-', x, '-abcdefghijklmnopqrst'), TIMESTAMP('2026-12-01') + INTERVAL x SECOND "
                        + "FROM (SELECT " + off + " + a.n * 1000 + b.n + 1 AS x FROM seq1000 a CROSS JOIN seq1000 b) t "
                        + "WHERE x > " + base + " AND x <= " + hi);
            }
            s.execute("DROP TABLE seq1000");
            s.execute("ANALYZE TABLE orders");
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    public static Connection connect() throws SQLException {
        return DriverManager.getConnection(jdbcUrl(), "root", PASSWORD);
    }

    /** 앱처럼 커넥션 풀 10개(Hikari 기본). 쿼리 타임아웃은 없다(Spring 기본). */
    public static HikariDataSource pool(int size) {
        HikariConfig hc = new HikariConfig();
        hc.setJdbcUrl(jdbcUrl());
        hc.setUsername("root");
        hc.setPassword(PASSWORD);
        hc.setMaximumPoolSize(size);
        hc.setMinimumIdle(size);
        hc.setRegisterMbeans(false);
        hc.setPoolName("app");
        return new HikariDataSource(hc);
    }

    public static void exec(String sql) {
        try (Connection c = connect();
                Statement s = c.createStatement()) {
            s.execute(sql);
        } catch (SQLException e) {
            throw new IllegalStateException(sql, e);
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

    /** 결과를 "열=값, …" 줄들로. */
    public static List<String> rows(Connection c, String sql) throws SQLException {
        List<String> out = new ArrayList<>();
        try (ResultSet rs = c.createStatement().executeQuery(sql)) {
            int n = rs.getMetaData().getColumnCount();
            while (rs.next()) {
                StringBuilder b = new StringBuilder();
                for (int i = 1; i <= n; i++) {
                    if (i > 1) {
                        b.append(" | ");
                    }
                    b.append(rs.getMetaData().getColumnLabel(i)).append('=').append(rs.getString(i));
                }
                out.add(b.toString());
            }
        }
        return out;
    }

    public static boolean hasColumn(String col) {
        return longValue("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = '" + DB
                        + "' AND table_name = 'orders' AND column_name = '" + col + "'")
                > 0;
    }

    public static void down() {
        sh(List.of("docker", "rm", "-f", MYSQL), true);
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
