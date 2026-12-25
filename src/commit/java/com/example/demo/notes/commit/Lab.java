package com.example.demo.notes.commit;

import java.util.LinkedHashMap;
import java.util.Map;
import javax.sql.DataSource;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 실험마다 쓰는 도구: JdbcTemplate · 트랜잭션 · 서버 카운터. */
final class Lab {

    final JdbcTemplate jdbc;
    final TransactionTemplate tx;
    final PlatformTransactionManager tm;
    final DataSource ds;

    Lab(ApplicationContext ctx) {
        this.jdbc = ctx.getBean(JdbcTemplate.class);
        this.tm = ctx.getBean(PlatformTransactionManager.class);
        this.tx = new TransactionTemplate(tm);
        this.ds = ctx.getBean(DataSource.class);
    }

    String serverSettings() {
        return jdbc.queryForObject(
                "SELECT CONCAT('MySQL ', VERSION(), ' · log_bin=', @@log_bin,"
                        + " ' · sync_binlog=', @@sync_binlog,"
                        + " ' · innodb_flush_log_at_trx_commit=', @@innodb_flush_log_at_trx_commit)",
                String.class);
    }

    void truncate() {
        jdbc.execute("TRUNCATE TABLE orders");
    }

    int count() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM orders", Integer.class);
    }

    void insert(int i) {
        jdbc.update("INSERT INTO orders (item, qty, note) VALUES (?, ?, ?)", "item-" + i, i % 10 + 1, NOTE);
    }

    static final String NOTE = "x".repeat(100);

    /** 서버가 센 횟수. 두 번 찍어 빼면 그 사이에 일어난 일이다. */
    /**
     * 앞 시나리오의 뒷정리(더티 페이지 flush)가 다음 측정에 섞이지 않게,
     * 더티 페이지가 100개 아래로 내려갈 때까지(최대 30초) 기다린다.
     */
    void settle() throws InterruptedException {
        long end = System.currentTimeMillis() + 30_000;
        while (System.currentTimeMillis() < end) {
            Long dirty = jdbc.query(
                    "SHOW GLOBAL STATUS LIKE 'Innodb_buffer_pool_pages_dirty'", rs -> rs.next() ? rs.getLong(2) : 0L);
            if (dirty != null && dirty < 100) {
                return;
            }
            Thread.sleep(200);
        }
    }

    Map<String, Long> counters() {
        Map<String, Long> m = new LinkedHashMap<>();
        jdbc.query(
                "SHOW GLOBAL STATUS WHERE Variable_name IN"
                        + " ('Innodb_os_log_fsyncs','Binlog_cache_disk_use','Com_insert')",
                rs -> {
                    m.put(rs.getString(1), rs.getLong(2));
                });
        jdbc.query(
                "SELECT IFNULL(SUM(COUNT_MISC),0), IFNULL(SUM(SUM_NUMBER_OF_BYTES_WRITE),0)"
                        + " FROM performance_schema.file_summary_by_event_name"
                        + " WHERE EVENT_NAME='wait/io/file/sql/binlog'",
                rs -> {
                    m.put("binlog_sync", rs.getLong(1));
                    m.put("binlog_bytes", rs.getLong(2));
                });
        return m;
    }

    static Map<String, Long> diff(Map<String, Long> a, Map<String, Long> b) {
        Map<String, Long> d = new LinkedHashMap<>();
        b.forEach((k, v) -> d.put(k, v - a.getOrDefault(k, 0L)));
        return d;
    }

    /** 한글을 2칸으로 세어 오른쪽을 공백으로 채운다(표 칸 맞추기). */
    static String pad(String s, int width) {
        int w = 0;
        for (char c : s.toCharArray()) {
            w += (c >= 0x1100
                            && (c <= 0x115F
                                    || (c >= 0x2E80 && c <= 0xA4CF)
                                    || (c >= 0xAC00 && c <= 0xD7A3)
                                    || (c >= 0xFF00 && c <= 0xFF60)))
                    ? 2
                    : 1;
        }
        return s + " ".repeat(Math.max(0, width - w));
    }

    static String ms(long nanos) {
        return String.format("%,.0f", nanos / 1e6);
    }
}
