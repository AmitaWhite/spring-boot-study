package com.example.demo.notes.cache.sc;

import com.example.demo.notes.cache.app.Boot;
import com.example.demo.notes.cache.app.Product;
import com.example.demo.notes.cache.app.ProductMapper;
import com.example.demo.notes.cache.common.Box;
import com.example.demo.notes.cache.common.Opt;
import com.example.demo.notes.cache.common.Text;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.autoconfigure.cache.RedisCacheManagerBuilderCustomizer;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.CachePut;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * S5 "수정했는데 옛날 값이 나와요" — 무효화 순서 · 트랜잭션 · 롤백.
 *
 * 1부 결정적 타임라인: latch 로 끼어드는 순서를 일부러 만들어 사고를 한 번씩 재현한다.
 * 2부 통계: 리더 8개가 인기 키 20개를 쉬지 않고 @Cacheable 로 읽는 동안, 라이터 하나가 쓰기 N번을 한다.
 *   쓰기마다 정착 시간을 기다린 뒤 "그 키의 캐시 version < DB version" 이면 낡은 쓰기로 센다.
 *   리더는 트랜잭션 밖(autocommit)에서 읽는다. 캐시 TTL 은 없다(Boot 기본): 낡은 값이 스스로 사라지지 않는다.
 *   - 자연: 지연 주입 없음
 *   - 지연 주입: 리더는 "DB 읽기 뒤 · 캐시에 넣기 전"에, 라이터는 트랜잭션 안에서 일(20ms)을 더 한다
 */
public final class InvalidLab {

    private InvalidLab() {}

    // ---------------------------------------------------------------- 공통 빈

    /** 리더: @Cacheable 조회. DB 읽기 뒤 readDelayMs 만큼 쉬고 돌려준다(캐시에 넣기 전 지연). */
    public static class Reader {
        static volatile long readDelayMs;
        static volatile Runnable afterRead;

        @Autowired
        ProductMapper mapper;

        @Cacheable(value = "product", key = "#id")
        public Product find(long id) {
            Product p = mapper.findById(id);
            Runnable h = afterRead;
            if (h != null) {
                h.run();
            }
            if (readDelayMs > 0) {
                Box.sleep(readDelayMs);
            }
            return p;
        }

        @Cacheable(value = "byCat", key = "#category")
        public List<Product> byCategory(String category) {
            return mapper.findByCategory(category, 5);
        }
    }

    /** 라이터 쪽 빈들. workMs: 트랜잭션 안에서 UPDATE 뒤에 하는 다른 일. */
    public static class Writer {
        static volatile long workMs;

        @Autowired
        ProductMapper mapper;

        @Autowired
        Evictor evictor;

        @Autowired
        ApplicationEventPublisher events;

        /** 트랜잭션: UPDATE → 일 → 커밋. 캐시는 건드리지 않는다. */
        @Transactional
        public void update(long id, int price) {
            mapper.updatePrice(id, price);
            work();
        }

        /** 같은 메서드에 @Transactional + @CacheEvict. 둘 중 무엇이 바깥인지는 order 설정에 달렸다. */
        @Transactional
        @CacheEvict(value = "product", key = "#id")
        public void updateAndEvict(long id, int price) {
            mapper.updatePrice(id, price);
            work();
        }

        /** 바깥 서비스의 @Transactional 이 다른 빈의 @CacheEvict 메서드를 부른다(실제 코드에서 흔한 모양). */
        @Transactional
        public void updateThenCallEvictor(long id, int price) {
            mapper.updatePrice(id, price);
            evictor.evict(id);
            work();
        }

        /** 커밋 뒤 이벤트로 지운다. */
        @Transactional
        public void updateAndPublish(long id, int price) {
            mapper.updatePrice(id, price);
            events.publishEvent(new Changed(id));
            work();
        }

        static void work() {
            if (workMs > 0) {
                Box.sleep(workMs);
            }
        }
    }

    public static class Evictor {
        @CacheEvict(value = "product", key = "#id")
        public void evict(long id) {}
    }

    public record Changed(long id) {}

    public static class AfterCommitListener {
        @Autowired
        CacheManager cm;

        @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
        public void on(Changed e) {
            cm.getCache("product").evict(e.id());
        }
    }

    /** @CachePut: 갱신한 값을 캐시에 넣는다. 바깥 트랜잭션이 롤백되어도 캐시는 남는다. */
    public static class Putter {
        @Autowired
        ProductMapper mapper;

        @CachePut(value = "product", key = "#id")
        public Product put(long id, int price) {
            mapper.updatePrice(id, price);
            return mapper.findById(id);
        }
    }

