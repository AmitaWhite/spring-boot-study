package com.example.demo.notes.cache.sc;

import com.example.demo.notes.cache.app.Boot;
import com.example.demo.notes.cache.app.Product;
import com.example.demo.notes.cache.app.ProductMapper;
import com.example.demo.notes.cache.app.QueryCounter;
import com.example.demo.notes.cache.common.Box;
import com.example.demo.notes.cache.common.Text;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Lazy;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * S1 "@Cacheable 붙였는데 왜 매번 DB 에 가요?" — 프록시가 가로채지 못하는 호출.
 *
 * 로컬 캐시(ConcurrentMapCacheManager, spring.cache.type=simple)로 같은 id 를 100번 부르고,
 * MyBatis 가 JDBC 로 실제로 보낸 조회 수를 센다. 1이면 캐시가 걸린 것, 100이면 안 걸린 것.
 */
public final class ProxyLab {

    private ProxyLab() {}

    public static class Target {

        @Autowired
        ProductMapper mapper;

        @Autowired
        @Lazy
        Target self;

        @Cacheable("pub")
        public Product pub(long id) {
            return mapper.findById(id);
        }

        /** 같은 클래스 안에서 this 로 부른다. */
        public Product selfCall(long id) {
            return pub(id);
        }

        /** 자기 자신(프록시)을 주입받아 부른다. */
        public Product viaSelf(long id) {
            return self.pub(id);
        }

        @Cacheable("priv")
        private Product priv(long id) {
            return mapper.findById(id);
        }

        public Product callPriv(long id) {
            return priv(id);
        }

        @Cacheable("prot")
        protected Product prot(long id) {
            return mapper.findById(id);
        }

        @Cacheable("pkg")
        Product pkg(long id) {
            return mapper.findById(id);
        }

        @Cacheable("fin")
        public final Product fin(long id) {
            return mapper.findById(id);
        }
    }

    public interface Case {
        Product call(Target t, long id);
    }

    public static void main(String[] args) {
        Box.up();
        Map<String, Object> p = Boot.base();
        p.put("spring.cache.type", "simple");
        try (ConfigurableApplicationContext ctx = Boot.start(p, false, Target.class)) {
            Target t = ctx.getBean(Target.class);
            QueryCounter qc = ctx.getBean(QueryCounter.class);
            ProductMapper mapper = ctx.getBean(ProductMapper.class);
            TransactionTemplate tx = ctx.getBean(TransactionTemplate.class);
            System.out.println("## S1 @Cacheable 이 걸리는 호출 · 안 걸리는 호출 — 같은 id 를 100번, 로컬 캐시");
            System.out.println("프록시 클래스: " + t.getClass().getSimpleName());
            System.out.println(Text.pad("호출 방법", 44) + Text.rpad("DB 조회", 8) + "  결과");
            String[] names = {
                "바깥에서 프록시로 public 메서드",
                "같은 클래스 안에서 this.pub() (자기 호출)",
                "자기 자신을 주입받아 self.pub()",
                "private 메서드 (같은 클래스가 부름)",
                "protected 메서드 (바깥에서 프록시로)",
                "package-private 메서드 (바깥에서 프록시로)",
                "final 메서드 (바깥에서 프록시로)"
            };
            List<Case> cases = new ArrayList<>(List.of(
                    (x, id) -> x.pub(id),
                    (x, id) -> x.selfCall(id),
                    (x, id) -> x.viaSelf(id),
                    (x, id) -> x.callPriv(id),
                    (x, id) -> x.prot(id),
                    (x, id) -> x.pkg(id),
                    (x, id) -> x.fin(id)));
            for (int c = 0; c < cases.size(); c++) {
                long id = 1000 + c; // 경우마다 다른 id: 앞 경우의 캐시가 섞이지 않게
                qc.reset();
                String result = "정상";
                try {
                    for (int i = 0; i < 100; i++) {
                        cases.get(c).call(t, id);
                    }
                } catch (Exception e) {
                    result = e.getClass().getSimpleName() + ": "
                            + String.valueOf(e.getMessage()).lines().findFirst().orElse("");
                }
                System.out.println(Text.pad(names[c], 44) + Text.rpad(String.valueOf(qc.db.get()), 8) + "  " + result);
            }

            System.out.println();
            System.out.println("## S1 덤 — MyBatis 1차 캐시: 같은 조회 두 번");
            qc.reset();
            Product a = mapper.findById(2000);
            Product b = mapper.findById(2000);
            System.out.println("트랜잭션 밖: DB 조회 " + qc.db.get() + "번, 같은 객체(==)? " + (a == b));
            qc.reset();
            Product[] ab = tx.execute(s -> new Product[] {mapper.findById(2001), mapper.findById(2001)});
            System.out.println("트랜잭션 안: DB 조회 " + qc.db.get() + "번, 같은 객체(==)? " + (ab[0] == ab[1]));
        }
    }
}
