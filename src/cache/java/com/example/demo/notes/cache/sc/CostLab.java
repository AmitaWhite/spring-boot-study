package com.example.demo.notes.cache.sc;

import com.example.demo.notes.cache.common.Box;
import com.example.demo.notes.cache.common.Lat;
import com.example.demo.notes.cache.common.Opt;
import com.example.demo.notes.cache.common.Text;
import io.lettuce.core.KeyScanCursor;
import io.lettuce.core.LettuceFutures;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisFuture;
import io.lettuce.core.ScanArgs;
import io.lettuce.core.ScanCursor;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * S10 Redis 명령 비용 사다리 — "Redis 는 빠르다"의 범위.
 *
 * 연결 둘: 일을 시키는 연결, 그리고 옆에서 1ms 마다 PING 을 보내는 감시 연결(다른 서버 요청 흉내).
 * Redis 는 명령을 한 줄로 하나씩 처리하므로, 오래 걸리는 명령 하나가 감시 연결의 PING 도 붙잡는다.
 * 모두 같은 맥의 Docker 안 Redis 7 — 네트워크 왕복이 짧은 환경이다(실서버는 왕복이 더 길다).
 */
public final class CostLab {

    private CostLab() {}

    /** 감시 연결: 일하는 동안 PING 지연의 최대값. */
    static final class Probe implements AutoCloseable {
        final Lat lat = new Lat();
        final AtomicBoolean stop = new AtomicBoolean();
        final Thread t;

        Probe(StatefulRedisConnection<String, String> c) {
            RedisCommands<String, String> s = c.sync();
            t = Thread.ofPlatform().daemon(true).start(() -> {
                while (!stop.get()) {
                    long t0 = System.nanoTime();
                    s.ping();
                    lat.add(System.nanoTime() - t0);
                    Lat.sleep(1_000_000);
                }
            });
        }

        @Override
        public void close() throws InterruptedException {
            stop.set(true);
            t.join();
        }
    }

    interface Work {
        void run() throws Exception;
    }

    record Took(long nanos, long probeMax, long probeP50) {}

    static Took timed(StatefulRedisConnection<String, String> probeConn, Work w) throws Exception {
        Probe p = new Probe(probeConn);
        Box.sleep(100);
        long t0 = System.nanoTime();
        w.run();
        long d = System.nanoTime() - t0;
        Box.sleep(100);
        p.close();
        return new Took(d, p.lat.max(), p.lat.pct(50));
    }