    public static class PutOuter {
        @Autowired
        Putter putter;

        @Transactional
        public void putThenMaybeFail(long id, int price, boolean fail) {
            putter.put(id, price);
            if (fail) {
                throw new IllegalStateException("뒤의 단계가 실패해서 롤백");
            }
        }
    }

    /**
     * 실제로 지우는 순간 그 쓰기가 이미 커밋돼 있었는지 센다.
     * 지우는 순간 다른 연결(autocommit)로 version 을 읽어, 쓰기 전 version 보다 크면 "커밋 뒤에 지움".
     * transactionAware 는 꾸미개(TransactionAwareCacheDecorator) 안쪽을 감싸서, 미뤄진 실제 DEL 시점을 잰다.
     */
    public static class EvictRecorder implements BeanPostProcessor {
        static final AtomicLong before = new AtomicLong();
        static final AtomicLong after = new AtomicLong();
        static volatile long expectId = -1;
        static volatile long expectBefore;
        static java.sql.Connection probe;

        static synchronized void check(Object key) {
            if (!(key instanceof Long id) || id != expectId) {
                return;
            }
            try {
                if (probe == null || probe.isClosed()) {
                    probe = Box.connect();
                }
                try (var rs = probe.createStatement().executeQuery("SELECT version FROM products WHERE id = " + id)) {
                    rs.next();
                    (rs.getLong(1) > expectBefore ? after : before).incrementAndGet();
                }
            } catch (java.sql.SQLException e) {
                throw new IllegalStateException(e);
            }
        }

        @Override
        public Object postProcessAfterInitialization(Object bean, String name) {
            if (bean instanceof CacheManager cm) {
                return new CacheManager() {
                    @Override
                    public Cache getCache(String n) {
                        Cache c = cm.getCache(n);
                        if (c instanceof org.springframework.cache.transaction.TransactionAwareCacheDecorator t) {
                            return new org.springframework.cache.transaction.TransactionAwareCacheDecorator(
                                    new Recording(t.getTargetCache()));
                        }
                        return c == null ? null : new Recording(c);
                    }

                    @Override
                    public Collection<String> getCacheNames() {
                        return cm.getCacheNames();
                    }
                };
            }
            return bean;
        }
    }

    static final class Recording implements Cache {
        final Cache d;

        Recording(Cache d) {
            this.d = d;
        }

        void rec(Object key) {
            EvictRecorder.check(key);
        }

        public String getName() {
            return d.getName();
        }

        public Object getNativeCache() {
            return d.getNativeCache();
        }

        public ValueWrapper get(Object key) {
            return d.get(key);
        }

        public <T> T get(Object key, Class<T> type) {
            return d.get(key, type);
        }

        public <T> T get(Object key, java.util.concurrent.Callable<T> loader) {
            return d.get(key, loader);
        }

        public void put(Object key, Object value) {
            d.put(key, value);
        }

        public void evict(Object key) {
            rec(key);
            d.evict(key);
        }

        public boolean evictIfPresent(Object key) {
            rec(key);
            return d.evictIfPresent(key);
        }

        public void clear() {
            d.clear();
        }
    }

    // ---------------------------------------------------------------- 순서 설정

    /** 캐시가 바깥: 트랜잭션(안쪽)이 커밋한 뒤 evict. */
    @EnableCaching(order = 0)
    @EnableTransactionManagement(order = 100)
    public static class CacheOuter {}

    /** 트랜잭션이 바깥: evict 가 트랜잭션 안(커밋 전)에서. */
    @EnableCaching(order = 200)
    @EnableTransactionManagement(order = 100)
    public static class TxOuter {}

    /** RedisCacheManager.transactionAware(): evict · put 을 커밋 뒤로 미룬다. */
    public static class TxAware {
        @Bean
        RedisCacheManagerBuilderCustomizer txAware() {
            return b -> b.transactionAware();
        }
    }

    // ---------------------------------------------------------------- 실행

    interface Write {
        void write(Ctx c, long id, int price);
    }

    record Cond(String name, Write w, Class<?>... extra) {}

    static final class Ctx {
        final ConfigurableApplicationContext ctx;
        final Reader reader;
        final Writer writer;
        final PutOuter putOuter;
        final ProductMapper mapper;
        final Cache cache;
        final Cache raw;
        final TransactionTemplate tx;

