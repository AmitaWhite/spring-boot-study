package com.example.demo.notes.cache.sc;

import com.example.demo.notes.cache.app.Boot;
import com.example.demo.notes.cache.app.Product;
import com.example.demo.notes.cache.app.ProductMapper;
import com.example.demo.notes.cache.app.QueryCounter;
import com.example.demo.notes.cache.common.Box;
import com.example.demo.notes.cache.common.Lat;
import com.example.demo.notes.cache.common.OpenLoop;
import com.example.demo.notes.cache.common.Opt;
import com.example.demo.notes.cache.common.Text;
import com.zaxxer.hikari.HikariDataSource;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongConsumer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.cache.RedisCacheWriter;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * S6 스탬피드 — 인기 키 하나가 만료되는 순간 DB 로 몰리는 조회.
 *
 * 인기 키 하나에 열린 루프 λ(회/초)로 요청한다. 캐시가 비면 "재계산"으로 SELECT … SLEEP(T)를 한다.
 * 만료는 3초마다 정해진 시각에 일으킨다(로컬 캐시에는 TTL 이 없어서 모든 조건을 같은 방법으로 맞춘다):
 * Spring 캐시 조건은 cache.evict, 직접 만든 cache-aside 는 DEL. 논리적 만료 · XFetch 는 값에 적힌 만료 시각을 쓴다.
 * 서버 스레드 흉내로 플랫폼 스레드 200개(Tomcat 기본 최대)에서 요청을 처리한다. Hikari 풀은 기본 10.
 *
 * 1부: 쿼리 수 ≈ λ × T ? (방어 없음, λ{100,500} × T{50,200}ms, 만료 5번)
 * 2부: 막는 법 (λ=500, T=200ms) — 다른 키 100개에 200회/초를 같이 보내 "옆 요청"의 지연도 본다
 * 3부: TTL 지터 — 키 1,000개를 한꺼번에 채우고 TTL 고정 vs ±20%
 * 4부: lockingRedisCacheWriter 의 잠금이 남으면
 */
public final class StampedeLab {

    private StampedeLab() {}

    static final long HOT = 42;
    static volatile double recomputeSec = 0.2;

    public static class Svc {
        @Autowired
        ProductMapper mapper;

        @Cacheable(value = "p", key = "#id")
        public Product find(long id) {
            return mapper.findSlow(id, id == HOT ? recomputeSec : 0);
        }
    }

    public static class SvcSync {
        @Autowired
        ProductMapper mapper;

        @Cacheable(value = "p", key = "#id", sync = true)
        public Product find(long id) {
            return mapper.findSlow(id, id == HOT ? recomputeSec : 0);
        }
    }

    /** 캐시 전체를 잠그는 writer(lockingRedisCacheWriter). */
    public static class Locking {
        @Bean
        RedisCacheManager cacheManager(RedisConnectionFactory cf) {
            return RedisCacheManager.builder(RedisCacheWriter.lockingRedisCacheWriter(cf))
                    .cacheDefaults(RedisCacheConfiguration.defaultCacheConfig())
                    .build();
        }
    }

    /**
     * 직접 만든 cache-aside (StringRedisTemplate). 값 = "가격|논리적 만료(ms)|재계산 시간(ms)".
     */
    public static class Aside {
        @Autowired
        StringRedisTemplate redis;

        @Autowired
        ProductMapper mapper;

        final AtomicLong stale = new AtomicLong();
        final SplittableRandom rnd = new SplittableRandom(5);
        static volatile long softTtlMs = 3000;

        String key(long id) {
            return "aside:" + id;
        }

        String load(long id) {
            long t0 = System.currentTimeMillis();
            Product p = mapper.findSlow(id, id == HOT ? recomputeSec : 0);
            long d = System.currentTimeMillis() - t0;
            return p.getPrice() + "|" + (System.currentTimeMillis() + softTtlMs) + "|" + d;
        }

        /** 방어 없음. */
        public String plain(long id) {
            String v = redis.opsForValue().get(key(id));
            if (v == null) {
                v = load(id);
                redis.opsForValue().set(key(id), v);
            }
            return v;
        }

        /** 키별 락: SET NX PX 를 얻은 한 명만 재계산, 나머지는 20ms 마다 다시 본다. */
        public String lock(long id) {
            String k = key(id);
            while (true) {
                String v = redis.opsForValue().get(k);
                if (v != null) {
                    return v;
                }
                if (Boolean.TRUE.equals(redis.opsForValue().setIfAbsent("lock:" + k, "1", Duration.ofSeconds(5)))) {
                    try {
                        v = redis.opsForValue().get(k); // 락을 얻는 사이 누가 채웠을 수 있다
                        if (v == null) {
                            v = load(id);
                            redis.opsForValue().set(k, v);
                        }
                        return v;
                    } finally {
                        redis.delete("lock:" + k);
                    }
                }
                Box.sleep(20);
            }
        }

