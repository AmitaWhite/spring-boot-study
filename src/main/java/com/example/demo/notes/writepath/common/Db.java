package com.example.demo.notes.writepath.common;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/** 서버 상태를 읽고 바꾸는 작은 도우미. */
public final class Db {

    private Db() {}

    public static void exec(Connection c, String sql) throws SQLException {
        try (Statement st = c.createStatement()) {
            st.execute(sql);
        }
    }

    public static long one(Connection c, String sql) throws SQLException {
        try (Statement st = c.createStatement();
                ResultSet rs = st.executeQuery(sql)) {
            return rs.next() ? rs.getLong(1) : 0;
        }
    }

    public static String str(Connection c, String sql) throws SQLException {
        try (Statement st = c.createStatement();
                ResultSet rs = st.executeQuery(sql)) {
            return rs.next() ? rs.getString(1) : null;
        }
    }

    public static long status(Connection c, String name) throws SQLException {
        try (Statement st = c.createStatement();
                ResultSet rs = st.executeQuery("SHOW GLOBAL STATUS LIKE '" + name + "'")) {
            return rs.next() ? rs.getLong(2) : 0;
        }
    }

    /**
     * 더티 페이지를 모두 디스크로 내보낸 뒤 돌아온다(최대 waitSec 초).
     * 적재 직후에 카운터를 읽으면 아직 안 내려간 페이지만큼 쓰기 바이트가 덜 잡히기 때문이다.
     * 돌아온 뒤에는 원래 설정(90 · 10)으로 되돌린다. 기다린 초를 돌려준다(못 비우면 음수).
     */
    public static double flushDirty(Connection c, int waitSec) throws SQLException {
        long t0 = System.nanoTime();
        exec(c, "SET GLOBAL innodb_max_dirty_pages_pct_lwm = 0");
        exec(c, "SET GLOBAL innodb_max_dirty_pages_pct = 0");
        boolean clean = false;
        while (System.nanoTime() - t0 < waitSec * 1_000_000_000L) {
            if (status(c, "Innodb_buffer_pool_pages_dirty") == 0) {
                clean = true;
                break;
            }
            Box.sleep(200);
        }
        exec(c, "SET GLOBAL innodb_max_dirty_pages_pct = 90");
        exec(c, "SET GLOBAL innodb_max_dirty_pages_pct_lwm = 10");
        double s = (System.nanoTime() - t0) / 1e9;
        return clean ? s : -s;
    }

    /** 버퍼 풀에 올라와 있는 이 표 인덱스의 페이지 [페이지 수, 데이터 바이트 합, 레코드 수 합]. */
    public static long[] resident(Connection c, String table, String index) throws SQLException {
        try (Statement st = c.createStatement();
                ResultSet rs =
                        st.executeQuery("SELECT COUNT(*), COALESCE(SUM(DATA_SIZE), 0), COALESCE(SUM(NUMBER_RECORDS), 0)"
                                + " FROM information_schema.INNODB_BUFFER_PAGE WHERE PAGE_TYPE = 'INDEX'"
                                + " AND TABLE_NAME = '`wp`.`" + table + "`' AND INDEX_NAME = '" + index + "'")) {
            rs.next();
            return new long[] {rs.getLong(1), rs.getLong(2), rs.getLong(3)};
        }
    }

    /** ANALYZE 뒤 통계 [n_leaf_pages, size(페이지)]. */
    public static long[] indexStats(Connection c, String table, String index) throws SQLException {
        exec(c, "ANALYZE TABLE " + table);
        long leaf = one(
                c,
                "SELECT stat_value FROM mysql.innodb_index_stats WHERE database_name = 'wp'" + " AND table_name = '"
                        + table + "' AND index_name = '" + index + "' AND stat_name = 'n_leaf_pages'");
        long size = one(
                c,
                "SELECT stat_value FROM mysql.innodb_index_stats WHERE database_name = 'wp'" + " AND table_name = '"
                        + table + "' AND index_name = '" + index + "' AND stat_name = 'size'");
        return new long[] {leaf, size};
    }

    /** .ibd 파일 크기(바이트). */
    public static long fileSize(Connection c, String table) throws SQLException {
        return one(c, "SELECT FILE_SIZE FROM information_schema.INNODB_TABLESPACES WHERE NAME = 'wp/" + table + "'");
    }

    /** performance_schema: 이 표 파일 읽기 한 번의 평균 지연(µs)과 횟수. */
    public static double[] fileReadLatency(Connection c, String table) throws SQLException {
        try (Statement st = c.createStatement();
                ResultSet rs = st.executeQuery(
                        "SELECT COUNT_READ, SUM_TIMER_READ FROM performance_schema.file_summary_by_instance"
                                + " WHERE FILE_NAME LIKE '%/wp/" + table + ".ibd'")) {
            if (!rs.next() || rs.getLong(1) == 0) {
                return new double[] {0, 0};
            }
            return new double[] {rs.getLong(2) / 1e6 / rs.getLong(1), rs.getLong(1)};
        }
    }
}
