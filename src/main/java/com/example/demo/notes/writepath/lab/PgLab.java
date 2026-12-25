package com.example.demo.notes.writepath.lab;

import com.example.demo.notes.writepath.common.Box;
import com.example.demo.notes.writepath.common.Opt;
import com.example.demo.notes.writepath.common.Text;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * (7) 같은 질문, 다른 엔진 — PostgreSQL 18 에서도 무작위 PK 가 아픈가.
 *
 * PostgreSQL 은 표(힙)와 PK 인덱스가 따로다. 행은 PK 순서와 상관없이 힙 끝에 붙고, 무작위인 것은 인덱스뿐이다.
 * bigserial · gen_random_uuid()(v4) · uuidv7()(PG18 내장) 각각 100만 행을 10만 행씩 열 번 넣는다.
 * 매번 넣기 전에 CHECKPOINT 를 해서 "체크포인트 뒤 처음 고치는 페이지는 통째로 WAL 에 쓴다"(full page write)가 드러나게 한다.
 * shared_buffers 64MB · autovacuum 끔 · max_wal_size 2GB(자동 체크포인트가 끼지 않게). psql 은 컨테이너 안의 것을 쓴다.
 */
public final class PgLab {

    static final String NAME = "pk-pg";
    static final String VOLUME = "pk-pgdata";

    public static void run(Opt opt) throws Exception {
        int chunk = opt.i("pgChunk", 100_000);
        int chunks = opt.i("pgChunks", 10);
        System.out.printf("%n== pg — PostgreSQL 18, %,d행 × %d번, shared_buffers 64MB%n", chunk, chunks);
        removeQuietly();
        sh(List.of(
                "docker",
                "run",
                "-d",
                "--name",
                NAME,
                "--memory",
                "1536m",
                "-e",
                "POSTGRES_PASSWORD=pk",
                "-v",
                VOLUME + ":/var/lib/postgresql",
                "postgres:18-alpine",
                "-c",
                "shared_buffers=64MB",
                "-c",
                "max_wal_size=2GB",
                "-c",
                "checkpoint_timeout=30min",
                "-c",
                "autovacuum=off"));
        try {
            long until = System.nanoTime() + 120_000_000_000L;
            while (!sh(List.of("docker", "exec", NAME, "pg_isready", "-h", "127.0.0.1"), true)
                    .contains("accepting")) {
                if (System.nanoTime() > until) {
                    throw new IllegalStateException("PostgreSQL 이 뜨지 않았다");
                }
                Box.sleep(500);
            }
            psql("CREATE EXTENSION IF NOT EXISTS pgstattuple");
            System.out.println("   " + psql("SELECT version()").split(" on ")[0]);
            String[][] kinds = {
                {"① bigserial", "bigserial"},
                {"④ gen_random_uuid() (v4)", "uuid DEFAULT gen_random_uuid()"},
                {"③ uuidv7()", "uuid DEFAULT uuidv7()"}
            };
            List<String> lines = new ArrayList<>();
            for (String[] k : kinds) {
                psql("DROP TABLE IF EXISTS t");
                psql("CREATE TABLE t (id " + k[1] + " PRIMARY KEY, user_id bigint NOT NULL,"
                        + " created_at timestamptz NOT NULL, payload varchar(100) NOT NULL)");
                long fpi = 0, walBytes = 0;
                double sec = 0;
                for (int i = 0; i < chunks; i++) {
                    psql("CHECKPOINT");
                    String[] w0 =
                            psql("SELECT wal_fpi, wal_bytes FROM pg_stat_wal").split("\\|");
                    long t0 = System.nanoTime();
                    psql("INSERT INTO t (user_id, created_at, payload) SELECT (random() * 9e18)::bigint, now(),"
                            + " substr(md5(random()::text) || md5(random()::text) || md5(random()::text)"
                            + " || md5(random()::text), 1, 100) FROM generate_series(1, " + chunk + ")");
                    sec += (System.nanoTime() - t0) / 1e9;
                    String[] w1 =
                            psql("SELECT wal_fpi, wal_bytes FROM pg_stat_wal").split("\\|");
                    fpi += Long.parseLong(w1[0]) - Long.parseLong(w0[0]);
                    walBytes += Long.parseLong(w1[1]) - Long.parseLong(w0[1]);
                }
                String[] sz = psql("SELECT pg_relation_size('t'), pg_relation_size('t_pkey')")
                        .split("\\|");
                String[] st = psql("SELECT leaf_pages, avg_leaf_density FROM pgstatindex('t_pkey')")
                        .split("\\|");
                long n = (long) chunk * chunks;
                lines.add(String.format(
                        "   %s%5.1f %6.0f %6.0f %7s %5.0f%% %7.0f %7.1f",
                        Text.pad(k[0], 25),
                        sec,
                        Long.parseLong(sz[0]) / 1048576.0,
                        Long.parseLong(sz[1]) / 1048576.0,
                        String.format("%,d", Long.parseLong(st[0])),
                        Double.parseDouble(st[1]),
                        (double) walBytes / n,
                        (double) fpi / chunks / 1000));
            }
            System.out.println();
            System.out.println("   PK                          초  힙 MB  PK MB PK 리프   밀도   WAL B  FPI 천");
            lines.forEach(System.out::println);
            System.out.println("   밀도 = pgstatindex 의 avg_leaf_density · WAL B = 행 하나당 WAL 바이트");
            System.out.println("   FPI 천 = CHECKPOINT 뒤 한 번 넣는 동안 통째로 쓴 페이지 (천 장)");
        } finally {
            removeQuietly();
        }
    }

    static String psql(String sql) {
        return sh(
                        List.of(
                                "docker",
                                "exec",
                                NAME,
                                "psql",
                                "-U",
                                "postgres",
                                "-At",
                                "-v",
                                "ON_ERROR_STOP=1",
                                "-c",
                                sql),
                        false)
                .strip();
    }

    public static void removeQuietly() {
        sh(List.of("docker", "rm", "-f", NAME), true);
        sh(List.of("docker", "volume", "rm", "-f", VOLUME), true);
    }

    static String sh(List<String> cmd, boolean quiet) {
        try {
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            int code = p.waitFor();
            if (code != 0 && !quiet) {
                throw new IllegalStateException(String.join(" ", cmd) + " → " + code + "\n" + out);
            }
            return out;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    static void sh(List<String> cmd) {
        sh(cmd, false);
    }
}
