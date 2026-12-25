package com.example.demo.notes.ddl.sc;

import com.example.demo.notes.ddl.common.Box;
import com.example.demo.notes.ddl.common.Lat;
import com.example.demo.notes.ddl.common.Load;
import com.example.demo.notes.ddl.common.Opt;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * D3. INSTANT 에는 횟수 제한이 있다.
 *
 * 열 추가 · 삭제를 ALGORITHM=INSTANT 로 거듭하면 행 버전(TOTAL_ROW_VERSIONS)이 하나씩 쌓이고,
 * 한도(MySQL 8.0 은 64)에 닿으면 INSTANT 가 거절된다. 그때 ALGORITHM 을 안 적은 ALTER 는 어떻게 되나.
 */
public final class InstantLab {

    public static void run(Opt o) throws Exception {
        int rows = o.i("rows", 1_000_000);
        Box.up();
        Box.seed(rows);
        System.out.println("## D3 INSTANT 횟수 제한 (orders " + String.format("%,d", rows) + "행, 1회)");
        int n = 0;
        String err = null;
        long t0 = System.nanoTime();
        try (Connection c = Box.connect();
                Statement s = c.createStatement()) {
            while (n < 200) {
                String col = "c" + n;
                try {
                    s.execute("ALTER TABLE orders ADD COLUMN " + col + " INT NULL, ALGORITHM=INSTANT");
                } catch (SQLException e) {
                    err = Load.oneLine(e);
                    break;
                }
                n++;
                s.execute("ALTER TABLE orders DROP COLUMN " + col + ", ALGORITHM=INSTANT");
                n++;
                if (n % 16 == 0) {
                    System.out.printf("  INSTANT %d번 뒤 TOTAL_ROW_VERSIONS = %d%n", n, versions());
                }
            }
        }
        System.out.printf(
                "  INSTANT 를 %d번 했다(추가 · 삭제 번갈아, %.2f초). TOTAL_ROW_VERSIONS = %d%n",
                n, (System.nanoTime() - t0) / 1e9, versions());
        System.out.println("  다음 INSTANT: " + err);
        System.out.println();
        System.out.println("  이제 ALGORITHM 을 적지 않고 같은 열 추가를 건다. 읽기 100 + 쓰기 50 회/초 부하 중.");
        try (HikariDataSource ds = Box.pool(10)) {
            MdlLab.warm(ds);
            Load load = new Load(ds, 100, 50, rows);
            Load.Event e = load.at(3000, "열 추가(ALGORITHM 없음)", l -> {
                String r = MdlLab.ddl("ALTER TABLE orders ADD COLUMN note VARCHAR(20) NULL", 0);
                l.stopAtMs = l.nowMs() + 3000;
                return r;
            });
            load.run(300_000, 60_000);
            Load.Stat in = load.stat(e.startMs, Math.max(e.endMs, e.startMs + 1));
            System.out.printf(
                    "  결과: %s · 걸린 시간 %.2f초 · 뒤의 TOTAL_ROW_VERSIONS = %d%n", e.result, e.tookSec(), versions());
            System.out.printf(
                    "  ALTER 동안 쓰기 최대 %s · 읽기 최대 %s · 실패 %s%n",
                    in.writes.count() == 0 ? "-" : Lat.ms(in.writes.max()),
                    in.reads.count() == 0 ? "-" : Lat.ms(in.reads.max()),
                    in.errs);
            System.out.println("  " + load.sendCheck());
        }
        System.out.println();
        System.out.println("  비교: 행 버전이 0 인 표에 같은 열 추가");
        Box.exec("ALTER TABLE orders DROP COLUMN note");
        Box.exec("ALTER TABLE orders ENGINE=InnoDB");
        System.out.printf("  다시 만든 뒤 TOTAL_ROW_VERSIONS = %d%n", versions());
        System.out.println("  " + MdlLab.ddl("ALTER TABLE orders ADD COLUMN note VARCHAR(20) NULL", 0));
    }

    static long versions() {
        return Box.longValue(
                "SELECT total_row_versions FROM information_schema.innodb_tables " + "WHERE name = 'ddllab/orders'");
    }
}