    public static void main(String[] args) throws Exception {
        Opt o = new Opt(args);
        Box.up();
        RedisClient client = RedisClient.create("redis://127.0.0.1:" + Box.REDIS_PORT);
        try (StatefulRedisConnection<String, String> work = client.connect();
                StatefulRedisConnection<String, String> probe = client.connect()) {
            RedisCommands<String, String> s = work.sync();
            s.flushall();
            // 데우기
            for (int i = 0; i < 5000; i++) {
                s.set("w", "v");
                s.get("w");
                probe.sync().ping();
            }
            System.out.println("## S10 명령 비용 — 같은 맥의 Docker Redis, 옆 연결은 1ms 마다 PING");
            System.out.println(Text.pad("일", 44) + Text.rpad("걸린 시간", 12) + Text.rpad("옆 PING 최대", 14));

            Took base = timed(probe, () -> Box.sleep(1000));
            row("아무것도 안 함 (1초, 옆 PING 중앙값 " + Lat.ms(base.probeP50) + ")", "-", base.probeMax);

            s.set("small", "x".repeat(100));
            Lat g = new Lat();
            Took t = timed(probe, () -> {
                for (int i = 0; i < 2000; i++) {
                    long a = System.nanoTime();
                    s.get("small");
                    g.add(System.nanoTime() - a);
                }
            });
            row("GET 100B 값, 2,000번 (한 번의 중앙값)", Lat.ms(g.pct(50)), t.probeMax);

            s.set("big", "x".repeat(1 << 20));
            Lat gb = new Lat();
            t = timed(probe, () -> {
                for (int i = 0; i < 20; i++) {
                    long a = System.nanoTime();
                    s.get("big");
                    gb.add(System.nanoTime() - a);
                }
            });
            row("GET 1MB 값, 20번 (한 번의 중앙값)", Lat.ms(gb.pct(50)), t.probeMax);

            List<String> hundred = new ArrayList<>();
            for (int i = 0; i < 100; i++) {
                hundred.add("m:" + i);
                s.set("m:" + i, "x".repeat(100));
            }
            int reps = 50;
            t = timed(probe, () -> {
                for (int r = 0; r < reps; r++) {
                    for (String k : hundred) {
                        s.get(k);
                    }
                }
            });
            row("키 100개: GET 을 하나씩 100번", Lat.ms(t.nanos / reps), t.probeMax);
            t = timed(probe, () -> {
                for (int r = 0; r < reps; r++) {
                    s.mget(hundred.toArray(String[]::new));
                }
            });
            row("키 100개: MGET 한 번", Lat.ms(t.nanos / reps), t.probeMax);
            t = timed(probe, () -> {
                var a = work.async();
                for (int r = 0; r < reps; r++) {
                    List<RedisFuture<String>> fs = new ArrayList<>();
                    for (String k : hundred) {
                        fs.add(a.get(k));
                    }
                    LettuceFutures.awaitAll(java.time.Duration.ofSeconds(10), fs.toArray(RedisFuture[]::new));
                }
            });
            row("키 100개: GET 100개를 한꺼번에 보냄(파이프라인)", Lat.ms(t.nanos / reps), t.probeMax);

            for (int n : new int[] {100_000, 1_000_000}) {
                fill(work, n);
                long[] cnt = new long[1];
                t = timed(probe, () -> cnt[0] = s.keys("k:*").size());
                row(
                        "KEYS k:*  (키 " + String.format("%,d", n) + "개 → " + String.format("%,d", cnt[0]) + "개)",
                        Lat.ms(t.nanos),
                        t.probeMax);
                long[] calls = new long[2];
                t = timed(probe, () -> {
                    ScanCursor cur = ScanCursor.INITIAL;
                    do {
                        KeyScanCursor<String> r =
                                s.scan(cur, ScanArgs.Builder.matches("k:*").limit(1000));
                        calls[0]++;
                        calls[1] += r.getKeys().size();
                        cur = r;
                    } while (!cur.isFinished());
                });
                row("SCAN COUNT 1000 끝까지 (" + String.format("%,d", calls[0]) + "번 호출)", Lat.ms(t.nanos), t.probeMax);
            }
            // 큰 키 지우기: 원소 100만 개 set
            bigSet(work, "bigset", 1_000_000);
            t = timed(probe, () -> s.del("bigset"));
            row("DEL 원소 100만 개 set", Lat.ms(t.nanos), t.probeMax);
            bigSet(work, "bigset", 1_000_000);
            t = timed(probe, () -> s.unlink("bigset"));
            row("UNLINK 원소 100만 개 set (지우기는 뒤에서)", Lat.ms(t.nanos), t.probeMax);
            s.flushall();
        } finally {
            client.shutdown();
        }
    }

    static void row(String what, String took, long probeMax) {
        System.out.println(Text.pad(what, 44) + Text.rpad(took, 12) + Text.rpad(Lat.ms(probeMax), 14));
    }

    static void fill(StatefulRedisConnection<String, String> c, int n) {
        var a = c.async();
        int have = (int) (long) c.sync().dbsize();
        for (int from = 0; from < n; from += 1000) {
            Map<String, String> m = new HashMap<>();
            for (int i = from; i < Math.min(n, from + 1000); i++) {
                m.put("k:" + i, "v");
            }
            a.mset(m);
        }
        c.sync().ping(); // 앞의 명령이 모두 끝날 때까지
        if (have > n) {
            throw new IllegalStateException("이미 키가 더 많다: " + have);
        }
    }

    static void bigSet(StatefulRedisConnection<String, String> c, String key, int n) {
        var a = c.async();
        for (int from = 0; from < n; from += 1000) {
            String[] m = new String[Math.min(1000, n - from)];
            for (int i = 0; i < m.length; i++) {
                m[i] = "e" + (from + i);
            }
            a.sadd(key, m);
        }
        c.sync().ping();
    }
}