        Ctx(ConfigurableApplicationContext ctx) {
            this.ctx = ctx;
            reader = ctx.getBean(Reader.class);
            writer = ctx.getBean(Writer.class);
            putOuter = ctx.getBean(PutOuter.class);
            mapper = ctx.getBean(ProductMapper.class);
            cache = ctx.getBean(CacheManager.class).getCache("product");
            Cache inner = cache instanceof org.springframework.cache.transaction.TransactionAwareCacheDecorator t
                    ? t.getTargetCache()
                    : cache;
            raw = inner instanceof Recording r ? r.d : inner; // 판정용: evict 기록에 섞이지 않게
            tx = ctx.getBean(TransactionTemplate.class);
        }
    }

    static ConfigurableApplicationContext start(Class<?>... extra) {
        Map<String, Object> p = Boot.base();
        p.put("spring.cache.type", "redis");
        p.put("spring.datasource.hikari.maximum-pool-size", "20");
        List<Class<?>> cls = new ArrayList<>(List.of(
                Reader.class,
                Writer.class,
                Evictor.class,
                AfterCommitListener.class,
                Putter.class,
                PutOuter.class,
                EvictRecorder.class));
        cls.addAll(List.of(extra));
        return Boot.start(p, false, cls.toArray(Class<?>[]::new));
    }

    public static void main(String[] args) throws Exception {
        Opt o = new Opt(args);
        Box.up();
        if (!o.str("part", "all").equals("stats")) {
            timelines();
        }
        if (!o.str("part", "all").equals("timeline")) {
            stats(o.i("writes", 300));
        }
    }

    // ---------------------------------------------------------------- 1부: 타임라인

    static void timelines() throws Exception {
        System.out.println("## S5-1 결정적 타임라인 (latch 로 순서를 만든다, 각 1회)");
        Box.seed();
        Box.redisCli("FLUSHALL");
        try (ConfigurableApplicationContext ctx = start()) {
            Ctx c = new Ctx(ctx);
            StringRedisTemplate st = ctx.getBean(StringRedisTemplate.class);

            // T1: DB 갱신 → DEL 인데, 그 사이 늦게 도착한 채우기가 옛 값을 넣는다
            long id = 11;
            final long t1 = id;
            CountDownLatch read = new CountDownLatch(1);
            CountDownLatch written = new CountDownLatch(1);
            Reader.afterRead = () -> {
                read.countDown();
                await(written);
            };
            Thread r = Thread.ofPlatform().start(() -> c.reader.find(t1));
            await(read);
            Reader.afterRead = null;
            c.writer.update(id, 7777);
            c.cache.evict(id);
            written.countDown();
            r.join();
            System.out.println("T1 DB→DEL, 늦게 온 채우기: " + verdict(c, id));

            // T2: 같은 순서를 lease(토큰)로 막는다 — 직접 만든 cache-aside
            id = 12;
            String key = "lease-demo:" + id;
            DefaultRedisScript<Long> fillIfLease = new DefaultRedisScript<>(
                    "if redis.call('GET', KEYS[2]) == ARGV[1] then redis.call('SET', KEYS[1], ARGV[2]); "
                            + "redis.call('DEL', KEYS[2]); return 1 else return 0 end",
                    Long.class);
            st.delete(key);
            String token = "t-" + System.nanoTime();
            boolean got = Boolean.TRUE.equals(
                    st.opsForValue().setIfAbsent("lease:" + key, token, java.time.Duration.ofSeconds(2)));
            Product old = c.mapper.findById(id);
            c.writer.update(id, 8888); // 쓰는 쪽: DB 갱신 → 값 DEL + lease DEL
            st.delete(List.of(key, "lease:" + key));
            Long filled = st.execute(
                    fillIfLease, List.of(key, "lease:" + key), token, "v" + old.getVersion() + "|" + old.getPrice());
            Product now = c.mapper.findById(id);
            System.out.println("T2 같은 순서 + lease: lease 받음 " + got + ", 늦은 채우기 " + (filled == 1 ? "들어감" : "거절됨")
                    + ", 캐시 " + st.opsForValue().get(key) + " / DB v" + now.getVersion() + "|" + now.getPrice());

            // T3 · T4: DB 갱신 → SET(쓰기마다 새 값을 넣음). 두 쓰기가 겹쳐 늦게 커밋된 값이 먼저 SET 되면
            id = 13;
            key = "put-demo:" + id;
            DefaultRedisScript<Long> setIfNewer = new DefaultRedisScript<>(
                    "local cur = redis.call('GET', KEYS[1]); "
                            + "if cur and tonumber(string.match(cur, '^v(%d+)')) >= tonumber(ARGV[1]) then return 0 end; "
                            + "redis.call('SET', KEYS[1], ARGV[2]); return 1",
                    Long.class);
            for (boolean versioned : new boolean[] {false, true}) {
                st.delete(key);
                c.writer.update(id, 100);
                Product a = c.mapper.findById(id); // 쓰기 A 커밋(version n)
                c.writer.update(id, 200);
                Product b = c.mapper.findById(id); // 쓰기 B 커밋(version n+1)
                // B 가 먼저 SET, A 가 늦게 SET
                for (Product x : new Product[] {b, a}) {
                    String v = "v" + x.getVersion() + "|" + x.getPrice();
                    if (versioned) {
                        st.execute(setIfNewer, List.of(key), String.valueOf(x.getVersion()), v);
                    } else {
                        st.opsForValue().set(key, v);
                    }
                }
                System.out.println((versioned ? "T4 DB→SET + 버전 비교 SET" : "T3 DB→SET, 두 쓰기의 SET 순서가 뒤집힘") + ": 캐시 "
                        + st.opsForValue().get(key) + " / DB v" + b.getVersion() + "|" + b.getPrice());
            }

            // T5: 상품 하나를 고치고 그 상품 캐시만 지우면, 목록 캐시는?
            Box.redisCli("FLUSHALL");
            List<Product> list = c.reader.byCategory("cat-7");
            Product first = list.get(0);
            c.writer.update(first.getId(), 1);
            c.cache.evict(first.getId());
            Product single = c.reader.find(first.getId());
            Product inList = c.reader.byCategory("cat-7").get(0);
            System.out.println("T5 상품 " + first.getId() + " 가격을 1 로 고치고 상품 캐시만 지움: 상품 조회 " + single.getPrice()
                    + ", 목록 조회 속 같은 상품 " + inList.getPrice() + " (목록 키 TTL " + Box.redisCli("TTL", "byCat::cat-7")
                    + ")");
        }
        System.out.println();
    }

