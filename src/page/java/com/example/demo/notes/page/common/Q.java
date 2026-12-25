package com.example.demo.notes.page.common;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 쿼리 하나를 재는 도구들. 모두 한 커넥션(c) 위에서 돈다.
 *
 * - 시간: 예열 1회 뒤 reps 회. 결과 행을 끝까지 읽은 시간까지 잰다(앱이 목록을 받는 데 걸린 시간).
 * - 읽은 행: 세션 상태 변수 Handler_read_* 의 차이. FLUSH STATUS 는 내 세션 카운터만 0으로 만든다.
 *   세션 값이라 다른 연결이 섞이지 않는다.
 */
public final class Q {

    private Q() {}

    /** 결과 행 수 */
    public static int run(Connection c, String sql) {
        try (Statement s = c.createStatement();
                ResultSet rs = s.executeQuery(sql)) {
            int cols = rs.getMetaData().getColumnCount();
            int n = 0;
            while (rs.next()) {
                for (int i = 1; i <= cols; i++) {
                    rs.getObject(i);
                }
                n++;
            }
            return n;
        } catch (SQLException e) {
            throw new IllegalStateException(sql, e);
        }
    }

    /** 예열 1회 뒤 reps 회의 ms */
    public static double[] times(Connection c, String sql, int reps) {
        run(c, sql);
        double[] out = new double[reps];
        for (int i = 0; i < reps; i++) {
            long t0 = System.nanoTime();
            run(c, sql);
            out[i] = (System.nanoTime() - t0) / 1e6;
        }
        return out;
    }

    /** "12.3 / 11.9 / 12.0" 꼴 */
    public static String ms(double[] t) {
        StringBuilder b = new StringBuilder();
        for (double v : t) {
            b.append(b.isEmpty() ? "" : " / ").append(fmt(v));
        }
        return b.toString();
    }

    public static String fmt(double v) {
        return v >= 100 ? String.format(Locale.ROOT, "%.0f", v) : String.format(Locale.ROOT, "%.1f", v);
    }

    /** 이 쿼리 한 번이 거친 행: Handler_read_* 의 차이 (0인 것은 뺀다) */
    public static Map<String, Long> handler(Connection c, String sql) {
        exec(c, "FLUSH STATUS");
        run(c, sql);
        Map<String, Long> m = new LinkedHashMap<>();
        try (Statement s = c.createStatement();
                ResultSet rs = s.executeQuery("SHOW SESSION STATUS LIKE 'Handler_read%'")) {
            while (rs.next()) {
                long v = rs.getLong(2);
                if (v != 0) {
                    m.put(rs.getString(1).replace("Handler_read_", ""), v);
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
        return m;
    }

    /** handler() 를 "key=1 next=10019" 꼴로 */
    public static String handlerLine(Connection c, String sql) {
        StringBuilder b = new StringBuilder();
        handler(c, sql)
                .forEach((k, v) ->
                        b.append(b.isEmpty() ? "" : " ").append(k).append('=').append(v));
        return b.isEmpty() ? "(없음)" : b.toString();
    }

    /** EXPLAIN 한 줄씩: "table type key rows Extra" */
    public static List<String> explain(Connection c, String sql) {
        List<String> out = new ArrayList<>();
        try (Statement s = c.createStatement();
                ResultSet rs = s.executeQuery("EXPLAIN " + sql)) {
            while (rs.next()) {
                out.add(rs.getString("table") + " | " + rs.getString("type") + " | " + rs.getString("key") + " | "
                        + rs.getString("rows") + " | " + rs.getString("Extra"));
            }
        } catch (SQLException e) {
            throw new IllegalStateException(sql, e);
        }
        return out;
    }

    /** EXPLAIN ANALYZE 의 줄들 (시간 칸은 지운다: 실행마다 달라서 비교를 흐린다) */
    public static List<String> analyze(Connection c, String sql) {
        List<String> out = new ArrayList<>();
        try (Statement s = c.createStatement();
                ResultSet rs = s.executeQuery("EXPLAIN ANALYZE " + sql)) {
            if (rs.next()) {
                for (String line : rs.getString(1).split("\n")) {
                    out.add(line.replaceAll("\\(cost=[^)]*\\) ", "")
                            .replaceAll("actual time=[0-9.]+\\.\\.[0-9.]+ ", ""));
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException(sql, e);
        }
        return out;
    }

    /** 첫 열(id)들 */
    public static List<Long> ids(Connection c, String sql) {
        List<Long> out = new ArrayList<>();
        try (Statement s = c.createStatement();
                ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                out.add(rs.getLong(1));
            }
        } catch (SQLException e) {
            throw new IllegalStateException(sql, e);
        }
        return out;
    }

    /** 첫 행의 문자열 칸들 */
    public static String[] row(Connection c, String sql) {
        try (Statement s = c.createStatement();
                ResultSet rs = s.executeQuery(sql)) {
            if (!rs.next()) {
                return null;
            }
            int n = rs.getMetaData().getColumnCount();
            String[] out = new String[n];
            for (int i = 0; i < n; i++) {
                out[i] = rs.getString(i + 1);
            }
            return out;
        } catch (SQLException e) {
            throw new IllegalStateException(sql, e);
        }
    }

    public static void exec(Connection c, String sql) {
        try (Statement s = c.createStatement()) {
            s.execute(sql);
        } catch (SQLException e) {
            throw new IllegalStateException(sql, e);
        }
    }
}
