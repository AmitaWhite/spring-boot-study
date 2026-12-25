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

/**
 * (2) 표가 버퍼 풀보다 커지는 순간 — PK 종류마다 넣는 속도와 디스크 읽기가 어떻게 바뀌나.
 *
 * 버퍼 풀 64MB, PK만 있는 표(보조 인덱스 없음 — 무작위 보조 인덱스는 모든 PK 를 똑같이 무작위로 만든다).
 * PK 종류마다 컨테이너를 새로 띄우고 150만 행(또는 6분)까지 넣는다. 5만 행마다 카운터를 찍는다.
 *
 * r = 지금까지 생긴 PK 리프 수 ÷ 버퍼 풀에 올라와 있는 PK 페이지 수(끝에서 잼).
 * 완전히 무작위인 PK 라면 r > 1 부터 INSERT 한 번에 디스크 읽기가 약 1 − 1/r 번 생긴다(예측).
 */
public final class KneeLab {

    public record Cfg(
            int rows,
            int capSec,
            String bp,
            boolean secondary,
            String changeBuffering,
            String flushMethod,
            Box.Storage storage,
            String redo,
            String doublewrite,
            long seed) {

        public static Cfg of(Opt o) {
            return new Cfg(
                    o.i("rows", 1_500_000),
                    o.i("cap", 360),
                    o.str("bp", "64M"),
                    Boolean.parseBoolean(o.str("secondary", "false")),
                    o.str("cb", "none"),
                    o.str("flush", "O_DIRECT"),
                    Box.Storage.valueOf(o.str("storage", "volume").toUpperCase()),
                    o.str("redo", "1G"),
                    o.str("dblwr", "ON"),
                    o.i("seed", 29));
        }

        public Cfg with(Box.Storage s, String flush, int rows) {
            return new Cfg(rows, capSec, bp, secondary, changeBuffering, flush, s, redo, doublewrite, seed);
        }

        public Cfg withRedo(String r) {
            return new Cfg(rows, capSec, bp, secondary, changeBuffering, flushMethod, storage, r, doublewrite, seed);
        }

        public Cfg withDoublewrite(String d) {
            return new Cfg(rows, capSec, bp, secondary, changeBuffering, flushMethod, storage, redo, d, seed);
        }
    }

    /** 5만 행마다 찍은 한 줄. */
    public record Sample(
            long rows, long splits, double rowsPerSec, double readsPerInsert, double pagesPer1k, long ckptAgeMb) {}

    public record Result(
            Ids kind,
            long rows,
            double loadSec,
            List<Sample> samples,
            long residentPk,
            long splits,
            Snap load,
            Snap total,
            double flushSec,
            double readUs,
            long pageCacheMb,
            long ioBytes,
            long fileBytes,
            String bpActual) {

        public double r(long splits) {
            return residentPk == 0 ? 0 : (splits + 1.0) / residentPk;
        }
    }

    /** --wp.iowait=true: 적재가 끝난 순간, InnoDB 파일 I/O 를 기다린 시간을 종류별로 찍는다. */
    static boolean IO_WAIT = false;

    static void printIoWait(Connection c, long rows) throws Exception {
        System.out.printf(
                "%n   적재 중 파일 I/O 대기 (performance_schema, 행 하나당 µs)%n   %s%n",
                Db.str(
                        c,
                        "SELECT CONCAT('doublewrite_pages=', @@innodb_doublewrite_pages,"
                                + " ' · write_io_threads=', @@innodb_write_io_threads)"));
        System.out.println("   파일 종류             읽기 µs   쓰기 µs  fsync µs  fsync/천행");
        try (var st = c.createStatement();
                var rs =
                        st.executeQuery("SELECT EVENT_NAME, SUM_TIMER_READ, SUM_TIMER_WRITE, SUM_TIMER_MISC, COUNT_MISC"
                                + " FROM performance_schema.file_summary_by_event_name"
                                + " WHERE EVENT_NAME LIKE 'wait/io/file/innodb/%' AND SUM_TIMER_WAIT > 0"
                                + " ORDER BY SUM_TIMER_WAIT DESC")) {
            while (rs.next()) {
                String name = rs.getString(1).replace("wait/io/file/innodb/", "");
                System.out.printf(
                        "   %-20s %9.1f %9.1f %9.1f %11.1f%n",
                        name,
                        rs.getLong(2) / 1e6 / rows,
                        rs.getLong(3) / 1e6 / rows,
                        rs.getLong(4) / 1e6 / rows,
                        rs.getLong(5) * 1000.0 / rows);
            }
        }
    }

    public static void run(Opt opt) throws Exception {
        IO_WAIT = Boolean.parseBoolean(opt.str("iowait", "false"));
        Cfg cfg = Cfg.of(opt);
        List<Ids> kinds = StructureLab.kinds(opt.str("kinds", "ai,v7,v4"));
        System.out.printf("%n== knee — 버퍼 풀 %s, %s%n", cfg.bp(), describe(cfg));
        List<Result> rs = new ArrayList<>();
        for (Ids k : kinds) {
            Result r = runOne(k, cfg);
            rs.add(r);
            printSamples(r);
        }
        printSummary(rs);
    }

    static String describe(Cfg c) {
        return String.format(
                "%s · %s%s%s",
                c.storage().name().toLowerCase(),
                c.flushMethod(),
                c.secondary() ? " · 보조 인덱스" : " · PK만",
                c.changeBuffering().equals("none") ? "" : " · change buffer " + c.changeBuffering());
    }

