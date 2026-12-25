package com.example.demo.notes.ddl.sc;

import com.example.demo.notes.ddl.common.Box;
import com.example.demo.notes.ddl.common.Lat;
import com.example.demo.notes.ddl.common.Load;
import com.example.demo.notes.ddl.common.Opt;
import com.example.demo.notes.ddl.common.Text;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Set;

/**
 * D2. ALTER 마다 MySQL 이 고르는 방법(INSTANT · INPLACE · COPY)과 그동안 읽기 · 쓰기가 받는 영향.
 *
 * 1) 고르기: 10행짜리 orders_probe 에 ALGORITHM=INSTANT → INPLACE, LOCK=NONE → INPLACE, LOCK=SHARED → COPY 순으로
 *    걸어 보고 처음 받아 준 것을 적는다(가능한 가장 가벼운 방법. ALGORITHM 을 안 적으면 MySQL 이 이걸 고른다).
 * 2) 재기: orders 100만 행을 새로 만들고, 읽기 100 + 쓰기 50 회/초를 보내며 3초에 ALGORITHM 없이 ALTER 를 건다.
 *    끝나고 3초 뒤 부하를 멈춘다.
 */
public final class AlgoLab {

    record Op(String key, String name, String ddl) {}

    static final Op[] OPS = {
        new Op("add", "열 추가 (끝에)", "ALTER TABLE %s ADD COLUMN note VARCHAR(20) NULL"),
        new Op("addmid", "열 추가 (중간에, AFTER user_id)", "ALTER TABLE %s ADD COLUMN note VARCHAR(20) NULL AFTER user_id"),
        new Op("addnn", "열 추가 NOT NULL DEFAULT", "ALTER TABLE %s ADD COLUMN region VARCHAR(10) NOT NULL DEFAULT 'KR'"),
        new Op("index", "보조 인덱스 추가", "ALTER TABLE %s ADD INDEX idx_status (status)"),
        new Op("dropidx", "보조 인덱스 삭제", "ALTER TABLE %s DROP INDEX idx_user_created"),
        new Op("varchar60", "VARCHAR(50→60) 늘리기 (최대 240바이트)", "ALTER TABLE %s MODIFY memo VARCHAR(60) NOT NULL"),
        new Op("varchar70", "VARCHAR(50→70) 늘리기 (최대 280바이트)", "ALTER TABLE %s MODIFY memo VARCHAR(70) NOT NULL"),
        new Op("bigint", "INT → BIGINT", "ALTER TABLE %s MODIFY amount BIGINT NOT NULL"),
        new Op("nullable", "NOT NULL → NULL 허용", "ALTER TABLE %s MODIFY memo VARCHAR(50) NULL"),
        new Op("dropcol", "열 삭제", "ALTER TABLE %s DROP COLUMN memo"),
        new Op("rename", "열 이름 바꾸기", "ALTER TABLE %s RENAME COLUMN memo TO note"),
        new Op("rebuild", "테이블 다시 만들기 (ENGINE=InnoDB)", "ALTER TABLE %s ENGINE=InnoDB"),
    };

    static final String[] TRY = {
        ", ALGORITHM=INSTANT", ", ALGORITHM=INPLACE, LOCK=NONE", ", ALGORITHM=INPLACE, LOCK=SHARED", ", ALGORITHM=COPY"
    };
    static final String[] TRY_NAME = {"INSTANT", "INPLACE (읽기·쓰기 허용)", "INPLACE (쓰기 막음)", "COPY"};

