package com.example.demo.notes.cache.sc;

import com.example.demo.notes.cache.app.Boot;
import com.example.demo.notes.cache.app.QueryCounter;
import com.example.demo.notes.cache.common.Box;
import com.example.demo.notes.cache.common.Opt;
import com.example.demo.notes.cache.common.Text;
import com.example.demo.notes.cache.common.Zipf;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisFuture;
import io.lettuce.core.SetArgs;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.async.RedisAsyncCommands;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * S9 Redis 가 꽉 차면 — maxmemory 와 교체 정책.
 *
 * 값 1KB 짜리 키 10만 개를 Zipf(s=1.0)로 cache-aside(GET → 없으면 SET) 한다. DB 대신 값을 만들어 넣는다.
 * maxmemory 는 키 약 5,000개(5%)가 들어가게 MEMORY USAGE 로 잰 키당 크기에서 정한다(S8 의 5% 와 비교).
 * 20만 번 데운 뒤 30만 번을 센다. 덤: scan(인기 없는 키 2만 개를 한 번씩) 뒤 1만 요청 창의 적중률.
 * 마지막으로 Spring @Cacheable 에서 noeviction 으로 꽉 찼을 때 요청이 어떻게 되는지.
 */
public final class PolicyLab {

    private PolicyLab() {}

    static final int N = 100_000;
    static final String VALUE = "x".repeat(1000);

    public static void main(String[] args) throws Exception {
        Opt o = new Opt(args);
        Box.up();
        RedisClient client = RedisClient.create("redis://127.0.0.1:" + Box.REDIS_PORT);
        try (StatefulRedisConnection<String, String> c = client.connect()) {
            RedisAsyncCommands<String, String> a = c.async();
            c.sync().flushall();
            long base = Long.parseLong(info(c, "used_memory"));
            c.sync().set("probe", VALUE);
            long per = c.sync().memoryUsage("probe");
            c.sync().del("probe");
            int fit = o.i("fit", 5000);
            long max = base + (long) fit * per;
            System.out.println("## S9 maxmemory · 교체 정책 — 값 1KB, 키 10만 개, Zipf s=1.0, 데우기 20만 · 측정 30만 요청");
            System.out.println("빈 Redis used_memory " + base / 1024 + "KB, 키 하나 MEMORY USAGE " + per + "B → maxmemory "
                    + max / 1024 + "KB (키 약 " + fit + "개 예상)");
            System.out.println(Text.pad("정책", 30) + Text.rpad("적중률", 8) + Text.rpad("키 수", 8) + Text.rpad("쫓겨남", 9)
                    + Text.rpad("SET 실패", 10) + "  scan 뒤 1만 요청 창 적중률(%) 1 · 2 · 3 · 5 · 10번째");
            String[][] ps = {
                {"noeviction", "noeviction (Redis 기본)"},
                {"allkeys-lru", "allkeys-lru"},
                {"allkeys-lfu", "allkeys-lfu"},
                {"volatile-lru", "volatile-lru, TTL 없는 키"},
                {"volatile-lru-ttl", "volatile-lru, 모든 키 TTL 1시간"}
            };
            for (String[] p : ps) {
                c.sync().flushall();
                c.sync().configSet("maxmemory", "0");
                c.sync().configSet("maxmemory-policy", p[0].replace("-ttl", ""));
                c.sync().configSet("maxmemory", String.valueOf(max));
                boolean ttl = p[0].endsWith("-ttl");
                Zipf z = new Zipf(N, 1.0, 1);
                run(a, z, 200_000, ttl, new long[3]);
                c.sync().configResetstat();
                long[] r = new long[3]; // 적중, 요청, SET 실패
                long t0 = System.nanoTime();
                run(a, z, 300_000, ttl, r);
                double perSec = 300_000 / ((System.nanoTime() - t0) / 1e9);
                long evicted = Long.parseLong(info(c, "evicted_keys"));
                long keys = c.sync().dbsize();
                // scan: 가장 인기 없는 순위의 키 2만 개를 한 번씩 읽는다(없으니 채운다)
                List<String> cold = new ArrayList<>();
                for (int i = 0; i < 20_000; i++) {
                    cold.add("k:" + z.keyOfRank(N - 1 - i));
                }
                long[] dummy = new long[3];
                runKeys(a, cold, ttl, dummy);
                StringBuilder w = new StringBuilder();
                for (int win = 1; win <= 10; win++) {
                    long[] x = new long[3];
                    run(a, z, 10_000, ttl, x);
                    if (win == 1 || win == 2 || win == 3 || win == 5 || win == 10) {
                        w.append(String.format("%5.1f", 100.0 * x[0] / x[1]));
                    }
                }
                System.out.println(Text.pad(p[1], 30) + Text.rpad(String.format("%.1f%%", 100.0 * r[0] / r[1]), 8)
                        + Text.rpad(String.valueOf(keys), 8) + Text.rpad(String.valueOf(evicted), 9)
                        + Text.rpad(String.valueOf(r[2]), 10) + "  " + w
                        + String.format("   (요청 %,.0f회/초)", perSec));
            }
            c.sync().configSet("maxmemory", "0");
            c.sync().configSet("maxmemory-policy", "noeviction");
            c.sync().flushall();
        } finally {
            client.shutdown();
        }
        springNoEviction();
    }

