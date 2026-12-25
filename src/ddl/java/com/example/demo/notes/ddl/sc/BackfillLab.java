package com.example.demo.notes.ddl.sc;

import com.example.demo.notes.ddl.common.Box;
import com.example.demo.notes.ddl.common.Lat;
import com.example.demo.notes.ddl.common.Load;
import com.example.demo.notes.ddl.common.Opt;
import com.example.demo.notes.ddl.common.Text;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.Statement;
import java.util.Set;

/**
 * D6. 새 열 채우기(backfill) — UPDATE 한 번 vs 나눠서.
 *
 * note 열을 INSTANT 로 더한 뒤 note = memo 로 100만 행을 채운다. 그동안 읽기 100 + 쓰기 50 회/초.
 * 조건: 한 문장 / 10,000행씩 / 1,000행씩 / 1,000행씩 + 배치 사이 20ms 쉼.
 * 쓰기는 무작위 행이라, 채우기가 잡은 행 락에 걸리면 기다린다(innodb_lock_wait_timeout 기본 50초).
 */
public final class BackfillLab {

    public static void run(Opt o) throws Exception {
        int rows = o.i("rows", 1_000_000);
        Set<String> only = Set.of(o.str("only", "1,2,3,4").split(","));
        Box.up();
        System.out.println("## D6 채우기 — 한 번에 vs 나눠서 (orders " + String.format("%,d", rows) + "행, 각 1회)");
        System.out.println("부하: 읽기 100 + 쓰기 50 회/초, 풀 10. 채우기는 3초에 시작.");
        System.out.println();
        int[] batch = {0, 10_000, 1_000, 1_000};
        int[] pause = {0, 0, 0, 20};
        String[] names = {"UPDATE 한 문장", "10,000행씩", "1,000행씩", "1,000행씩 + 20ms 쉼"};
        StringBuilder sum = new StringBuilder();
        for (int k = 0; k < 4; k++) {
            if (!only.contains(String.valueOf(k + 1))) {
                continue;
            }
            Box.seed(rows);
            Box.exec("ALTER TABLE orders ADD COLUMN note VARCHAR(50) NULL");
            final int b = batch[k];
            final int p = pause[k];
            long[] hist = {0};
            try (HikariDataSource ds = Box.pool(10)) {
                MdlLab.warm(ds);
                Load load = new Load(ds, 100, 50, rows);
                Load.Event e = load.at(3000, names[k], l -> {
                    try {
                        return fill(rows, b, p, hist);
                    } finally {
                        l.stopAtMs = l.nowMs() + 3000;
                    }
                });
                load.run(600_000, 90_000);
                Load.Stat in = load.stat(e.startMs, Math.max(e.endMs, e.startMs + 1));
                System.out.printf("### %d. %s%n", k + 1, names[k]);
                System.out.printf("  채우기: %.2f초 · %s · 한 트랜잭션이 잠근 행 최대 %,d%n", e.tookSec(), e.result, hist[0]);
                System.out.printf(
                        "  채우는 동안: 쓰기 %d번 p99 %s · 최대 %s / 읽기 p99 %s · 최대 %s · 실패 %s%n",
                        in.writes.count(),
                        Lat.ms(in.writes.pct(99)),
                        Lat.ms(in.writes.max()),
                        Lat.ms(in.reads.pct(99)),
                        Lat.ms(in.reads.max()),
                        in.errs);
                System.out.println("  " + load.sendCheck());
                load.timeline(2000, Math.min(e.endMs + 4000, 80_000), e.startMs, e.endMs);
                sum.append(Text.pad(names[k], 24))
                        .append(Text.rpad(String.format("%.1f초", e.tookSec()), 9))
                        .append(Text.rpad(Lat.ms(in.writes.pct(99)), 10))
                        .append(Text.rpad(Lat.ms(in.writes.max()), 10))
                        .append(Text.rpad(Lat.ms(in.reads.max()), 10))
                        .append(Text.rpad(String.valueOf(in.fail), 6))
                        .append(Text.rpad(String.format("%,d", hist[0]), 14))
                        .append('\n');
            }
            System.out.println();
        }
        System.out.println("### 요약 (채우는 동안)");
        System.out.println(Text.pad("방법", 24)
                + Text.rpad("시간", 9)
                + Text.rpad("쓰기 p99", 10)
                + Text.rpad("쓰기 최대", 10)
                + Text.rpad("읽기 최대", 10)
                + Text.rpad("실패", 6)
                + Text.rpad("잠근 행 최대", 14));
        System.out.print(sum);
    }

    /** batch 가 0 이면 한 문장. 한 트랜잭션이 잠근 행 수(innodb_trx.trx_rows_locked)의 최대를 함께 본다. */
    static String fill(int rows, int batch, int pauseMs, long[] histMax) throws Exception {
        var done = new java.util.concurrent.atomic.AtomicBoolean();
        Thread watch = Thread.ofPlatform().daemon(true).start(() -> {
            while (!done.get()) {
                histMax[0] = Math.max(
                        histMax[0],
                        Box.longValue("SELECT COALESCE(MAX(trx_rows_locked), 0) FROM information_schema.innodb_trx"));
                Box.sleep(200);
            }
        });
        long n = 0;
        int stmts = 0;
        try (Connection c = Box.connect();
                Statement s = c.createStatement()) {
            if (batch == 0) {
                n = s.executeUpdate("UPDATE orders SET note = memo");
                stmts = 1;
            } else {
                for (long lo = 1; lo <= rows; lo += batch) {
                    n += s.executeUpdate(
                            "UPDATE orders SET note = memo WHERE id >= " + lo + " AND id < " + (lo + batch));
                    stmts++;
                    if (pauseMs > 0) {
                        Box.sleep(pauseMs);
                    }
                }
            }
        } finally {
            done.set(true);
            watch.join();
        }
        return String.format("%,d행 · 문장 %,d개", n, stmts);
    }
}
