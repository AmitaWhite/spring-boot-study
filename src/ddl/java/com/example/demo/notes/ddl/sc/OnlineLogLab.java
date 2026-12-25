package com.example.demo.notes.ddl.sc;

import com.example.demo.notes.ddl.common.Box;
import com.example.demo.notes.ddl.common.Lat;
import com.example.demo.notes.ddl.common.Load;
import com.example.demo.notes.ddl.common.Opt;
import com.zaxxer.hikari.HikariDataSource;

/**
 * D4. 온라인 재구성 도중의 쓰기는 따로 적어 뒀다가 마지막에 반영한다(online alter log).
 * 그 기록이 innodb_online_alter_log_max_size 를 넘으면, 다 해 놓은 ALTER 가 마지막에 실패한다.
 *
 * 테이블 재구성(ADD COLUMN …, ALGORITHM=INPLACE) 동안 쓰기(연속 span 행 UPDATE) rate 회/초를 보낸다.
 * 기록은 innodb_sort_buffer_size(1MB) 단위로 임시 파일에 내려가며 그때 한도와 비교되는 것으로 보인다:
 * 한 행 UPDATE 1,000회/초로는 64KB 한도로도 실패하지 않았다(기록이 1MB 를 못 넘음).
 * 조건: 기본 128MB / 1MB / 64KB(설정할 수 있는 최소).
 */
public final class OnlineLogLab {

    public static void run(Opt o) throws Exception {
        int rows = o.i("rows", 1_000_000);
        int rate = o.i("rate", 200);
        int span = o.i("span", 20);
        Box.up();
        System.out.println("## D4 온라인 재구성 중 쓰기 기록의 한도 (orders " + String.format("%,d", rows) + "행, 각 1회)");
        System.out.println("쓰기(UPDATE 연속 " + span + "행 — 배치 작업 흉내) " + rate
                + "회/초 동안 3초에 ALTER TABLE orders ADD COLUMN note …, ALGORITHM=INPLACE");
        System.out.println();
        long[] sizes = {134_217_728L, 1_048_576L, 65_536L};
        String[] names = {"기본 128MB", "1MB", "64KB (최소)"};
        java.util.Set<String> pick = java.util.Set.of(o.str("limits", "0,1,2").split(","));
        for (int k = 0; k < sizes.length; k++) {
            if (!pick.contains(String.valueOf(k))) {
                continue;
            }
            Box.seed(rows);
            Box.exec("SET GLOBAL innodb_online_alter_log_max_size = " + sizes[k]);
            try (HikariDataSource ds = Box.pool(10)) {
                MdlLab.warm(ds);
                Load load = new Load(ds, 0, rate, rows);
                load.writeSpan = span;
                Load.Event e = load.at(3000, "ALTER INPLACE", l -> {
                    try {
                        return MdlLab.ddl("ALTER TABLE orders ADD COLUMN note VARCHAR(20) NULL, ALGORITHM=INPLACE", 0);
                    } finally {
                        l.stopAtMs = l.nowMs() + 3000;
                    }
                });
                load.run(300_000, 60_000);
                Load.Stat in = load.stat(e.startMs, Math.max(e.endMs, e.startMs + 1));
                System.out.printf("### innodb_online_alter_log_max_size = %s%n", names[k]);
                System.out.printf("  ALTER: %.2f초 뒤 %s%n", e.tookSec(), e.result);
                System.out.printf(
                        "  ALTER 동안 쓰기 %d번 · 성공 %s · p99 %s · 최대 %s · 실패 %s%n",
                        in.count(), in.okPct(), Lat.ms(in.writes.pct(99)), Lat.ms(in.writes.max()), in.errs);
                System.out.println("  note 열이 생겼나? " + Box.hasColumn("note"));
                System.out.println("  " + load.sendCheck());
            }
        }
        Box.exec("SET GLOBAL innodb_online_alter_log_max_size = 134217728");
    }
}
