package com.example.demo.notes.writepath.lab;

import com.example.demo.notes.writepath.common.Box;
import com.example.demo.notes.writepath.common.CommitLoop;
import com.example.demo.notes.writepath.common.Ids;
import com.example.demo.notes.writepath.common.Opt;
import com.example.demo.notes.writepath.common.Snap;
import com.example.demo.notes.writepath.common.Text;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;

/**
 * (5) flush_method 와 doublewrite.
 *
 * (A) 버퍼 풀 64MB 에 100만 행: fsync 방식과 O_DIRECT 방식. fsync 방식이면 VM 페이지 캐시가 버퍼 풀 미스를 받아 준다.
 * (B) doublewrite ON · DETECT_ONLY · OFF: UUIDv4 80만 행을 넣을 때 행 하나가 디스크에 남기는 바이트.
 * (C) 한 행 자동 커밋 15초: fsync · O_DIRECT · O_DIRECT_NO_FSYNC · fsync + fdatasync. 커밋 하나의 비용.
 */
public final class FlushLab {

    public static void run(Opt opt) throws Exception {
        KneeLab.Cfg base = KneeLab.Cfg.of(opt);
        System.out.println("\n== flush — innodb_flush_method · doublewrite (버퍼 풀 64MB, PK만)");

        String parts = opt.str("parts", "ABC");
        int rowsA = opt.i("rowsA", 1_000_000);
        if (parts.contains("A")) {
            System.out.printf("%n   (A) %,d행, fsync 방식 vs O_DIRECT%n", rowsA);
            System.out.println("   PK                방식          초  읽기/INSERT  읽기 µs  캐시(MB)");
            for (Ids k : List.of(Ids.AI, Ids.V4)) {
                for (String fm : List.of("fsync", "O_DIRECT")) {
                    KneeLab.Result r = KneeLab.runOne(k, base.with(Box.Storage.VOLUME, fm, rowsA));
                    // 마지막 구간(5만 행)의 읽기/INSERT. 구간이 하나도 없으면(행이 적으면) 적재 전체 평균
                    double reads = r.samples().isEmpty()
                            ? (double) r.load().bpReads() / Math.max(1, r.rows())
                            : r.samples().get(r.samples().size() - 1).readsPerInsert();
                    System.out.printf(
                            "   %s%-9s %6.1f %12.2f %8.0f %9d%n",
                            Text.pad(k.label, 18), fm, r.loadSec(), reads, r.readUs(), r.pageCacheMb());
                }
            }
        }
        int rowsB = opt.i("rowsB", 800_000);
        if (parts.contains("B")) {
            System.out.printf("%n   (B) %s %,d행, doublewrite 에 따라 행 하나당 바이트%n", Ids.V4.label, rowsB);
            System.out.println("   doublewrite      초  redo   데이터    사본  디스크 fsync/천행");
            for (String dw : List.of("ON", "DETECT_ONLY", "OFF")) {
                KneeLab.Result r = KneeLab.runOne(
                        Ids.V4, base.with(Box.Storage.VOLUME, "O_DIRECT", rowsB).withDoublewrite(dw));
                Snap s = r.total();
                double n = r.rows();
                System.out.printf(
                        "   %-12s %6.1f %5.0f %8.0f %7.0f %7.0f %10.1f%n",
                        dw,
                        r.loadSec(),
                        s.redoBytes() / n,
                        s.pagesWritten() * 16384.0 / n,
                        s.dblwrPages() * 16384.0 / n,
                        r.ioBytes() / n,
                        s.dataFsyncs() * 1000.0 / n);
            }
            System.out.println("   사본 = doublewrite · 디스크 = cgroup 쓰기 · 모두 행 하나당 바이트");
        }
        if (!parts.contains("C")) {
            return;
        }

        int sec = opt.i("commitSec", 15);
        System.out.printf("%n   (C) 한 행 자동 커밋 %d초%n", sec);
        System.out.println("   방식                커밋 수  p50 µs  p99 µs    fsync    FLUSH 디스크 B");
        List<String[]> modes = new ArrayList<>();
        modes.add(new String[] {"fsync", "--innodb-flush-method=fsync"});
        modes.add(new String[] {"fsync + fdatasync", "--innodb-flush-method=fsync", "--innodb-use-fdatasync=ON"});
        modes.add(new String[] {"O_DIRECT", "--innodb-flush-method=O_DIRECT"});
        modes.add(new String[] {"O_DIRECT_NO_FSYNC", "--innodb-flush-method=O_DIRECT_NO_FSYNC"});
        for (String[] m : modes) {
            String[] extra = java.util.Arrays.copyOfRange(m, 1, m.length);
            try (Box box = Box.start(Box.Storage.VOLUME, extra);
                    Connection c = box.connect()) {
                CommitLoop.Result r = CommitLoop.run(box, c, sec);
                System.out.printf(
                        "   %s%7d %7.0f %7.0f %8.2f %8.2f %8.0f%n",
                        Text.pad(m[0], 20),
                        r.commits(),
                        r.p50Us(),
                        r.p99Us(),
                        r.fsyncsPerCommit(),
                        r.flushesPerCommit(),
                        r.ioBytesPerCommit());
            }
        }
        System.out.println("   fsync · FLUSH · 디스크 B = 커밋 하나당 Innodb_data_fsyncs · VM 디스크(vdb)의");
        System.out.println("   FLUSH 요청(VM 전체) · 이 컨테이너가 디스크에 쓴 바이트");
    }
}