        /** 논리적 만료: 값은 지우지 않고, 논리적 만료가 지났으면 락을 얻은 한 명만 갱신하고 나머지는 옛 값을 돌려준다. */
        public String logical(long id) {
            String k = key(id);
            String v = redis.opsForValue().get(k);
            if (v == null) {
                return lock(id);
            }
            long soft = Long.parseLong(v.split("\\|")[1]);
            if (System.currentTimeMillis() < soft) {
                return v;
            }
            if (Boolean.TRUE.equals(redis.opsForValue().setIfAbsent("lock:" + k, "1", Duration.ofSeconds(5)))) {
                try {
                    String nv = load(id);
                    redis.opsForValue().set(k, nv);
                    return nv;
                } finally {
                    redis.delete("lock:" + k);
                }
            }
            stale.incrementAndGet();
            return v;
        }

        /** XFetch(확률적 조기 갱신): now − δ·β·ln(U) ≥ 만료 이면 만료 전에 미리 갱신(β = 1). */
        public String xfetch(long id) {
            String k = key(id);
            String v = redis.opsForValue().get(k);
            if (v == null) {
                return lock(id);
            }
            String[] f = v.split("\\|");
            long soft = Long.parseLong(f[1]);
            long delta = Long.parseLong(f[2]);
            double u;
            synchronized (rnd) {
                u = rnd.nextDouble();
            }
            long now = System.currentTimeMillis();
            if (now - delta * Math.log(u) >= soft) {
                String nv = load(id);
                redis.opsForValue().set(k, nv);
                return nv;
            }
            return v;
        }
    }

    public static void main(String[] args) throws Exception {
        Opt o = new Opt(args);
        Box.up();
        OpenLoop.threads = 200;
        String part = o.str("part", "all");
        if (part.equals("all") || part.equals("grid")) {
            grid(o);
        }
        if (part.equals("all") || part.equals("defense")) {
            defense(o);
        }
        if (part.equals("all") || part.equals("jitter")) {
            jitter(o);
        }
        if (part.equals("all") || part.equals("lock")) {
            stuckLock();
        }
    }

    static ConfigurableApplicationContext start(String cacheType, int pool, Class<?>... extra) {
        Map<String, Object> p = Boot.base();
        p.put("spring.cache.type", cacheType);
        p.put("spring.datasource.hikari.maximum-pool-size", String.valueOf(pool));
        p.put("spring.datasource.hikari.minimum-idle", String.valueOf(pool));
        List<Class<?>> cls = new ArrayList<>(List.of(Svc.class, SvcSync.class, Aside.class));
        cls.addAll(List.of(extra));
        return Boot.start(p, false, cls.toArray(Class<?>[]::new));
    }

    interface Hot {
        void get(long id) throws Exception;
    }

    interface Expire {
        void now();
    }

    record Result(
            double queriesPerExpiry, Lat hot, Lat other, long maxInDb, long maxAwaiting, long errors, String send) {}

    /** λ 로 인기 키를, otherRate 로 다른 키 100개를 요청하며 3초마다 만료. */
    static Result measure(
            ConfigurableApplicationContext ctx, double rate, double otherRate, int expiries, Hot hot, Expire expire)
            throws Exception {
        return measure(ctx, rate, otherRate, expiries, hot, hot, expire);
    }

