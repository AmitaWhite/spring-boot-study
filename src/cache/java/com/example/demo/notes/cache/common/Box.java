package com.example.demo.notes.cache.common;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * 실험용 Redis · MySQL 컨테이너.
 *
 * - cache-lab-redis: redis:7-alpine, 127.0.0.1:18379. RDB · AOF 를 꺼서(--save "" --appendonly no)
 *   실험 도중 fork 가 지연을 흔들지 않게 한다.
 * - cache-lab-mysql: mysql:8.0, 127.0.0.1:18306. 데이터는 VM 메모리(tmpfs). binlog 끔.
 *   products 10만 행을 넣는다.
 *
 * 이 랩이 만든 이름(cache-lab-*)만 지운다.
 */
public final class Box {

    public static final String REDIS = "cache-lab-redis";
    public static final String MYSQL = "cache-lab-mysql";
    public static final int REDIS_PORT = 18379;
    public static final int MYSQL_PORT = 18306;
    public static final String PASSWORD = "lab";
    public static final String DB = "cachelab";
    public static final int ROWS = 100_000;

    private Box() {}

    public static String jdbcUrl() {
        return "jdbc:mysql://127.0.0.1:" + MYSQL_PORT + "/" + DB
                + "?useSSL=false&allowPublicKeyRetrieval=true&rewriteBatchedStatements=true";
    }

    /**
     * 둘 다 준비한다. 이미 떠 있으면 다시 쓰되 상태를 처음으로 돌린다:
     * Redis 는 FLUSHALL · 설정 원복 · 통계 초기화, MySQL 은 products 를 다시 만든다.
     */
    public static void up() {
        if (running(REDIS)) {
            redisCli("FLUSHALL");
            redisCli("CONFIG", "SET", "maxmemory", "0");
            redisCli("CONFIG", "SET", "maxmemory-policy", "noeviction");
            redisCli("CONFIG", "RESETSTAT");
        } else {
            redisUp();
        }
        if (running(MYSQL)) {
            seed();
        } else {
            mysqlUp();
        }
    }

    static boolean running(String name) {
        return sh(List.of("docker", "inspect", "-f", "{{.State.Running}}", name), true)
                .trim()
                .equals("true");
    }

    public static void redisUp() {
        sh(List.of("docker", "rm", "-f", REDIS), true);
        sh(List.of(
                "docker",
                "run",
                "-d",
                "--name",
                REDIS,
                "--memory",
                "512m",
                "-p",
                "127.0.0.1:" + REDIS_PORT + ":6379",
                "redis:7-alpine",
                "redis-server",
                "--save",
                "",
                "--appendonly",
                "no"));
        long until = System.nanoTime() + 60_000_000_000L;
        while (System.nanoTime() < until) {
            if (sh(List.of("docker", "exec", REDIS, "redis-cli", "PING"), true).contains("PONG")) {
                return;
            }
            sleep(200);
        }
        throw new IllegalStateException("Redis 가 뜨지 않았다");
    }

    public static void mysqlUp() {
        sh(List.of("docker", "rm", "-f", MYSQL), true);
        sh(List.of(
                "docker",
                "run",
                "-d",
                "--name",
                MYSQL,
                "--memory",
                "1536m",
                "-p",
                "127.0.0.1:" + MYSQL_PORT + ":3306",
                "--tmpfs",
                "/var/lib/mysql:rw,size=1g",
                "-e",
                "MYSQL_ROOT_PASSWORD=" + PASSWORD,
                "-e",
                "MYSQL_DATABASE=" + DB,
                "mysql:8.0",
                "--skip-log-bin",
                "--max-connections=500"));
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
        seed();
    }

    /** products 10만 행. 값은 id 로 정해져서 매번 같다. */
    public static void seed() {
        try (Connection c = connect();
                Statement s = c.createStatement()) {
            s.execute("DROP TABLE IF EXISTS products");
            s.execute("""
                    CREATE TABLE products (
                      id BIGINT PRIMARY KEY,
                      name VARCHAR(100) NOT NULL,
                      price INT NOT NULL,
                      stock INT NOT NULL,
                      category VARCHAR(30) NOT NULL,
                      version BIGINT NOT NULL,
                      updated_at DATETIME(6) NOT NULL
                    )""");
            s.execute("SET SESSION cte_max_recursion_depth = 200000");
            s.execute("INSERT INTO products (id, name, price, stock, category, version, updated_at) "
                    + "WITH RECURSIVE seq(n) AS (SELECT 1 UNION ALL SELECT n + 1 FROM seq WHERE n < " + ROWS + ") "
                    + "SELECT n, CONCAT('product-', n), 1000 + (n * 37) % 9000, n % 500, CONCAT('cat-', n % 50), 0, "
                    + "TIMESTAMP('2026-12-01 00:00:00') FROM seq");
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    public static Connection connect() throws SQLException {
        return DriverManager.getConnection(jdbcUrl(), "root", PASSWORD);
    }

    /** 이 랩의 컨테이너를 모두 지운다. */
    public static void down() {
        sh(List.of("docker", "rm", "-f", REDIS, MYSQL), true);
    }

    public static String redisCli(String... args) {
        List<String> cmd = new ArrayList<>(List.of("docker", "exec", REDIS, "redis-cli"));
        cmd.addAll(List.of(args));
        return sh(cmd, false).trim();
    }

    /** INFO 한 항목(예: stats 의 keyspace_hits) 숫자. */
    public static long redisInfo(String section, String key) {
        for (String line : redisCli("INFO", section).split("\n")) {
            if (line.startsWith(key + ":")) {
                return Long.parseLong(line.substring(key.length() + 1).trim());
            }
        }
        return -1;
    }

    /** MySQL 전역 상태(예: Com_select). */
    public static long mysqlStatus(String name) {
        try (Connection c = connect();
                var rs = c.createStatement().executeQuery("SHOW GLOBAL STATUS LIKE '" + name + "'")) {
            return rs.next() ? rs.getLong(2) : -1;
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String sh(List<String> cmd) {
        return sh(cmd, false);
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
