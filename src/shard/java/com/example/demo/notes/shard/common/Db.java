package com.example.demo.notes.shard.common;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 샤드 두 대(shard-lab-mysql0 · 1, 127.0.0.1:18380 · 18381)에 붙는 JDBC 도우미.
 * 컨테이너는 docs/notes/sharding/docker-compose.yml 로 띄운다.
 */
public final class Db {

    public static final int[] PORTS = {18380, 18381};
    public static final String PASSWORD = "lab";

    private Db() {}

    public static Connection connect(int shard) throws SQLException {
        return connect(shard, "shard");
    }

    public static Connection connect(int shard, String schema) throws SQLException {
        String url = "jdbc:mysql://127.0.0.1:" + PORTS[shard] + "/" + schema
                + "?useSSL=false&allowPublicKeyRetrieval=true&rewriteBatchedStatements=true";
        return DriverManager.getConnection(url, "root", PASSWORD);
    }

    /** 두 샤드가 받을 때까지 기다린다. */
    public static void waitUp() {
        long until = System.nanoTime() + 180_000_000_000L;
        for (int s = 0; s < PORTS.length; s++) {
            while (true) {
                try (Connection c = connect(s)) {
                    c.createStatement().execute("SELECT 1");
                    break;
                } catch (SQLException e) {
                    if (System.nanoTime() > until) {
                        throw new IllegalStateException(
                                "샤드 " + s + " 가 3분 안에 뜨지 않았다." + " docs/notes/sharding 에서 docker compose up -d 를 했나?");
                    }
                    sleep(500);
                }
            }
        }
    }

    public static void exec(int shard, String... sqls) {
        try (Connection c = connect(shard);
                Statement s = c.createStatement()) {
            for (String sql : sqls) {
                s.execute(sql);
            }
        } catch (SQLException e) {
            throw new IllegalStateException(String.join("; ", sqls), e);
        }
    }

    public static long num(Connection c, String sql) throws SQLException {
        try (Statement s = c.createStatement();
                ResultSet rs = s.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    public static long num(int shard, String sql) {
        try (Connection c = connect(shard)) {
            return num(c, sql);
        } catch (SQLException e) {
            throw new IllegalStateException(sql, e);
        }
    }

    public static String version() {
        try (Connection c = connect(0);
                ResultSet rs = c.createStatement().executeQuery("SELECT VERSION()")) {
            rs.next();
            return rs.getString(1);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 이 세션의 Handler_read_* 카운터를 0으로. */
    public static void flushStatus(Connection c) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute("FLUSH STATUS");
        }
    }

    /** 이 세션이 거친 행 = Handler_read_first + key + next + prev + rnd + rnd_next (0이 아닌 것만 담는다). */
    public static Map<String, Long> handler(Connection c) throws SQLException {
        Map<String, Long> m = new LinkedHashMap<>();
        try (Statement s = c.createStatement();
                ResultSet rs = s.executeQuery("SHOW SESSION STATUS LIKE 'Handler_read%'")) {
            while (rs.next()) {
                long v = rs.getLong(2);
                if (v != 0) {
                    m.put(rs.getString(1).substring("Handler_read_".length()), v);
                }
            }
        }
        return m;
    }

    public static long sum(Map<String, Long> m) {
        return m.values().stream().mapToLong(Long::longValue).sum();
    }

    /** 결과 집합의 행 전부를 문자열 배열로. */
    public static List<String[]> rows(Connection c, String sql, Object... params) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                ps.setObject(i + 1, params[i]);
            }
            try (ResultSet rs = ps.executeQuery()) {
                int n = rs.getMetaData().getColumnCount();
                List<String[]> out = new ArrayList<>();
                while (rs.next()) {
                    String[] r = new String[n];
                    for (int i = 0; i < n; i++) {
                        r[i] = rs.getString(i + 1);
                    }
                    out.add(r);
                }
                return out;
            }
        }
    }

    public static String sh(List<String> cmd) {
        try {
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            p.waitFor();
            return out;
        } catch (IOException e) {
            throw new IllegalStateException(String.join(" ", cmd), e);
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

    public static double ms(long nanos) {
        return nanos / 1_000_000.0;
    }
}
