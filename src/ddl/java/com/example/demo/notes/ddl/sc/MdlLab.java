package com.example.demo.notes.ddl.sc;

import com.example.demo.notes.ddl.common.Box;
import com.example.demo.notes.ddl.common.Lat;
import com.example.demo.notes.ddl.common.Load;
import com.example.demo.notes.ddl.common.Opt;
import com.example.demo.notes.ddl.common.Text;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.Statement;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.function.Consumer;

/**
 * D1. 메타데이터 락(MDL) 대기열 — "0.06초짜리 ALTER 가 서비스를 세운다".
 *
 * 앱 흉내 부하(읽기 100 + 쓰기 20 회/초, 풀 10)를 40초 보내며, 정해 둔 시각에
 * - 긴 트랜잭션: BEGIN; SELECT … WHERE id = 1; 그리고 아무것도 안 하고 있다가 COMMIT
 * - ALTER TABLE orders ADD COLUMN …(INSTANT) 를 건다.
 *
 * 조건:
 *  1 ALTER 만 (10초)
 *  2 긴 트랜잭션만 (5~30초)
 *  3 긴 트랜잭션(5~30초) + ALTER(10초) — lock_wait_timeout 기본(1년)
 *  4 3 과 같지만 ALTER 세션의 lock_wait_timeout = 3초
 *  5 4 를 5초 쉬고 되풀이(성공할 때까지)
 *  6 INPLACE 재구성 ALTER(5초) 도중에 긴 트랜잭션이 시작(6~30초)
 */
public final class MdlLab {

    static final int ROWS = 1_000_000;

    public static void run(Opt o) throws Exception {
        int rows = o.i("rows", ROWS);
        Set<String> only = Set.of(o.str("only", "1,2,3,4,5,6").split(","));
        final int c6t = o.i("c6t", 0); // 검토 뒤 확인: 조건 6 의 ALTER 에 lock_wait_timeout(초). 0 이면 기본
        Box.up();
        System.out.println("## D1 메타데이터 락 대기열 (orders " + String.format("%,d", rows) + "행, 각 1회)");
        System.out.println("부하: 읽기 100 + 쓰기 20 회/초, 서버 스레드 200, 커넥션 풀 10, 쿼리 타임아웃 없음. 40초.");
        System.out.println();
        Box.seed(rows);
        String alter = "ALTER TABLE orders ADD COLUMN note VARCHAR(20) NULL";
        String[] names = {
            "",
            "ALTER 만",
            "긴 트랜잭션만",
            "긴 트랜잭션 + ALTER",
            "긴 트랜잭션 + ALTER (lock_wait_timeout 3초)",
            "긴 트랜잭션 + ALTER (3초 타임아웃, 5초마다 다시)",
            "INPLACE 재구성 도중 긴 트랜잭션 시작"
        };
        StringBuilder summary = new StringBuilder();
        for (int k = 1; k <= 6; k++) {
            if (!only.contains(String.valueOf(k))) {
                continue;
            }
            if (Box.hasColumn("note")) {
                Box.exec("ALTER TABLE orders DROP COLUMN note");
            }
            System.out.println("### " + k + ". " + names[k]);
            final int cond = k;
            try (HikariDataSource ds = Box.pool(10)) {
                warm(ds);
                Load load = new Load(ds, 100, 20, rows);
                LongTx tx = new LongTx();
                long txFrom = cond == 6 ? 6000 : 5000;
                if (cond >= 2) {
                    load.at(txFrom, "긴 트랜잭션 시작", l -> tx.begin());
                    load.at(30_000, "긴 트랜잭션 COMMIT", l -> tx.commit());
                }
                Load.Event ddl = null;
                if (cond == 1 || cond == 3) {
                    ddl = load.at(10_000, "ALTER", l -> ddl(alter, 0));
                } else if (cond == 4) {
                    ddl = load.at(10_000, "ALTER", l -> ddl(alter, 3));
                } else if (cond == 5) {
                    ddl = load.at(10_000, "ALTER(되풀이)", l -> retry(l, alter));
                } else if (cond == 6) {
                    ddl = load.at(5_000, "ALTER INPLACE", l -> ddl(alter + ", ALGORITHM=INPLACE", c6t));
                }
                if (cond == 3) {
                    load.at(15_000, "진단", l -> diagnose());
                }
                load.run(40_000, 60_000);
                for (Load.Event e : load.events) {
                    System.out.printf(
                            "  %-6s %s → %s초 %s%n",
                            (e.atMs / 1000) + "초",
                            e.name,
                            e.endMs < 0 ? "?" : String.format("%.2f", e.endMs / 1000.0),
                            e.result);
                }
                long mFrom = ddl != null ? ddl.atMs : txFrom;
                long mTo = ddl != null && ddl.endMs > 0 ? Math.max(ddl.endMs, mFrom + 1) : 30_000;
                if (cond == 2) {
                    mTo = 30_000;
                }
                load.timeline(2000, 42_000, mFrom, mTo);
                Load.Stat all = load.stat(0, 40_000);
                Load.Stat in = load.stat(mFrom, Math.max(mTo, mFrom + 1000));
                System.out.printf(
                        "  전체 %d 요청: 성공 %s · p99 %s · 최대 %s · 동시 최대 %d · 실패 %s · 미완료 %d%n",
                        all.count(),
                        all.okPct(),
                        Lat.ms(all.all.pct(99)),
                        Lat.ms(all.all.max()),
                        load.maxInFlight.get(),
                        all.errs,
                        load.incomplete);
                System.out.println("  " + load.sendCheck());
                summary.append(Text.pad(k + ". " + names[k], 50))
                        .append(Text.rpad(Lat.ms(all.all.pct(99)), 10))
                        .append(Text.rpad(Lat.ms(all.all.max()), 10))
                        .append(Text.rpad(String.valueOf(load.mdlMax(0, 45_000)), 6))
                        .append(Text.rpad(ddl == null ? "-" : String.format("%.2f초", ddl.tookSec()), 10))
                        .append("  ")
                        .append(ddl == null ? "" : ddl.result)
                        .append('\n');
                tx.close();
            }
            System.out.println();
        }
        System.out.println("### 요약");
        System.out.println(Text.pad("조건", 50)
                + Text.rpad("p99", 10)
                + Text.rpad("최대", 10)
                + Text.rpad("MDL", 6)
                + Text.rpad("ALTER", 10));
        System.out.print(summary);
    }