    static String verdict(Ctx c, long id) {
        Cache.ValueWrapper w = c.cache.get(id);
        Product db = c.mapper.findById(id);
        if (w == null || w.get() == null) {
            return "캐시 비어 있음 (DB v" + db.getVersion() + ")";
        }
        Product p = (Product) w.get();
        return (p.getVersion() < db.getVersion() ? "낡음" : "최신") + " — 캐시 v" + p.getVersion() + " 가격 " + p.getPrice()
                + " / DB v" + db.getVersion() + " 가격 " + db.getPrice();
    }

    // ---------------------------------------------------------------- 2부: 통계

    static void stats(int writes) throws Exception {
        long readDelay = 20;
        long work = 20;
        List<Cond> conds = List.of(
                new Cond("DEL → DB 갱신(커밋)", (c, id, p) -> {
                    c.cache.evict(id);
                    c.writer.update(id, p);
                }),
                new Cond("DB 갱신(커밋) → DEL", (c, id, p) -> {
                    c.writer.update(id, p);
                    c.cache.evict(id);
                }),
                new Cond("같은 메서드 @Transactional+@CacheEvict, 기본 order", (c, id, p) -> c.writer.updateAndEvict(id, p)),
                new Cond(
                        "같은 메서드, 캐시가 바깥(order 0 < 100)",
                        (c, id, p) -> c.writer.updateAndEvict(id, p),
                        CacheOuter.class),
                new Cond(
                        "같은 메서드, 트랜잭션이 바깥(order 200 > 100)",
                        (c, id, p) -> c.writer.updateAndEvict(id, p),
                        TxOuter.class),
                new Cond("바깥 @Transactional → 다른 빈의 @CacheEvict", (c, id, p) -> c.writer.updateThenCallEvictor(id, p)),
                new Cond("위 + transactionAware()", (c, id, p) -> c.writer.updateThenCallEvictor(id, p), TxAware.class),
                new Cond("AFTER_COMMIT 이벤트에서 DEL", (c, id, p) -> c.writer.updateAndPublish(id, p)),
                new Cond("지연 이중 삭제 (DEL → DB → 50ms → DEL)", (c, id, p) -> {
                    c.cache.evict(id);
                    c.writer.update(id, p);
                    Box.sleep(50);
                    c.cache.evict(id);
                }),
                new Cond("지연 이중 삭제 (DEL → DB → 5ms → DEL)", (c, id, p) -> {
                    c.cache.evict(id);
                    c.writer.update(id, p);
                    Box.sleep(5);
                    c.cache.evict(id);
                }));
        System.out.println("## S5-2 통계 — 리더 8개 · 인기 키 20개, 쓰기 " + writes + "번, 쓰기마다 정착 100ms 뒤 판정");
        System.out.println("지연 주입: 리더는 DB 읽기 뒤 " + readDelay + "ms 쉬고 캐시에 넣고, 라이터는 트랜잭션 안에서 " + work + "ms 일을 더 한다");
        System.out.println(
                Text.pad("조건", 52) + Text.rpad("자연", 8) + Text.rpad("지연 주입", 11) + Text.rpad("실제 DEL: 커밋 전 / 뒤", 24));
        for (Cond cond : conds) {
            StringBuilder row = new StringBuilder(Text.pad(cond.name, 52));
            String txShare = "";
            for (boolean delay : new boolean[] {false, true}) {
                Box.seed();
                Box.redisCli("FLUSHALL");
                try (ConfigurableApplicationContext ctx = start(cond.extra)) {
                    Ctx c = new Ctx(ctx);
                    Reader.readDelayMs = delay ? readDelay : 0;
                    Writer.workMs = delay ? work : 0;
                    EvictRecorder.before.set(0);
                    EvictRecorder.after.set(0);
                    long stale = run(c, cond.w, writes);
                    row.append(Text.rpad(stale + "/" + writes, delay ? 11 : 8));
                    if (delay) {
                        txShare = EvictRecorder.before.get() + " / " + EvictRecorder.after.get();
                    }
                } finally {
                    Reader.readDelayMs = 0;
                    Writer.workMs = 0;
                }
            }
            System.out.println(row.append(Text.rpad(txShare, 24)));
        }
        putRollback(writes);
    }

