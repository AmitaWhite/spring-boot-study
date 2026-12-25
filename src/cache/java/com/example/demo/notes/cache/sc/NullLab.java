package com.example.demo.notes.cache.sc;

import com.example.demo.notes.cache.app.Boot;
import com.example.demo.notes.cache.app.Product;
import com.example.demo.notes.cache.app.ProductMapper;
import com.example.demo.notes.cache.app.QueryCounter;
import com.example.demo.notes.cache.common.Box;
import com.example.demo.notes.cache.common.Text;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * S4 없는 id 를 계속 조회하면 — null 캐싱 설정과 결과.
 *
 * 없는 id 1,000종을 섞어 10,000번 조회한다(id 는 행이 없는 범위, 순서는 고정).
 * Redis 캐시(Boot 기본 RedisCacheManager), TTL 은 실험 시간 동안 만료되지 않게 10분.
 */
public final class NullLab {

    private NullLab() {}

    public static class Plain {
        @Autowired
        ProductMapper mapper;

        @Cacheable("product")
        public Product find(long id) {
            return mapper.findById(id);
        }

        @Cacheable("byCat")
        public List<Product> byCategory(String c) {
            return mapper.findByCategory(c, 10);
        }
    }

    public static class Unless {
        @Autowired
        ProductMapper mapper;

        @Cacheable(value = "product", unless = "#result == null")
        public Product find(long id) {
            return mapper.findById(id);
        }
    }

    public static void main(String[] args) {
        Box.up();
        System.out.println("## S4 없는 id 1,000종 × 10번 = 10,000번 조회 — Redis 캐시");
        System.out.println(
                Text.pad("설정", 52) + Text.rpad("DB 조회", 9) + Text.rpad("오류", 8) + Text.rpad("키", 7) + "  첫 오류");
        run("null 캐싱 켬 (Boot 기본 cache-null-values=true)", true, Plain.class);
        run("null 캐싱 끔 + unless=\"#result == null\"", false, Unless.class);
        run("null 캐싱 끔, unless 없음", false, Plain.class);
        emptyList();
        insertAfterNull();
    }

    static void run(String name, boolean nulls, Class<?> svc) {
        Box.redisCli("FLUSHALL");
        Map<String, Object> p = Boot.base();
        p.put("spring.cache.type", "redis");
        p.put("spring.cache.redis.time-to-live", "10m");
        p.put("spring.cache.redis.cache-null-values", String.valueOf(nulls));
        try (ConfigurableApplicationContext ctx = Boot.start(p, false, svc)) {
            Object bean = ctx.getBean(svc);
            QueryCounter qc = ctx.getBean(QueryCounter.class);
            qc.reset();
            int err = 0;
            String firstErr = "";
            for (int i = 0; i < 10_000; i++) {
                long id = 1_000_000 + (i % 1000);
                try {
                    if (bean instanceof Plain pl) {
                        pl.find(id);
                    } else {
                        ((Unless) bean).find(id);
                    }
                } catch (Exception e) {
                    if (err++ == 0) {
                        firstErr = e.getClass().getSimpleName() + ": " + KeyLab.first(e.getMessage());
                    }
                }
            }
            System.out.println(Text.pad(name, 52) + Text.rpad(String.valueOf(qc.db.get()), 9)
                    + Text.rpad(String.valueOf(err), 8) + Text.rpad(Box.redisCli("DBSIZE"), 7) + "  " + firstErr);
        }
    }

    /** 빈 리스트는 null 이 아니라서 설정과 상관없이 캐시된다. */
    static void emptyList() {
        Box.redisCli("FLUSHALL");
        Map<String, Object> p = Boot.base();
        p.put("spring.cache.type", "redis");
        p.put("spring.cache.redis.cache-null-values", "false");
        try (ConfigurableApplicationContext ctx = Boot.start(p, false, Plain.class)) {
            Plain pl = ctx.getBean(Plain.class);
            QueryCounter qc = ctx.getBean(QueryCounter.class);
            qc.reset();
            for (int i = 0; i < 10_000; i++) {
                pl.byCategory("none-" + (i % 1000));
            }
            System.out.println(Text.pad("빈 리스트 결과 (null 캐싱 끔)", 52)
                    + Text.rpad(String.valueOf(qc.db.get()), 9)
                    + Text.rpad("0", 8)
                    + Text.rpad(Box.redisCli("DBSIZE"), 7));
        }
    }

    /** null 이 캐시된 id 로 행을 넣으면 언제 보이나: TTL 설정 없음(Boot 기본) vs TTL 5초. */
    static void insertAfterNull() {
        Box.redisCli("FLUSHALL");
        Map<String, Object> d = Boot.base();
        d.put("spring.cache.type", "redis"); // time-to-live 를 안 줌 = Boot 기본
        try (ConfigurableApplicationContext ctx = Boot.start(d, false, Plain.class)) {
            ctx.getBean(Plain.class).find(2_000_000);
            System.out.printf(
                    "%n덤: TTL 설정 없이 null 이 캐시된 키 product::2000000 의 TTL = %s (−1 = 만료 없음)%n",
                    Box.redisCli("TTL", "product::2000000"));
        }
        Box.redisCli("FLUSHALL");
        Map<String, Object> p = Boot.base();
        p.put("spring.cache.type", "redis");
        p.put("spring.cache.redis.time-to-live", "5s");
        try (ConfigurableApplicationContext ctx = Boot.start(p, false, Plain.class)) {
            Plain pl = ctx.getBean(Plain.class);
            long id = 2_000_000;
            pl.find(id); // null 이 캐시된다
            try (var c = Box.connect()) {
                c.createStatement()
                        .execute("INSERT INTO products VALUES (" + id + ", 'new', 1234, 1, 'cat-1', 0, NOW(6))");
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            long t0 = System.nanoTime();
            while (pl.find(id) == null) {
                Box.sleep(50);
            }
            System.out.printf(
                    "덤: TTL 5초로 바꾸면, null 이 캐시된 id 에 행을 넣은 뒤 조회에 보이기까지 %.1f초%n", (System.nanoTime() - t0) / 1e9);
            try (var c = Box.connect()) {
                c.createStatement().execute("DELETE FROM products WHERE id = " + id);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }
    }
}
