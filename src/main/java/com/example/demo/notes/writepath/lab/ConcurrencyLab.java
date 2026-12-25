package com.example.demo.notes.writepath.lab;

import com.example.demo.notes.writepath.common.Box;
import com.example.demo.notes.writepath.common.Db;
import com.example.demo.notes.writepath.common.Ids;
import com.example.demo.notes.writepath.common.Loader;
import com.example.demo.notes.writepath.common.Opt;
import com.example.demo.notes.writepath.common.Snap;
import com.example.demo.notes.writepath.common.Text;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * (4) 여러 스레드가 동시에 넣으면 — 오른쪽 끝에 몰리는 PK 가 느려지나, UUIDv7 은 여전히 "거의 순차"인가.
 *
 * 버퍼 풀 1GB(다 들어감), PK만 있는 표. 스레드 1 · 4 · 8 × PK 셋, 합계 60만 행.
 * 스레드마다 자기 커넥션 · 자기 생성기(시드 다름)로 1,000행씩 넣고 커밋한다.
 * auto_increment 잠금 방식은 8.0 기본(innodb_autoinc_lock_mode = 2)이다.
 */
public final class ConcurrencyLab {

    public static void run(Opt opt) throws Exception {
        int rows = opt.i("rows", 600_000);
        List<Ids> kinds = StructureLab.kinds(opt.str("kinds", "ai,v7,v4"));
        int[] threads = {1, 4, 8};
        System.out.printf("%n== concurrency — 스레드 수와 PK (버퍼 풀 1GB, PK만, 합계 %,d행)%n", rows);
        List<String> lines = new ArrayList<>();
        try (Box box = Box.start(Box.Storage.VOLUME, "--innodb-buffer-pool-size=1G");
                Connection c = box.connect()) {
            Snap.enableSplitCounter(c);
            System.out.printf("   autoinc_lock_mode %d%n", Db.one(c, "SELECT @@innodb_autoinc_lock_mode"));
            for (Ids kind : kinds) {
                for (int n : threads) {
                    String t = "t_conc";
                    Loader.createTable(c, t, kind, false);
                    AtomicLong left = new AtomicLong(rows / Loader.BATCH);
                    List<Thread> ts = new ArrayList<>();
                    List<Exception> errs = new ArrayList<>();
                    long t0 = System.nanoTime();
                    for (int i = 0; i < n; i++) {
                        long seed = 29 + i;
                        ts.add(Thread.ofPlatform().start(() -> {
                            try (Connection w = box.connect()) {
                                w.setAutoCommit(false);
                                Ids.Gen gen = kind.gen(seed);
                                while (left.getAndDecrement() > 0) {
                                    Loader.insertBatch(w, t, kind, gen, Loader.BATCH);
                                }
                            } catch (Exception e) {
                                synchronized (errs) {
                                    errs.add(e);
                                }
                            }
                        }));
                    }
                    for (Thread th : ts) {
                        th.join();
                    }
                    double sec = (System.nanoTime() - t0) / 1e9;
                    if (!errs.isEmpty()) {
                        throw errs.get(0);
                    }
                    long[] leaf = Db.resident(c, t, "PRIMARY");
                    lines.add(String.format(
                            "   %s%5d %9.0f %8s %7.0f%%",
                            Text.pad(kind.label, 18),
                            n,
                            rows / sec,
                            String.format("%,d", leaf[0]),
                            100.0 * leaf[1] / (leaf[0] * 16384.0)));
                    Db.exec(c, "DROP TABLE " + t);
                    Db.flushDirty(c, 60);
                }
            }
        }
        System.out.println();
        System.out.println("   PK               스레드     행/초  PK 페이지   채움");
        lines.forEach(System.out::println);
        System.out.println("   PK 페이지 · 채움 = 버퍼 풀에 있는 PK 인덱스 페이지 (다 들어가는 크기라 전부)");
    }
}
