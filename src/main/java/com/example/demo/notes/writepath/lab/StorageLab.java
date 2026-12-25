package com.example.demo.notes.writepath.lab;

import com.example.demo.notes.writepath.common.Box;
import com.example.demo.notes.writepath.common.CommitLoop;
import com.example.demo.notes.writepath.common.Ids;
import com.example.demo.notes.writepath.common.Opt;
import com.example.demo.notes.writepath.common.Snap;
import com.example.demo.notes.writepath.common.Text;
import java.sql.Connection;
import java.util.List;

/**
 * (6) 저장소를 바꾸면 무엇이 달라지고 무엇이 그대로인가 — named volume · bind mount · tmpfs.
 *
 * - named volume: VM 안 btrfs 디스크(/dev/vdb). 이 노트의 본 실험이 쓰는 곳.
 * - bind mount: 맥 폴더(build/pk-bind)를 virtiofs 로. 파일은 맥 APFS 에 있다.
 * - tmpfs: VM 메모리. 디스크에 아무것도 안 남는다.
 *
 * 저장소마다: 한 행 자동 커밋 15초, 그리고 auto_increment · UUIDv4 를 버퍼 풀 64MB 에 80만 행.
 * tmpfs 는 메모리를 아끼려고 redo 를 512MB 로 줄인다(다른 저장소도 같게 맞춘다).
 * 맨 앞에서 named volume 의 계기를 맞춰 본다: 256MB 를 O_DIRECT 로 쓰고 cgroup 바이트 · vdb 섹터와 비교.
 */
public final class StorageLab {

    public static void run(Opt opt) throws Exception {
        int rows = opt.i("rows", 800_000);
        int sec = opt.i("commitSec", 15);
        KneeLab.Cfg base = KneeLab.Cfg.of(opt).withRedo("512M");
        System.out.printf("%n== storage — named volume · bind mount · tmpfs (redo 512MB, 적재 %,d행)%n", rows);

        try (Box box = Box.start(Box.Storage.VOLUME)) {
            long io0 = box.ioWrittenBytes();
            long[] v0 = box.vdb();
            box.exec(
                    "sh",
                    "-c",
                    "dd if=/dev/zero of=/var/lib/mysql/ddtest bs=1M count=256 oflag=direct 2>/dev/null; rm -f /var/lib/mysql/ddtest");
            long io = box.ioWrittenBytes() - io0;
            long[] v = box.vdb();
            System.out.printf(
                    "   계기 맞추기: 256MB 를 썼더니 cgroup %.1f MB · vdb %.1f MB%n",
                    io / 1048576.0, (v[1] - v0[1]) * 512 / 1048576.0);
        }

        System.out.println();
        System.out.println("   저장소        커밋 p50 µs   p99 µs  커밋/초  FLUSH/커밋");
        for (Box.Storage s : Box.Storage.values()) {
            try (Box box = Box.start(s, "--innodb-redo-log-capacity=512M");
                    Connection c = box.connect()) {
                CommitLoop.Result r = CommitLoop.run(box, c, sec);
                System.out.printf(
                        "   %-13s %11.0f %8.0f %8.0f %11s%n",
                        s.name().toLowerCase(),
                        r.p50Us(),
                        r.p99Us(),
                        r.commits() / (double) sec,
                        s == Box.Storage.VOLUME ? String.format("%.2f", r.flushesPerCommit()) : "-");
            }
        }

        System.out.println();
        System.out.println("   저장소   PK                     초  파일(MB)    분할  redo B/행 페이지 B/행");
        for (Ids k : List.of(Ids.AI, Ids.V4)) {
            for (Box.Storage s : Box.Storage.values()) {
                KneeLab.Result r = KneeLab.runOne(k, base.with(s, "O_DIRECT", rows));
                Snap t = r.total();
                System.out.printf(
                        "   %-8s %s%7.1f %9.0f %7s %10.0f %11.0f%n",
                        s.name().toLowerCase(),
                        Text.pad(k.label, 18),
                        r.loadSec(),
                        r.fileBytes() / 1048576.0,
                        String.format("%,d", r.splits()),
                        t.redoBytes() / (double) r.rows(),
                        t.pagesWritten() * 16384.0 / r.rows());
            }
        }
        System.out.println("   분할 = index_page_splits (PK만 있는 표라 PK 리프 수와 거의 같다)");
    }
}