    /** 리더를 돌리면서 쓰기 n번. 낡은 채 남은 쓰기 수를 돌려준다. */
    static long run(Ctx c, Write w, int n) throws Exception {
        int keys = 20;
        AtomicBoolean stop = new AtomicBoolean();
        ExecutorService readers = Executors.newFixedThreadPool(8);
        for (int t = 0; t < 8; t++) {
            final int seed = t;
            readers.submit(() -> {
                SplittableRandom rnd = new SplittableRandom(seed);
                while (!stop.get()) {
                    try {
                        c.reader.find(1 + rnd.nextInt(keys));
                    } catch (Exception ignored) {
                        // 판정에는 영향 없음
                    }
                }
            });
        }
        Box.sleep(300); // 리더가 캐시를 채우게
        SplittableRandom rnd = new SplittableRandom(99);
        long stale = 0;
        for (int i = 0; i < n; i++) {
            long id = 1 + rnd.nextInt(keys);
            EvictRecorder.expectBefore = c.mapper.findById(id).getVersion();
            EvictRecorder.expectId = id;
            w.write(c, id, 1000 + i);
            EvictRecorder.expectId = -1;
            Box.sleep(100); // 정착: 진행 중이던 읽기 · 채우기가 끝날 시간
            Cache.ValueWrapper v = c.raw.get(id);
            if (v != null && v.get() != null) {
                Product cached = (Product) v.get();
                Product db = c.mapper.findById(id);
                if (cached.getVersion() < db.getVersion()) {
                    stale++;
                    c.raw.evict(id); // 다음 쓰기 판정이 앞 사고에 끌려가지 않게 바로잡는다
                }
            }
        }
        stop.set(true);
        readers.shutdown();
        readers.awaitTermination(10, TimeUnit.SECONDS);
        return stale;
    }

    /** @CachePut + 바깥 트랜잭션 롤백 10%. */
    static void putRollback(int writes) {
        Box.seed();
        Box.redisCli("FLUSHALL");
        try (ConfigurableApplicationContext ctx = start()) {
            Ctx c = new Ctx(ctx);
            SplittableRandom rnd = new SplittableRandom(7);
            int rolled = 0;
            int left = 0;
            for (int i = 0; i < writes; i++) {
                long id = 100 + i; // 서로 다른 키: 롤백한 키를 뒤에서 다시 쓰지 않게
                boolean fail = rnd.nextInt(10) == 0;
                try {
                    c.putOuter.putThenMaybeFail(id, 5000 + i, fail);
                } catch (IllegalStateException e) {
                    rolled++;
                    Product cached = (Product) c.cache.get(id).get();
                    Product db = c.mapper.findById(id);
                    if (cached.getVersion() != db.getVersion() || cached.getPrice() != db.getPrice()) {
                        left++;
                    }
                }
            }
            System.out.println("@CachePut 뒤 바깥 트랜잭션 롤백: 롤백 " + rolled + "번 중 커밋된 적 없는 값이 캐시에 남은 것 " + left + "번");
        }
    }

    static void await(CountDownLatch l) {
        try {
            if (!l.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("latch 시간 초과");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
