package com.example.demo.notes.writepath.common;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashMap;
import java.util.Map;

/**
 * 한 순간의 카운터 묶음. 두 Snap 의 차이(minus)로 구간 증가분을 본다.
 *
 * - InnoDB 상태 변수: 버퍼 풀 미스(디스크 읽기), 쓴 페이지, doublewrite, redo 바이트, 데이터 파일 바이트, fsync 수
 * - INNODB_METRICS: 페이지 분할 (기본 꺼짐 — enableSplitCounter 로 켠다)
 * - VM 디스크(/dev/vdb): 쓰기 섹터 · FLUSH (VM 전체 합계, named volume 일 때만 뜻이 있다)
 */
public record Snap(
        long nanos,
        long bpReads,
        long bpReadRequests,
        long pagesWritten,
        long dblwrPages,
        long redoBytes,
        long dataBytes,
        long dataFsyncs,
        long splits,
        long vdbWrites,
        long vdbSectors,
        long vdbFlushes) {

    public static final String[] STATUS = {
        "Innodb_buffer_pool_reads",
        "Innodb_buffer_pool_read_requests",
        "Innodb_pages_written",
        "Innodb_dblwr_pages_written",
        "Innodb_os_log_written",
        "Innodb_data_written",
        "Innodb_data_fsyncs"
    };

    public static void enableSplitCounter(Connection c) throws SQLException {
        try (Statement st = c.createStatement()) {
            st.execute("SET GLOBAL innodb_monitor_enable = 'index_page_splits'");
        }
    }

    public static Snap take(Connection c, Box box) throws SQLException {
        Map<String, Long> m = new HashMap<>();
        try (Statement st = c.createStatement()) {
            try (ResultSet rs = st.executeQuery(
                    "SHOW GLOBAL STATUS WHERE Variable_name IN ('" + String.join("','", STATUS) + "')")) {
                while (rs.next()) {
                    m.put(rs.getString(1), rs.getLong(2));
                }
            }
            try (ResultSet rs = st.executeQuery(
                    "SELECT COUNT FROM information_schema.INNODB_METRICS WHERE NAME = 'index_page_splits'")) {
                m.put("splits", rs.next() ? rs.getLong(1) : 0);
            }
        }
        long[] d = box == null ? new long[3] : box.vdb();
        return new Snap(
                System.nanoTime(),
                m.get(STATUS[0]),
                m.get(STATUS[1]),
                m.get(STATUS[2]),
                m.get(STATUS[3]),
                m.get(STATUS[4]),
                m.get(STATUS[5]),
                m.get(STATUS[6]),
                m.get("splits"),
                d[0],
                d[1],
                d[2]);
    }

    public Snap minus(Snap o) {
        return new Snap(
                nanos - o.nanos,
                bpReads - o.bpReads,
                bpReadRequests - o.bpReadRequests,
                pagesWritten - o.pagesWritten,
                dblwrPages - o.dblwrPages,
                redoBytes - o.redoBytes,
                dataBytes - o.dataBytes,
                dataFsyncs - o.dataFsyncs,
                splits - o.splits,
                vdbWrites - o.vdbWrites,
                vdbSectors - o.vdbSectors,
                vdbFlushes - o.vdbFlushes);
    }

    public double seconds() {
        return nanos / 1e9;
    }
}
