package com.example.demo.notes.redis;

import static com.example.demo.notes.redis.Redis.*;

import io.lettuce.core.KeyScanCursor;
import io.lettuce.core.MapScanCursor;
import io.lettuce.core.RedisFuture;
import io.lettuce.core.ScanArgs;
import io.lettuce.core.ScanCursor;
import io.lettuce.core.api.async.RedisAsyncCommands;
import io.lettuce.core.api.sync.RedisCommands;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 시나리오를 골라 실험을 돌린다. 컨테이너는 docs/notes/redis/lab.sh up 으로 먼저 띄운다.
 *   slow      한 스레드 — 느린 명령 동안 옆 연결의 GET, SLOWLOG · LATENCY, SCAN     (2절)
 *   bigkey    큰 키 — 크기 재기, HGETALL, DEL · UNLINK · lazyfree                    (3절)
 *   timeout   Spring Boot 의 명령 타임아웃 · 타임아웃 뒤의 쓰기 · 공유 커넥션       (4절)
 *   lag       비동기 복제 — 쓰고 바로 레플리카에서 읽기, offset                      (5절)
 *   failover  장애 조치에서 잃는 쓰기 — 마스터를 죽이고 레플리카를 승격             (6절)
 *   wait      WAIT numreplicas timeout — 몇 대가 받았나, 실패하면 쓰기는             (7절)
 */
public final class RedisLab {

    public static void main(String[] args) throws Exception {
        String scenario = "slow";
        Map<String, String> opt = new LinkedHashMap<>();
        for (String a : args) {
            if (a.startsWith("--redis.scenario=")) scenario = a.substring(17);
            else if (a.startsWith("--redis.") && a.contains("=")) {
                opt.put(a.substring(8, a.indexOf('=')), a.substring(a.indexOf('=') + 1));
            }
        }
        System.out.println("# 실행 "
                + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
                + " · scenario=" + scenario + (opt.isEmpty() ? "" : " " + opt)
                + String.format(
                        " · 맥 부하(1분 평균) %.1f",
                        java.lang.management.ManagementFactory.getOperatingSystemMXBean()
                                .getSystemLoadAverage()));
        switch (scenario) {
            case "slow" -> slow(Integer.parseInt(opt.getOrDefault("keys", "500000")));
            case "bigkey" -> bigkey(Integer.parseInt(opt.getOrDefault("fields", "1000000")));
            case "timeout" -> TimeoutLab.run(Integer.parseInt(opt.getOrDefault("fields", "1000000")));
            case "lag" -> ReplicaLab.lag();
            case "failover" -> ReplicaLab.failover();
            case "wait" -> ReplicaLab.waitScenario();
            default -> throw new IllegalArgumentException(scenario);
        }
        System.exit(0);
    }

    // ---- 2절 한 스레드 ------------------------------------------------------------

    static void slow(int keys) throws Exception {
        try (Conn a = connect(SOLO);
                Conn b = connect(SOLO)) {
            RedisCommands<String, String> c = a.sync();
            c.flushall();
            System.out.println("## (0) 설정 기본값 (CONFIG GET)");
            for (String k : List.of("slowlog-log-slower-than", "slowlog-max-len", "latency-monitor-threshold")) {
                System.out.println(k + " = " + c.configGet(k).get(k));
            }
            long t = System.nanoTime();
            status(c, "DEBUG", "POPULATE", String.valueOf(keys), "key");
            System.out.printf("## (1) 키 %,d개를 넣었다 (DEBUG POPULATE %.0fms) · DBSIZE %,d%n", keys, ms(t), c.dbsize());
            c.set("probe", "v");
            c.configSet("latency-monitor-threshold", "50");
            c.slowlogReset();
            integer(c, "LATENCY", "RESET");
            System.out.println("## (2) 옆 연결에서 1ms마다 GET (열린 루프) — 일하는 동안 보낸 GET 의 지연");
            System.out.println("   (latency-monitor-threshold 를 50ms 로 켜고, SLOWLOG 를 비운 뒤)");
            watch(b, "아무것도 안 함 (1초)", () -> sleep(1000));
            watch(
                    b,
                    "KEYS *",
                    () -> System.out.printf(
                            "   KEYS 가 돌려준 키 %,d개%n", c.keys("*").size()));
            watch(b, "DEBUG SLEEP 0.3", () -> status(c, "DEBUG", "SLEEP", "0.3"));
            watch(b, "SCAN COUNT 1000 끝까지", () -> {
                ScanCursor cur = ScanCursor.INITIAL;
                long calls = 0, found = 0;
                double worst = 0;
                do {
                    long s = System.nanoTime();
                    KeyScanCursor<String> r = c.scan(cur, ScanArgs.Builder.limit(1000));
                    worst = Math.max(worst, ms(s));
                    calls++;
                    found += r.getKeys().size();
                    cur = r;
                } while (!cur.isFinished());
                System.out.printf("   SCAN %,d번 호출 · 키 %,d개 · 한 번의 최대 %.2fms%n", calls, found, worst);
            });
            System.out.println("## (3) redis-cli SLOWLOG GET 3  (id · 시각 · 걸린 µs · 명령 · 클라이언트 · 이름)");
            System.out.println(cli("redis-lab-solo", "--no-raw", "SLOWLOG", "GET", "3"));
            System.out.println("## (4) redis-cli SLOWLOG LEN");
            System.out.println(cli("redis-lab-solo", "--no-raw", "SLOWLOG", "LEN"));
            System.out.println("## (5) redis-cli LATENCY LATEST  (이벤트 · 마지막 시각 · 마지막 ms · 최대 ms)");
            System.out.println(cli("redis-lab-solo", "--no-raw", "LATENCY", "LATEST"));
            c.configSet("latency-monitor-threshold", "0");
        }
    }

