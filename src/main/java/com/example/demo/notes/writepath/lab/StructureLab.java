package com.example.demo.notes.writepath.lab;

import com.example.demo.notes.writepath.common.Box;
import com.example.demo.notes.writepath.common.Db;
import com.example.demo.notes.writepath.common.Ids;
import com.example.demo.notes.writepath.common.Loader;
import com.example.demo.notes.writepath.common.Opt;
import com.example.demo.notes.writepath.common.Snap;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;

/**
 * (1) 구조 — 다 메모리에 들어갈 때, PK 종류마다 페이지가 얼마나 차고 인덱스가 얼마나 커지나.
 *
 * 버퍼 풀 1GB. PK 다섯 가지 × 100만 행(기본), 보조 인덱스 (user_id) 포함.
 * 한 컨테이너에서 PK 순서대로 표를 만들고 넣고, 더티 페이지를 다 내보낸 뒤 재고, 표를 지운다.
 */
public final class StructureLab {

    public static void run(Opt opt) throws Exception {
        int rows = opt.i("rows", 1_000_000);
        List<Ids> kinds = kinds(opt.str("kinds", "ai,tsid,v7,v4,v4char"));
        long seed = opt.i("seed", 29);
        System.out.printf("%n== structure — PK 종류별 페이지 채움 · 인덱스 크기 (버퍼 풀 1GB, %,d행)%n", rows);
        List<String[]> table = new ArrayList<>();
        try (Box box = Box.start(Box.Storage.VOLUME, "--innodb-buffer-pool-size=1G");
                Connection c = box.connect()) {
            Snap.enableSplitCounter(c);
            System.out.printf("   버퍼 풀 %,d MB%n", Db.one(c, "SELECT @@innodb_buffer_pool_size") >> 20);
            for (Ids kind : kinds) {
                String t = "t_" + kind.name().toLowerCase();
                Loader.createTable(c, t, kind, true);
                c.setAutoCommit(false);
                Ids.Gen gen = kind.gen(seed);
                Snap s0 = Snap.take(c, box);
                long t0 = System.nanoTime();
                for (int done = 0; done < rows; done += Loader.BATCH) {
                    Loader.insertBatch(c, t, kind, gen, Math.min(Loader.BATCH, rows - done));
                }
                double loadSec = (System.nanoTime() - t0) / 1e9;
                c.setAutoCommit(true);
                Snap s1 = Snap.take(c, box);
                Db.flushDirty(c, 120);
                Snap s2 = Snap.take(c, box);
                long[] leaf = Db.resident(c, t, "PRIMARY");
                long[] pk = Db.indexStats(c, t, "PRIMARY");
                long[] ix = Db.indexStats(c, t, "ix_user");
                long[] ixr = Db.resident(c, t, "ix_user");
                long file = Db.fileSize(c, t);
                Snap ld = s1.minus(s0);
                Snap all = s2.minus(s0);
                double fillPk = 100.0 * leaf[1] / (leaf[0] * 16384.0);
                double fillIx = 100.0 * ixr[1] / (ixr[0] * 16384.0);
                table.add(new String[] {
                    kind.label,
                    String.format("%.1f", loadSec),
                    String.format("%,d", pk[0]),
                    String.format("%.0f%%", fillPk),
                    String.format("%.0f", pk[1] * 16.0 / 1024),
                    String.format("%.0f", ix[1] * 16.0 / 1024),
                    String.format("%.0f%%", fillIx),
                    String.format("%.0f", file / 1048576.0),
                    String.format("%,d", ld.splits()),
                    String.format("%.0f", (double) all.pagesWritten() * 16384 / rows),
                    String.format("%.0f", (double) all.redoBytes() / rows)
                });
                Db.exec(c, "DROP TABLE " + t);
            }
        }
        System.out.println();
        System.out.println("   PK                 넣기(초)  PK 리프  채움  PK(MB) 보조(MB) 채움 파일(MB)");
        for (String[] r : table) {
            System.out.printf(
                    "   %s%8s %8s %5s %7s %8s %5s %8s%n", pad(r[0], 18), r[1], r[2], r[3], r[4], r[5], r[6], r[7]);
        }
        System.out.println();
        System.out.println("   PK                 분할(두 인덱스)  쓴 페이지 B/행  redo B/행");
        for (String[] r : table) {
            System.out.printf("   %s%15s %15s %10s%n", pad(r[0], 18), r[8], r[9], r[10]);
        }
        System.out.println("   채움 = 버퍼 풀에 있는 그 인덱스 페이지의 데이터 바이트 ÷ (페이지 수 × 16KB)");
        System.out.println("   쓴 페이지 · redo = 넣는 동안 + 더티 페이지를 다 내보낼 때까지, 행 하나당");
    }

    static List<Ids> kinds(String s) {
        List<Ids> l = new ArrayList<>();
        for (String k : s.split(",")) {
            l.add(Ids.of(k));
        }
        return l;
    }

    static String pad(String s, int n) {
        return com.example.demo.notes.writepath.common.Text.pad(s, n);
    }
}
