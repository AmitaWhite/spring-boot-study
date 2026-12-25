package com.example.demo.notes.cache.sc;

import com.example.demo.notes.cache.app.Boot;
import com.example.demo.notes.cache.app.Product;
import com.example.demo.notes.cache.app.ProductMapper;
import com.example.demo.notes.cache.app.QueryCounter;
import com.example.demo.notes.cache.common.Box;
import com.example.demo.notes.cache.common.Text;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * S2 키 실수 — 같은 코드를 Redis 캐시(Boot 기본 RedisCacheManager)와 로컬 캐시(simple)에서 돌려 본다.
 *
 * (a) 인자 없는 메서드 둘이 같은 캐시 이름을 쓴다 → 키가 둘 다 SimpleKey.EMPTY
 * (b) 검색 조건 객체를 키로: toString · equals 없는 클래스 / record / 매번 바뀌는 필드가 든 toString
 * (c) 키에 사용자 id 를 빠뜨림 → 남의 결과가 나간다
 */
public final class KeyLab {

    private KeyLab() {}

    /** toString · equals · hashCode 를 오버라이드하지 않은 조건 객체(흔한 DTO). */
    public static class SearchBean {
        public final String category;
        public final int limit;

        public SearchBean(String category, int limit) {
            this.category = category;
            this.limit = limit;
        }
    }

    public record SearchRecord(String category, int limit) {}

    /** toString 에 요청 시각이 들어간 조건 객체(Lombok @ToString 이 모든 필드를 넣을 때). */
    public static class SearchWithTime {
        public final String category;
        public final int limit;
        public final LocalDateTime requestedAt = LocalDateTime.now();

        public SearchWithTime(String category, int limit) {
            this.category = category;
            this.limit = limit;
        }

        @Override
        public String toString() {
            return "SearchWithTime(category=" + category + ", limit=" + limit + ", requestedAt=" + requestedAt + ")";
        }
    }

    public static class Svc {
        @Autowired
        ProductMapper mapper;

        @Cacheable("home")
        public List<Product> top10() {
            return mapper.findByCategory("cat-1", 10);
        }

        @Cacheable("home")
        public Product featured() {
            return mapper.findById(7);
        }

        @Cacheable("search")
        public List<Product> searchBean(SearchBean s) {
            return mapper.findByCategory(s.category, s.limit);
        }

        @Cacheable("searchR")
        public List<Product> searchRecord(SearchRecord s) {
            return mapper.findByCategory(s.category(), s.limit());
        }

        @Cacheable("searchT")
        public List<Product> searchTime(SearchWithTime s) {
            return mapper.findByCategory(s.category, s.limit);
        }

        /** 사용자마다 다른 결과를 주는 메서드인데 키에 userId 를 빠뜨렸다. */
        @Cacheable(value = "mine", key = "#category")
        public String myCart(long userId, String category) {
            return "user-" + userId + ":" + mapper.findByCategory(category, 1).size();
        }

        @Cacheable(value = "mineOk", key = "#userId + ':' + #category")
        public String myCartOk(long userId, String category) {
            return "user-" + userId + ":" + mapper.findByCategory(category, 1).size();
        }
    }

    public static void main(String[] args) {
        Box.up();
        for (String type : new String[] {"redis", "simple"}) {
            Box.redisCli("FLUSHALL");
            Map<String, Object> p = Boot.base();
            p.put("spring.cache.type", type);
            try (ConfigurableApplicationContext ctx = Boot.start(p, false, Svc.class)) {
                Svc s = ctx.getBean(Svc.class);
                QueryCounter qc = ctx.getBean(QueryCounter.class);
                System.out.println("## S2 키 실수 — 캐시: " + (type.equals("redis") ? "Redis (Boot 기본)" : "로컬 (simple)"));
                System.out.println(Text.pad("경우", 40) + Text.rpad("DB 조회", 9) + Text.rpad("오류", 6) + "  비고");

                qc.reset();
                String note = "";
                int err = 0;
                try {
                    s.top10();
                    Object f = s.featured();
                    note = "featured() 가 돌려준 것: " + f.getClass().getSimpleName();
                } catch (Exception e) {
                    err++;
                    note = e.getClass().getSimpleName() + ": " + first(e.getMessage());
                }
                row("(a) 인자 없는 메서드 둘, 같은 캐시", qc.db.get(), err, note);

                ctx.getBean(org.springframework.cache.CacheManager.class)
                        .getCache("home")
                        .clear();
                qc.reset();
                err = 0;
                try {
                    s.featured();
                    Object t = s.top10();
                    note = "top10() 이 돌려준 것: " + t.getClass().getSimpleName();
                } catch (Exception e) {
                    err++;
                    note = e.getClass().getSimpleName() + ": " + first(e.getMessage());
                }
                row("(a') 순서를 바꿔 featured() 먼저", qc.db.get(), err, note);

                qc.reset();
                err = 0;
                note = "";
                for (int i = 0; i < 1000; i++) {
                    try {
                        s.searchBean(new SearchBean("cat-" + (i % 10), 5));
                    } catch (Exception e) {
                        err++;
                        note = e.getClass().getSimpleName() + ": " + first(e.getMessage());
                    }
                }
                row("(b1) toString 없는 조건 객체 · 1,000번", qc.db.get(), err, note);

                qc.reset();
                for (int i = 0; i < 1000; i++) {
                    s.searchRecord(new SearchRecord("cat-" + (i % 10), 5));
                }
                row("(b2) record 조건 객체 · 1,000번", qc.db.get(), 0, "");

                qc.reset();
                for (int i = 0; i < 1000; i++) {
                    s.searchTime(new SearchWithTime("cat-" + (i % 10), 5));
                }
                row("(b3) toString 에 요청 시각 · 1,000번", qc.db.get(), 0, "");

                qc.reset();
                int wrong = 0;
                for (long u = 1; u <= 100; u++) {
                    String r = s.myCart(u, "cat-3");
                    if (!r.startsWith("user-" + u + ":")) {
                        wrong++;
                    }
                }
                row("(c) 키에 userId 빠짐 · 사용자 100명", qc.db.get(), 0, "남의 결과를 받은 사용자 " + wrong + "명");

                qc.reset();
                wrong = 0;
                for (long u = 1; u <= 100; u++) {
                    String r = s.myCartOk(u, "cat-3");
                    if (!r.startsWith("user-" + u + ":")) {
                        wrong++;
                    }
                }
                row("(c') 키에 userId 넣음 · 사용자 100명", qc.db.get(), 0, "남의 결과를 받은 사용자 " + wrong + "명");

                if (type.equals("redis")) {
                    System.out.println("Redis 키 개수: " + Box.redisCli("DBSIZE") + "  예:");
                    for (String pat : new String[] {"home::*", "searchR::*", "searchT::*", "mine::*"}) {
                        String ks = Box.redisCli("--scan", "--pattern", pat);
                        System.out.println("  " + pat + " " + ks.lines().count() + "개, 첫 키: "
                                + ks.lines().findFirst().orElse("(없음)"));
                    }
                }
                System.out.println();
            }
        }
    }

    static void row(String name, long db, int err, String note) {
        System.out.println(Text.pad(name, 40) + Text.rpad(String.valueOf(db), 9) + Text.rpad(String.valueOf(err), 6)
                + "  " + note);
    }

    static String first(String m) {
        String s = String.valueOf(m).lines().findFirst().orElse("");
        return s.length() > 110 ? s.substring(0, 110) + "…" : s;
    }
}