    /** 옆 연결 b 로 탐침을 돌리면서 work 를 하고, work 동안 보낸 GET 의 지연을 찍는다. */
    static void watch(Conn b, String label, Runnable work) throws Exception {
        Probe probe = new Probe(b.async(), 1000);
        sleep(300);
        long t0 = System.nanoTime();
        work.run();
        long t1 = System.nanoTime();
        sleep(300);
        probe.close();
        Probe.Stats s = probe.window(t0, t1);
        System.out.printf("%-24s 걸린 %9.2fms · 옆 %s%n", label, (t1 - t0) / 1e6, s.line());
    }

    // ---- 3절 큰 키 ---------------------------------------------------------------

    static void bigkey(int n) throws Exception {
        try (Conn a = connect(SOLO);
                Conn b = connect(SOLO)) {
            RedisCommands<String, String> c = a.sync();
            c.flushall();
            status(c, "DEBUG", "POPULATE", "10000", "small");
            c.set("probe", "v");
            long t = System.nanoTime();
            buildHash(a.async(), "big:hash", n);
            System.out.printf("## (0) 작은 키 10,000개 + 해시 big:hash 필드 %,d개 (HSET 1,000개씩, %.0fms)%n", n, ms(t));
            t = System.nanoTime();
            buildList(a.async(), "big:list", n);
            System.out.printf("       리스트 big:list 원소 %,d개 (RPUSH 1,000개씩, %.0fms)%n", n, ms(t));
            System.out.println("## (1) 크기 재기");
            System.out.printf("HLEN big:hash = %,d · LLEN big:list = %,d%n", c.hlen("big:hash"), c.llen("big:list"));
            for (String key : List.of("big:hash", "big:list", "small:1")) {
                t = System.nanoTime();
                long est = c.memoryUsage(key);
                double estMs = ms(t);
                t = System.nanoTime();
                long exact = integer(c, "MEMORY", "USAGE", key, "SAMPLES", "0");
                System.out.printf(
                        "MEMORY USAGE %-8s 기본(SAMPLES 5) %,13d B %6.2fms · SAMPLES 0 %,13d B %7.2fms%n",
                        key, est, estMs, exact, ms(t));
            }
            System.out.println("## (2) redis-cli --bigkeys (요약 부분만)");
            String big = cli("redis-lab-solo", "--bigkeys");
            boolean on = false;
            for (String line : big.split("\n")) {
                if (line.contains("summary")) on = true;
                if (on && !line.isBlank()) System.out.println(line);
            }
            c.slowlogReset();
            System.out.println("## (3) 통째로 읽기 — 옆 연결은 1ms마다 GET");
            watch(b, "HGETALL big:hash", () -> {
                long before = Long.parseLong(info(c, "stats", "total_net_output_bytes"));
                long s = System.nanoTime();
                Map<String, String> m = c.hgetall("big:hash");
                double took = ms(s);
                long after = Long.parseLong(info(c, "stats", "total_net_output_bytes"));
                System.out.printf(
                        "   필드 %,d개 · 응답 %,d 바이트 (INFO total_net_output_bytes 차이) · 받는 쪽 %.0fms%n",
                        m.size(), after - before, took);
            });
            watch(b, "HSCAN COUNT 1000 끝까지", () -> {
                ScanCursor cur = ScanCursor.INITIAL;
                long calls = 0, found = 0;
                do {
                    MapScanCursor<String, String> r = c.hscan("big:hash", cur, ScanArgs.Builder.limit(1000));
                    calls++;
                    found += r.getMap().size();
                    cur = r;
                } while (!cur.isFinished());
                System.out.printf("   HSCAN %,d번 호출 · 필드 %,d개%n", calls, found);
            });
            watch(b, "LRANGE big:list 0 99", () -> c.lrange("big:list", 0, 99));
            System.out.println("## (4) 지우기 — 지운 연결이 받은 시간 · 옆 GET");
            System.out.println("lazyfree-lazy-user-del = "
                    + c.configGet("lazyfree-lazy-user-del").get("lazyfree-lazy-user-del"));
            for (String type : List.of("hash", "list")) {
                for (String how : List.of("DEL", "UNLINK", "DEL + lazyfree-lazy-user-del yes")) {
                    String key = "big:" + type;
                    if (c.exists(key) == 0) {
                        if (type.equals("hash")) buildHash(a.async(), key, n);
                        else buildList(a.async(), key, n);
                    }
                    if (how.startsWith("DEL +")) c.configSet("lazyfree-lazy-user-del", "yes");
                    long freedBefore = Long.parseLong(info(c, "memory", "lazyfreed_objects"));
                    watch(b, how.replace(" + lazyfree-lazy-user-del yes", "(lazyfree)") + " " + key, () -> {
                        if (how.startsWith("UNLINK")) c.unlink(key);
                        else c.del(key);
                    });
                    sleep(200);
                    long freedAfter = Long.parseLong(info(c, "memory", "lazyfreed_objects"));
                    System.out.printf("   lazyfreed_objects +%d (뒤 스레드가 풀어 준 객체 수)%n", freedAfter - freedBefore);
                    c.configSet("lazyfree-lazy-user-del", "no");
                }
            }
            System.out.println("## (5) (3) 부터 SLOWLOG 에 남은 것 — Redis 안에서 걸린 시간 (10ms 넘은 명령만)");
            slowlog(c);
        }
    }