    static void warm(HikariDataSource ds) throws Exception {
        try (Connection c = ds.getConnection();
                Statement s = c.createStatement()) {
            s.executeQuery("SELECT COUNT(*) FROM orders WHERE id < 1000").close();
        }
    }

    /** sec > 0 이면 그 세션의 lock_wait_timeout 을 sec 초로. */
    static String ddl(String sql, int sec) throws Exception {
        try (Connection c = Box.connect();
                Statement s = c.createStatement()) {
            if (sec > 0) {
                s.execute("SET SESSION lock_wait_timeout = " + sec);
            }
            long t0 = System.nanoTime();
            int n = s.executeUpdate(sql);
            return String.format("성공 (%.3f초, 영향 행 %d)", (System.nanoTime() - t0) / 1e9, n);
        }
    }

    static String retry(Load l, String sql) throws Exception {
        int tries = 0;
        while (true) {
            tries++;
            try {
                String r = ddl(sql, 3);
                return tries + "번째 시도에 " + r;
            } catch (java.sql.SQLException e) {
                System.out.printf("    %.1f초: %d번째 시도 실패 — %s%n", l.nowMs() / 1000.0, tries, Load.oneLine(e));
                Box.sleep(5000);
            }
        }
    }

    /** 대기열을 만든 범인을 찾는 쿼리 세 가지. */
    static String diagnose() throws Exception {
        try (Connection c = Box.connect()) {
            System.out.println("    -- 15초: performance_schema.metadata_locks (orders, 종류 · 상태별 수)");
            print(
                    c,
                    "SELECT lock_type, lock_status, COUNT(*) AS n FROM performance_schema.metadata_locks "
                            + "WHERE object_schema = 'ddllab' AND object_name = 'orders' GROUP BY lock_type, lock_status "
                            + "ORDER BY lock_status, lock_type",
                    s -> System.out.println("    " + s));
            System.out.println("    -- 15초: processlist 상태별 수");
            print(
                    c,
                    "SELECT state, command, COUNT(*) AS n FROM information_schema.processlist "
                            + "WHERE db = 'ddllab' GROUP BY state, command ORDER BY n DESC",
                    s -> System.out.println("    " + s));
            System.out.println("    -- 15초: sys.schema_table_lock_waits (첫 줄)");
            print(
                    c,
                    "SELECT waiting_pid, LEFT(waiting_query, 40) AS waiting_query, waiting_lock_type, blocking_pid, "
                            + "blocking_lock_type, sql_kill_blocking_connection FROM sys.schema_table_lock_waits "
                            + "WHERE waiting_query LIKE 'ALTER%' AND blocking_pid <> waiting_pid LIMIT 1",
                    s -> System.out.println("    " + s));
            System.out.println("    -- 15초: information_schema.innodb_trx (5초 넘은 트랜잭션)");
            print(
                    c,
                    "SELECT trx_mysql_thread_id, trx_state, TIMESTAMPDIFF(SECOND, trx_started, NOW()) AS sec, "
                            + "trx_query FROM information_schema.innodb_trx WHERE trx_started < NOW() - INTERVAL 5 SECOND",
                    s -> System.out.println("    " + s));
        }
        return "출력함";
    }

    static void print(Connection c, String sql, Consumer<String> out) throws Exception {
        List<String> r = Box.rows(c, sql);
        r.forEach(out);
        if (r.isEmpty()) {
            out.accept("(없음)");
        }
    }

    /** BEGIN; SELECT 한 행; … COMMIT 을 다른 스레드에서 열고 닫는 세션. */
    static final class LongTx implements AutoCloseable {
        private Connection c;
        private final CountDownLatch opened = new CountDownLatch(1);

        String begin() throws Exception {
            c = Box.connect();
            c.setAutoCommit(false);
            try (Statement s = c.createStatement()) {
                s.executeQuery("SELECT id, amount FROM orders WHERE id = 1").close();
            }
            opened.countDown();
            return "SELECT 한 행 뒤 대기";
        }

        String commit() throws Exception {
            opened.await();
            long t0 = System.nanoTime();
            c.commit();
            return String.format("COMMIT (%.3f초)", (System.nanoTime() - t0) / 1e9);
        }

        @Override
        public void close() throws Exception {
            if (c != null) {
                c.close();
            }
        }
    }
}
