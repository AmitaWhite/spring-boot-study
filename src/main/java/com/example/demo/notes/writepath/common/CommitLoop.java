package com.example.demo.notes.writepath.common;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.Arrays;

/**
 * 한 행 INSERT 를 자동 커밋으로 계속 보낸다 — 커밋 하나의 비용(대부분 redo fsync)을 본다.
 * 내구성 노트 9-3절과 같은 부하다.
 */
public final class CommitLoop {

    public record Result(
            long commits,
            double p50Us,
            double p99Us,
            double fsyncsPerCommit,
            double flushesPerCommit,
            double ioBytesPerCommit) {}

    private CommitLoop() {}

    public static Result run(Box box, Connection c, int seconds) throws Exception {
        Db.exec(c, "DROP TABLE IF EXISTS t_commit");
        Db.exec(c, "CREATE TABLE t_commit (id BIGINT AUTO_INCREMENT PRIMARY KEY, v INT NOT NULL)");
        c.setAutoCommit(true);
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO t_commit (v) VALUES (1)")) {
            for (int i = 0; i < 200; i++) { // 데우기
                ps.executeUpdate();
            }
            long[] lat = new long[2_000_000];
            int n = 0;
            long io0 = box.ioWrittenBytes();
            Snap s0 = Snap.take(c, box);
            long until = System.nanoTime() + seconds * 1_000_000_000L;
            while (System.nanoTime() < until && n < lat.length) {
                long t = System.nanoTime();
                ps.executeUpdate();
                lat[n++] = System.nanoTime() - t;
            }
            Snap d = Snap.take(c, box).minus(s0);
            long io = box.ioWrittenBytes() - io0;
            long[] s = Arrays.copyOf(lat, n);
            Arrays.sort(s);
            return new Result(
                    n,
                    s[n / 2] / 1e3,
                    s[(int) (n * 0.99)] / 1e3,
                    (double) d.dataFsyncs() / n,
                    (double) d.vdbFlushes() / n,
                    (double) io / n);
        }
    }
}