    static String info(StatefulRedisConnection<String, String> c, String key) {
        for (String line : c.sync().info("all").split("\r?\n")) {
            if (line.startsWith(key + ":")) {
                return line.substring(key.length() + 1).trim();
            }
        }
        return "-1";
    }

    /** cache-aside 요청 n 번: 200개씩 GET 을 한꺼번에 보내고, 없는 것만 SET. r = {적중, 요청, SET 실패}. */
    static void run(RedisAsyncCommands<String, String> a, Zipf z, int n, boolean ttl, long[] r) throws Exception {
        List<String> batch = new ArrayList<>(200);
        for (int i = 0; i < n; i++) {
            batch.add("k:" + z.next());
            if (batch.size() == 200) {
                runKeys(a, batch, ttl, r);
                batch.clear();
            }
        }
        if (!batch.isEmpty()) {
            runKeys(a, batch, ttl, r);
        }
    }

    static void runKeys(RedisAsyncCommands<String, String> a, List<String> keys, boolean ttl, long[] r)
            throws Exception {
        for (int from = 0; from < keys.size(); from += 200) {
            List<String> ks = keys.subList(from, Math.min(keys.size(), from + 200));
            List<RedisFuture<String>> gets = new ArrayList<>();
            for (String k : ks) {
                gets.add(a.get(k));
            }
            List<RedisFuture<String>> sets = new ArrayList<>();
            for (int i = 0; i < ks.size(); i++) {
                r[1]++;
                if (gets.get(i).get() != null) {
                    r[0]++;
                } else {
                    sets.add(ttl ? a.set(ks.get(i), VALUE, SetArgs.Builder.ex(3600)) : a.set(ks.get(i), VALUE));
                }
            }
            for (RedisFuture<String> f : sets) {
                try {
                    f.get();
                } catch (Exception e) {
                    r[2]++;
                }
            }
        }
    }

    /** Spring @Cacheable: noeviction 으로 꽉 찬 Redis 에 넣으려 하면. */
    static void springNoEviction() {
        Box.redisCli("FLUSHALL");
        Box.redisCli("CONFIG", "SET", "maxmemory-policy", "noeviction");
        Map<String, Object> p = Boot.base();
        p.put("spring.cache.type", "redis");
        try (ConfigurableApplicationContext ctx = Boot.start(p, false, NullLab.Plain.class)) {
            NullLab.Plain svc = ctx.getBean(NullLab.Plain.class);
            QueryCounter qc = ctx.getBean(QueryCounter.class);
            svc.find(1); // 연결 · 클래스 데우기
            // 지금 쓰는 양보다 낮게 상한을 걸어 "이미 꽉 찬" 상태를 만든다.
            // (처음엔 지금 쓰는 양과 같게 걸었더니 100개 중 84개가 들어갔다: 그때 잰 used_memory 에
            //  일시적인 몫(응답 버퍼 등)이 섞여 상한이 높게 잡힌 것으로 보인다)
            long used = Box.redisInfo("memory", "used_memory");
            Box.redisCli("CONFIG", "SET", "maxmemory", String.valueOf(used / 2));
            qc.reset();
            int ok = 0;
            int fail = 0;
            String first = "";
            for (long id = 10; id < 110; id++) {
                try {
                    svc.find(id);
                    ok++;
                } catch (Exception e) {
                    if (fail++ == 0) {
                        first = e.getClass().getSimpleName() + " ← " + KeyLab.first(SerialLab.rootMsg(e));
                    }
                }
            }
            System.out.println();
            System.out.println("## S9 덤 — noeviction 으로 꽉 찬 Redis, @Cacheable 로 새 상품 100개 조회");
            System.out.println("성공 " + ok + " · 실패 " + fail + " · DB 조회 " + qc.db.get() + "번 · 예외 " + first);
        } finally {
            Box.redisCli("CONFIG", "SET", "maxmemory", "0");
        }
    }
}