    /** SLOWLOG GET 을 한 줄씩: 걸린 µs 와 명령 앞부분. 오래된 것부터. */
    static void slowlog(RedisCommands<String, String> c) {
        List<Object> entries = new ArrayList<>(c.slowlogGet(50));
        java.util.Collections.reverse(entries);
        for (Object o : entries) {
            List<?> e = (List<?>) o;
            List<?> argv = (List<?>) e.get(3);
            String cmd =
                    String.join(" ", argv.stream().limit(3).map(String::valueOf).toList());
            System.out.printf("%,12d µs  %s%n", (Long) e.get(2), cmd);
        }
    }

    static void buildHash(RedisAsyncCommands<String, String> c, String key, int n) throws Exception {
        List<RedisFuture<Long>> fs = new ArrayList<>();
        for (int i = 0; i < n; i += 1000) {
            Map<String, String> m = new LinkedHashMap<>();
            for (int j = i; j < Math.min(n, i + 1000); j++)
                m.put(String.format("f:%07d", j), String.format("v:%07d", j));
            fs.add(c.hset(key, m));
        }
        for (RedisFuture<Long> f : fs) f.get(120, TimeUnit.SECONDS);
    }

    static void buildList(RedisAsyncCommands<String, String> c, String key, int n) throws Exception {
        List<RedisFuture<Long>> fs = new ArrayList<>();
        for (int i = 0; i < n; i += 1000) {
            String[] vs = new String[Math.min(n, i + 1000) - i];
            for (int j = 0; j < vs.length; j++) vs[j] = String.format("v:%07d", i + j);
            fs.add(c.rpush(key, vs));
        }
        for (RedisFuture<Long> f : fs) f.get(120, TimeUnit.SECONDS);
    }
}