    public static void run(Opt o) throws Exception {
        int rows = o.i("rows", 1_000_000);
        Set<String> only = o.has("only") ? Set.of(o.str("only", "").split(",")) : null;
        double wrate = o.i("wrate", 50); // 검토 뒤 확인: 0 이면 읽기만
        boolean tl = o.has("tl"); // 검토 뒤 확인: 1초 창 시간선(MDL 대기 · 풀 대기)
        String warmup = o.has("warmup")
                ? "ALTER TABLE orders ADD COLUMN w0 INT NULL, ALGORITHM=INSTANT"
                : ""; // 검토 뒤 확인: 측정 전에 INSTANT 를 한 번 걸어 "시드 직후 첫 DDL" 을 빼 본다
        Box.up();
        if (o.str("ahi", "").equals("off")) {
            Box.exec("SET GLOBAL innodb_adaptive_hash_index = OFF");
            System.out.println("innodb_adaptive_hash_index = OFF");
        }
        System.out.println("## D2 ALTER 마다 고르는 방법과 영향 (orders " + String.format("%,d", rows) + "행, 각 1회)");
        System.out.println("부하: 읽기 100 + 쓰기 50 회/초, 풀 10. ALTER 는 3초에 ALGORITHM 없이.");
        System.out.println();
        StringBuilder table = new StringBuilder();
        for (Op op : OPS) {
            if (only != null && !only.contains(op.key)) {
                continue;
            }
            String algo = probe(op);
            Box.seed(rows);
            if (!warmup.isEmpty()) {
                System.out.println("  측정 전 DDL: " + warmup + " → " + MdlLab.ddl(warmup, 0));
            }
            try (HikariDataSource ds = Box.pool(10)) {
                MdlLab.warm(ds);
                Load load = new Load(ds, 100, wrate, rows);
                Load.Event e = load.at(3000, op.name, l -> {
                    String r = MdlLab.ddl(String.format(op.ddl, "orders"), 0);
                    l.stopAtMs = l.nowMs() + 3000;
                    return r;
                });
                load.run(300_000, 60_000);
                long from = e.startMs;
                long to = Math.max(e.endMs, from + 1);
                Load.Stat in = load.stat(from, to);
                Load.Stat before = load.stat(0, 3000);
                String took = String.format("%.2f초", e.tookSec());
                System.out.printf("### %s — %s%n", op.name, String.format(op.ddl, "orders"));
                System.out.printf("  가장 가벼운 방법: %s · 걸린 시간 %s · %s%n", algo, took, e.result);
                System.out.printf(
                        "  ALTER 전 3초: 쓰기 p99 %s · 최대 %s / 읽기 최대 %s%n",
                        Lat.ms(before.writes.pct(99)), Lat.ms(before.writes.max()), Lat.ms(before.reads.max()));
                System.out.printf(
                        "  ALTER 동안: 요청 %d · 성공 %s · 쓰기 p99 %s · 최대 %s / 읽기 p99 %s · 최대 %s · 실패 %s%n",
                        in.count(),
                        in.okPct(),
                        in.writes.count() == 0 ? "-" : Lat.ms(in.writes.pct(99)),
                        in.writes.count() == 0 ? "-" : Lat.ms(in.writes.max()),
                        in.reads.count() == 0 ? "-" : Lat.ms(in.reads.pct(99)),
                        in.reads.count() == 0 ? "-" : Lat.ms(in.reads.max()),
                        in.errs);
                if (tl) {
                    load.timeline(1000, to + 3000, from, to);
                }
                System.out.println("  " + load.sendCheck());
                table.append(Text.pad(op.name, 40))
                        .append(Text.pad(algo, 26))
                        .append(Text.rpad(took, 9))
                        .append(Text.rpad(in.writes.count() == 0 ? "-" : Lat.ms(in.writes.max()), 10))
                        .append(Text.rpad(in.reads.count() == 0 ? "-" : Lat.ms(in.reads.max()), 10))
                        .append("  ")
                        .append(e.result.replace("성공 ", ""))
                        .append('\n');
            }
        }
        System.out.println();
        System.out.println("### 요약 (ALTER 동안 쓰기 · 읽기의 최대 지연)");
        System.out.println(Text.pad("ALTER", 40)
                + Text.pad("가장 가벼운 방법", 26)
                + Text.rpad("시간", 9)
                + Text.rpad("쓰기 최대", 10)
                + Text.rpad("읽기 최대", 10));
        System.out.print(table);
    }

    /** 10행짜리 표에 가벼운 방법부터 걸어 보고 처음 받아 준 것. */
    static String probe(Op op) throws SQLException {
        try (Connection c = Box.connect();
                Statement s = c.createStatement()) {
            for (int k = 0; k < TRY.length; k++) {
                s.execute("DROP TABLE IF EXISTS orders_probe");
                s.execute("""
                        CREATE TABLE orders_probe (
                          id BIGINT NOT NULL PRIMARY KEY,
                          user_id BIGINT NOT NULL,
                          status VARCHAR(20) NOT NULL,
                          amount INT NOT NULL,
                          memo VARCHAR(50) NOT NULL,
                          created_at DATETIME(6) NOT NULL,
                          KEY idx_user_created (user_id, created_at)
                        ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4""");
                s.execute("INSERT INTO orders_probe VALUES (1, 1, 'PAID', 1000, 'm', NOW(6))");
                try {
                    s.execute(String.format(op.ddl, "orders_probe") + TRY[k]);
                    s.execute("DROP TABLE orders_probe");
                    return TRY_NAME[k];
                } catch (SQLException e) {
                    // 다음으로 무거운 방법
                }
            }
            s.execute("DROP TABLE IF EXISTS orders_probe");
            return "?";
        }
    }
}