    public static Result runOne(Ids kind, Cfg cfg) throws Exception {
        String t = "t_knee";
        try (Box box = Box.start(
                        cfg.storage(),
                        "--innodb-buffer-pool-size=" + cfg.bp(),
                        "--innodb-change-buffering=" + cfg.changeBuffering(),
                        "--innodb-flush-method=" + cfg.flushMethod(),
                        "--innodb-redo-log-capacity=" + cfg.redo(),
                        "--innodb-doublewrite=" + cfg.doublewrite());
                Connection c = box.connect()) {
            Snap.enableSplitCounter(c);
            Db.exec(c, "SET GLOBAL innodb_monitor_enable = 'log_lsn_checkpoint_age'");
            String bpActual = (Db.one(c, "SELECT @@innodb_buffer_pool_size") >> 20) + "MB";
            Loader.createTable(c, t, kind, cfg.secondary());
            c.setAutoCommit(false);
            Ids.Gen gen = kind.gen(cfg.seed());
            List<Sample> samples = new ArrayList<>();
            long io0 = box.ioWrittenBytes();
            Snap s0 = Snap.take(c, box);
            Snap prev = s0;
            long t0 = System.nanoTime();
            long done = 0;
            long capNanos = cfg.capSec() * 1_000_000_000L;
            while (done < cfg.rows() && System.nanoTime() - t0 < capNanos) {
                Loader.insertBatch(c, t, kind, gen, Loader.BATCH);
                done += Loader.BATCH;
                if (done % 50_000 == 0) {
                    Snap now = Snap.take(c, box);
                    Snap d = now.minus(prev);
                    long age = Db.one(
                                    c,
                                    "SELECT COUNT FROM information_schema.INNODB_METRICS"
                                            + " WHERE NAME = 'log_lsn_checkpoint_age'")
                            >> 20;
                    samples.add(new Sample(
                            done,
                            now.splits() - s0.splits(),
                            50_000 / d.seconds(),
                            d.bpReads() / 50_000.0,
                            d.pagesWritten() / 50.0,
                            age));
                    prev = now;
                }
            }
            double loadSec = (System.nanoTime() - t0) / 1e9;
            c.setAutoCommit(true);
            Snap s1 = Snap.take(c, box);
            long resident = Db.resident(c, t, "PRIMARY")[0];
            double readUs = Db.fileReadLatency(c, t)[0];
            long cache = box.pageCache() >> 20;
            if (IO_WAIT) {
                printIoWait(c, done);
            }
            double flushSec = Db.flushDirty(c, 180);
            Snap s2 = Snap.take(c, box);
            long io = box.ioWrittenBytes() - io0;
            long file = Db.fileSize(c, t);
            return new Result(
                    kind,
                    done,
                    loadSec,
                    samples,
                    resident,
                    s1.splits() - s0.splits(),
                    s1.minus(s0),
                    s2.minus(s0),
                    flushSec,
                    readUs,
                    cache,
                    io,
                    file,
                    bpActual);
        }
    }

    public static void printSamples(Result r) {
        System.out.printf("%n   %s — 버퍼 풀 %s, 버퍼 풀 안 PK 페이지 %,d개%n", r.kind().label, r.bpActual(), r.residentPk());
        System.out.println("     행(만)     r   행/초   읽기/INSERT  예측(1−1/r)  쓴 페이지/1천행");
        for (Sample s : r.samples()) {
            if (s.rows() % 150_000 != 0) {
                continue;
            }
            double rr = r.r(s.splits());
            System.out.printf(
                    "     %5.0f %6.2f %7.0f %12.2f %12s %16.1f%n",
                    s.rows() / 10_000.0,
                    rr,
                    s.rowsPerSec(),
                    s.readsPerInsert(),
                    rr > 1 ? String.format("%.2f", 1 - 1 / rr) : "0",
                    s.pagesPer1k());
        }
    }

    public static void printSummary(List<Result> rs) {
        System.out.println();
        System.out.println("   PK                 넣은 행  걸린 초  마지막 r  분할   파일(MB)  읽기 µs/회");
        for (Result r : rs) {
            System.out.printf(
                    "   %s%9s %7.1f %8.2f %7s %8.0f %10.0f%n",
                    Text.pad(r.kind().label, 18),
                    String.format("%,d", r.rows()),
                    r.loadSec(),
                    r.r(r.splits()),
                    String.format("%,d", r.splits()),
                    r.fileBytes() / 1048576.0,
                    r.readUs());
        }
        System.out.println();
        System.out.println("   행 하나당 바이트 (넣기 + 더티 페이지를 다 내보낼 때까지)");
        System.out.println("   PK                  redo   데이터 페이지  doublewrite  디스크(cgroup)");
        for (Result r : rs) {
            Snap s = r.total();
            double n = r.rows();
            System.out.printf(
                    "   %s%6.0f %14.0f %12.0f %15s%n",
                    Text.pad(r.kind().label, 18),
                    s.redoBytes() / n,
                    s.pagesWritten() * 16384.0 / n,
                    s.dblwrPages() * 16384.0 / n,
                    r.ioBytes() > 0 ? String.format("%.0f", r.ioBytes() / n) : "-");
        }
    }
}