    /** other: 옆 요청(다른 키)을 처리하는 방법. 만료가 없는 길로 보내야 인기 키의 조회 수만 센다. */
    static Result measure(
            ConfigurableApplicationContext ctx,
            double rate,
            double otherRate,
            int expiries,
            Hot hot,
            Hot other,
            Expire expire)
            throws Exception {
        QueryCounter qc = ctx.getBean(QueryCounter.class);
        HikariDataSource ds = ctx.getBean(HikariDataSource.class);
        // 데우기: 인기 키 · 다른 키를 채우고, JIT 를 조금 돌린다
        for (long id = 1000; id < 1100; id++) {
            other.get(id);
        }
        hot.get(HOT);
        for (int i = 0; i < 2000; i++) {
            other.get(1000 + i % 100);
            hot.get(HOT);
        }
        qc.reset();
        AtomicLong maxAwait = new AtomicLong();
        Thread sampler = Thread.ofPlatform().daemon(true).start(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                maxAwait.accumulateAndGet(ds.getHikariPoolMXBean().getThreadsAwaitingConnection(), Math::max);
                try {
                    Thread.sleep(5);
                } catch (InterruptedException e) {
                    return;
                }
            }
        });
        long durationMs = 3000L * expiries; // 만료는 0.5초, 3.5초 … → expiries 번
        long expireEvery = (long) (rate * 3);
        LongConsumer tick = i -> {
            if (expire != null && i > 0 && i % expireEvery == (long) (rate * 0.5)) {
                expire.now(); // 첫 만료는 0.5초, 그 뒤 3초마다
            }
        };
        CompletableFuture<OpenLoop> others = otherRate <= 0
                ? null
                : CompletableFuture.supplyAsync(
                        () -> OpenLoop.run(otherRate, durationMs, 5000, 30_000, i -> other.get(1000 + i % 100)));
        OpenLoop hl = OpenLoop.run(rate, durationMs, 5000, 30_000, i -> hot.get(HOT), tick);
        OpenLoop ol = others == null ? null : others.get(60, TimeUnit.SECONDS);
        sampler.interrupt();
        return new Result(
                (double) qc.db.get() / expiries,
                hl.latency(),
                ol == null ? null : ol.latency(),
                qc.maxInDb.get(),
                maxAwait.get(),
                hl.errors() + hl.incomplete + hl.dropped.get(),
                hl.sendCheck(rate));
    }

    static void grid(Opt o) throws Exception {
        int expiries = o.i("expiries", 5);
        System.out.println(
                "## S6-1 방어 없음: 만료 1번에 DB 조회가 몇 개? (Redis @Cacheable, 만료 " + expiries + "번, Hikari 풀 10, 서버 스레드 200)");
        System.out.println(Text.pad("λ(회/초)", 14) + Text.pad("T", 8) + Text.rpad("λ×T", 6) + Text.rpad("조회/만료", 11)
                + Text.rpad("p50", 9) + Text.rpad("p99", 9) + Text.rpad("최대", 9) + Text.rpad("동시 DB", 9)
                + Text.rpad("풀 대기", 9) + "  송신");
        int[][] cases = {{100, 50, 10}, {100, 200, 10}, {500, 50, 10}, {500, 200, 10}, {500, 200, 100}};
        for (int[] c : cases) {
            recomputeSec = c[1] / 1000.0;
            Box.redisCli("FLUSHALL");
            try (ConfigurableApplicationContext ctx = start("redis", c[2])) {
                Svc s = ctx.getBean(Svc.class);
                Cache cache = ctx.getBean(CacheManager.class).getCache("p");
                Result r = measure(ctx, c[0], 0, expiries, s::find, () -> cache.evict(HOT));
                System.out.println(Text.pad(c[0] + (c[2] == 100 ? " (풀 100)" : ""), 14) + Text.pad(c[1] + "ms", 8)
                        + Text.rpad(String.valueOf(c[0] * c[1] / 1000), 6)
                        + Text.rpad(String.format("%.1f", r.queriesPerExpiry), 11) + Text.rpad(Lat.ms(r.hot.pct(50)), 9)
                        + Text.rpad(Lat.ms(r.hot.pct(99)), 9) + Text.rpad(Lat.ms(r.hot.max()), 9)
                        + Text.rpad(String.valueOf(r.maxInDb), 9) + Text.rpad(String.valueOf(r.maxAwaiting), 9) + "  "
                        + r.send);
            }
        }
        System.out.println();
    }

    static void defense(Opt o) throws Exception {
        int expiries = o.i("expiries", 5);
        recomputeSec = 0.2;
        double rate = 500;
        System.out.println("## S6-2 막는 법: λ=500회/초, 재계산 200ms, 만료 " + expiries + "번. 옆 요청 = 다른 키 100개에 200회/초");
        System.out.println(Text.pad("조건", 40) + Text.rpad("조회/만료", 10) + Text.rpad("p50", 9) + Text.rpad("p99", 9)
                + Text.rpad("최대", 9) + Text.rpad("옆 p99", 9) + Text.rpad("옆 최대", 9) + Text.rpad("옛 값", 7) + "  송신");
        record D(String kind, String name, String type, Class<?>[] extra) {}
        List<D> ds = List.of(
                new D("plain", "방어 없음 (@Cacheable, Redis)", "redis", new Class<?>[0]),
                new D("sync", "sync=true, Redis", "redis", new Class<?>[0]),
                new D("sync", "sync=true, 로컬(simple)", "simple", new Class<?>[0]),
                new D("sync", "sync=true, lockingRedisCacheWriter", "redis", new Class<?>[] {Locking.class}),
                new D("lock", "직접: 키별 SET NX 락 + 20ms 재확인", "redis", new Class<?>[0]),
                new D("logical", "직접: 논리적 만료(옛 값 주며 1명 갱신)", "redis", new Class<?>[0]),
                new D("xfetch", "직접: XFetch(β=1)", "redis", new Class<?>[0]));
        String only = o.str("only", ""); // 예: --ca.only=xfetch (kind 이름, 쉼표로 여럿)
        for (D d : ds) {
            if (!only.isEmpty() && !List.of(only.split(",")).contains(d.kind)) {
                continue;
            }
            Box.redisCli("FLUSHALL");
            try (ConfigurableApplicationContext ctx = start(d.type, 10, d.extra)) {
                Cache cache = ctx.getBean(CacheManager.class).getCache("p");
                Aside a = ctx.getBean(Aside.class);
                StringRedisTemplate st = ctx.getBean(StringRedisTemplate.class);
                Hot hot;
                Hot other = null;
                Expire ex;
                switch (d.kind) {
                    case "plain" -> {
                        hot = ctx.getBean(Svc.class)::find;
                        ex = () -> cache.evict(HOT);
                    }
                    case "lock" -> {
                        hot = a::lock;
                        ex = () -> st.delete(a.key(HOT));
                    }
                    case "logical" -> {
                        hot = a::logical;
                        other = a::plain;
                        ex = null;
                    }
                    case "xfetch" -> {
                        hot = a::xfetch;
                        other = a::plain;
                        ex = null;
                    }
                    default -> {
                        hot = ctx.getBean(SvcSync.class)::find;
                        ex = () -> cache.evict(HOT);
                    }
                }
                if (ex == null) {
                    Aside.softTtlMs = 3000; // 논리적 만료 3초: 다른 조건의 "3초마다 만료"와 맞춘다
                }
                Result r = measure(ctx, rate, 200, expiries, hot, other == null ? hot : other, ex);
                System.out.println(Text.pad(d.name, 40) + Text.rpad(String.format("%.1f", r.queriesPerExpiry), 10)
                        + Text.rpad(Lat.ms(r.hot.pct(50)), 9) + Text.rpad(Lat.ms(r.hot.pct(99)), 9)
                        + Text.rpad(Lat.ms(r.hot.max()), 9) + Text.rpad(Lat.ms(r.other.pct(99)), 9)
                        + Text.rpad(Lat.ms(r.other.max()), 9) + Text.rpad(String.valueOf(a.stale.get()), 7) + "  "
                        + r.send);
            }
        }
        if (only.isEmpty() || only.contains("two")) {
            twoServers(expiries);
        }
        System.out.println();
    }

    /** "서버 2대": 로컬 캐시 + sync=true 인 앱 두 개가 같은 DB 를 본다. 요청은 번갈아. */
    static void twoServers(int expiries) throws Exception {
        try (ConfigurableApplicationContext a = start("simple", 10);
                ConfigurableApplicationContext b = start("simple", 10)) {
            SvcSync sa = a.getBean(SvcSync.class);
            SvcSync sb = b.getBean(SvcSync.class);
            Cache ca = a.getBean(CacheManager.class).getCache("p");
            Cache cb = b.getBean(CacheManager.class).getCache("p");
            QueryCounter qb = b.getBean(QueryCounter.class);
            AtomicLong flip = new AtomicLong();
            Hot hot = id -> {
                if ((flip.incrementAndGet() & 1) == 0) {
                    sa.find(id);
                } else {
                    sb.find(id);
                }
            };
            for (int i = 0; i < 20; i++) {
                hot.get(HOT); // 두 서버 모두 채운다
            }
            for (int i = 0; i < 400; i++) {
                hot.get(1000 + i % 100); // measure 의 데우기가 b 에서 조회를 만들지 않게
            }
            qb.reset();
            Result r = measure(a, 500, 0, expiries, hot, () -> {
                ca.evict(HOT);
                cb.evict(HOT);
            });
            // measure 는 a 의 카운터만 센다: b 것을 더한다(데우기 뒤부터)
            double total = r.queriesPerExpiry + (double) qb.db.get() / expiries;
            System.out.println(Text.pad("sync=true, 로컬, 서버 2대", 40) + Text.rpad(String.format("%.1f", total), 10)
                    + Text.rpad(Lat.ms(r.hot.pct(50)), 9) + Text.rpad(Lat.ms(r.hot.pct(99)), 9)
                    + Text.rpad(Lat.ms(r.hot.max()), 9) + Text.rpad("-", 9) + Text.rpad("-", 9) + Text.rpad("-", 7)
                    + "  " + r.send);
        }
    }

    /** 키 1,000개를 한꺼번에 채우고 TTL 고정 vs ±20%. 모든 키를 고르게 2,000회/초로 읽는다. */
    static void jitter(Opt o) throws Exception {
        recomputeSec = 0;
        int keys = 1000;
        long ttlMs = o.i("ttl", 10_000);
        System.out.println("## S6-3 TTL 지터: 키 1,000개를 한꺼번에 채움, TTL " + ttlMs / 1000 + "초, 키를 고르게 2,000회/초로 읽음");
        System.out.println("초당 DB 조회 수 (채운 뒤 0 ~ 24초)");
        for (double jit : new double[] {0, 0.2}) {
            Box.redisCli("FLUSHALL");
            try (ConfigurableApplicationContext ctx = start("redis", 10)) {
                StringRedisTemplate st = ctx.getBean(StringRedisTemplate.class);
                ProductMapper mapper = ctx.getBean(ProductMapper.class);
                QueryCounter qc = ctx.getBean(QueryCounter.class);
                SplittableRandom rnd = new SplittableRandom(3);
                Hot get = id -> {
                    String k = "j:" + id;
                    if (st.opsForValue().get(k) == null) {
                        Product p = mapper.findById(id);
                        long ttl = jit == 0 ? ttlMs : (long) (ttlMs * (1 - jit + 2 * jit * rndDouble(rnd)));
                        st.opsForValue().set(k, String.valueOf(p.getPrice()), Duration.ofMillis(ttl));
                    }
                };
                for (long id = 1; id <= keys; id++) {
                    get.get(id); // 한꺼번에 채움(배포 직후 · 캐시 비우기 뒤)
                }
                qc.reset();
                long[] perSec = new long[24];
                long t0 = System.nanoTime();
                AtomicLong last = new AtomicLong();
                OpenLoop.run(2000, 24_000, 5000, 10_000, i -> get.get(1 + i % keys), i -> {
                    int sec = (int) ((System.nanoTime() - t0) / 1_000_000_000L);
                    if (sec < 24) {
                        long now = qc.db.get();
                        perSec[sec] += now - last.getAndSet(now);
                    }
                });
                StringBuilder sb = new StringBuilder(Text.pad(jit == 0 ? "고정" : "±20%", 6));
                long max = 0;
                for (long v : perSec) {
                    sb.append(Text.rpad(String.valueOf(v), 5));
                    max = Math.max(max, v);
                }
                System.out.println(sb + "   최대 " + max);
            }
        }
        System.out.println();
    }

    static double rndDouble(SplittableRandom r) {
        synchronized (r) {
            return r.nextDouble();
        }
    }

    /** lockingRedisCacheWriter: 잠금을 쥔 채 앱이 죽으면(잠금 키가 남으면) 그 캐시는? */
    static void stuckLock() throws Exception {
        recomputeSec = 0;
        Box.redisCli("FLUSHALL");
        System.out.println("## S6-4 lockingRedisCacheWriter 의 잠금이 남으면");
        try (ConfigurableApplicationContext ctx = start("redis", 10, Locking.class)) {
            SvcSync s = ctx.getBean(SvcSync.class);
            s.find(1);
            Box.redisCli("SET", "p~lock", ""); // 잠금을 쥔 앱이 죽은 상황(잠금 키에 TTL 이 없다)
            System.out.println("잠금 키 TTL: " + Box.redisCli("TTL", "p~lock") + " (−1 = 만료 없음)");
            CompletableFuture<Product> f = CompletableFuture.supplyAsync(() -> s.find(1)); // 이미 캐시에 있는 키
            long t0 = System.nanoTime();
            boolean done;
            try {
                f.get(5, TimeUnit.SECONDS);
                done = true;
            } catch (java.util.concurrent.TimeoutException e) {
                done = false;
            }
            System.out.printf("캐시에 있는 키 조회: %s (%.1f초)%n", done ? "끝남" : "5초 안에 안 끝남", (System.nanoTime() - t0) / 1e9);
            Box.redisCli("DEL", "p~lock");
            t0 = System.nanoTime();
            f.get(10, TimeUnit.SECONDS);
            System.out.printf("잠금 키를 지우자 %.0fms 뒤 끝남%n", (System.nanoTime() - t0) / 1e6);
        }
        System.out.println();
    }
}
