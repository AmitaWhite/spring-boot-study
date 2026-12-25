package com.example.demo.notes.aop;

import jakarta.annotation.PostConstruct;
import java.lang.reflect.Proxy;
import org.springframework.beans.factory.FactoryBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.context.annotation.Lazy;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** 실험 대상 빈 모음. 시나리오마다 필요한 것만 빈으로 올린다(AopLab.start 의 sources). */
public final class Services {

    private Services() {
    }

    // ---- 1절 ----------------------------------------------------------------------

    public static class OrderService {
        @Timed("주문")
        public String place() {
            return "주문 완료";
        }

        public String cancel() {
            return "취소 완료";
        }
    }

    // ---- 3절 호출이 프록시를 거치나 ---------------------------------------------------

    /** CallService 가 주입받는 의존성. 필드가 채워졌는지 보려고 둔다. */
    public static class Repo {
        public String find() {
            return "재고 3";
        }
    }

    public static class CallService {
        private final Repo repo;

        @Lazy
        @Autowired
        private CallService self;   // 고치는 법 하나: 자기 자신(의 프록시)을 주입받는다

        public CallService(Repo repo) {
            this.repo = repo;
        }

        @PostConstruct
        void init() {
            System.out.println("  (시작 중) CallService 의 @PostConstruct 가 this.place() 를 부른다");
            Hits.reset();
            place();
            System.out.println("    → 찍힌 줄 " + Hits.reset());
        }

        @Timed
        public String place() {
            return "주문 · " + repo.find();
        }

        public String placeTwice() {          // 안에서 this.place() 두 번
            place();
            return place();
        }

        public String placeTwiceViaSelf() {   // 안에서 self.place() 두 번
            self.place();
            return self.place();
        }

        @Timed
        protected String prot() {
            return "protected · " + repo.find();
        }

        @Timed
        String pkg() {
            return "package-private · " + repo.find();
        }

        @Timed
        private String priv() {
            return "private · " + repo.find();
        }

        public String callPriv() {            // private 은 바깥에서 못 부른다. 안에서 부른다
            return priv();
        }

        @Timed
        public final String fin() {
            return "final · " + repo.find();  // 필드 repo 를 쓴다
        }

        @Timed
        public final String finNoField() {
            return "final · 필드 안 씀";
        }

        @Timed
        public static String stat() {
            return "static";
        }
    }

    /** 다른 빈의 @PostConstruct 에서 CallService.place() 를 부른다. */
    public static class Warmup {
        private final CallService calls;

        public Warmup(CallService calls) {
            this.calls = calls;
        }

        @PostConstruct
        void init() {
            System.out.println("  (시작 중) Warmup 의 @PostConstruct 가 주입받은 calls.place() 를 부른다");
            Hits.reset();
            calls.place();
            System.out.println("    → 찍힌 줄 " + Hits.reset());
        }
    }

    // ---- 3-2 어드바이스가 업무 호출을 바꿀 때 -------------------------------------------

    /** 가짜 트랜잭션 매니저. DB 없이 시작 · 커밋 · 롤백만 찍는다. */
    public static class FakeTxManager extends AbstractPlatformTransactionManager {
        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object tx, TransactionDefinition def) {
            Hits.note("tx 시작");
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            Hits.note("tx COMMIT");
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
            Hits.note("tx ROLLBACK");
        }
    }

    public static class Writer {
        @Timed
        @Transactional
        public String write() {
            Hits.note("write 본문 · 트랜잭션 안인가=" + TransactionSynchronizationManager.isActualTransactionActive());
            throw new IllegalStateException("저장 실패");
        }
    }

    public static class Calc {
        @Timed
        public int count() {
            return 3;
        }

        @Timed
        public String name() {
            return "이름";
        }
    }

    // ---- 4절 보존 정책 ---------------------------------------------------------------

    public static class NoRetService {
        @TimedNoRet("감사")
        public String a() {
            return "a 본문";
        }
    }

    // ---- 5절 어디에 붙였나 ------------------------------------------------------------

    public interface PayApi {
        @Timed("인터페이스")
        String pay();         // 인터페이스 메서드에만 붙였다

        String charge();      // 구현 메서드에만 붙였다
    }

    @Tagged
    @TaggedPlain
    public static class PayService implements PayApi {
        @Override
        public String pay() {
            return "pay 본문";
        }

        @Override
        @Timed("구현")
        public String charge() {
            return "charge 본문";
        }
    }

    /** 구현 클래스가 없는 빈 — MyBatis 매퍼 · Spring Data 리포지토리 모양. 인터페이스 메서드에만 @Timed. */
    public interface OrderMapper {
        @Timed("매퍼")
        String find();

        String other();
    }

    /** 인터페이스만 보고 JDK 동적 프록시를 만들어 빈으로 내놓는다. */
    public static class OrderMapperFactory implements FactoryBean<OrderMapper> {
        @Override
        public OrderMapper getObject() {
            return (OrderMapper) Proxy.newProxyInstance(OrderMapper.class.getClassLoader(),
                    new Class<?>[] {OrderMapper.class},
                    (proxy, m, args) -> m.getName().equals("toString") ? "OrderMapper 프록시" : m.getName() + " 본문");
        }

        @Override
        public Class<?> getObjectType() {
            return OrderMapper.class;
        }
    }

    /** 다른 읽는 쪽 — @Transactional · @Cacheable 을 인터페이스 메서드에만. */
    public interface PayTxApi {
        @Transactional
        @Cacheable("pay")
        String pay();
    }

    public static class PayTxService implements PayTxApi {
        @Override
        public String pay() {
            return "pay 본문";
        }
    }

    @Timed("클래스")
    public static class ClassLevelService {
        public String a() {
            return "a 본문";
        }

        public String b() {
            return "b 본문";
        }
    }

    // ---- 6절 합성 어노테이션 ----------------------------------------------------------

    public static class MetaService {
        @TimedOrder("주문")
        public String place() {
            return "place 본문";
        }

        @TimedOrderNoAlias("환불")
        public String refund() {
            return "refund 본문";
        }

        @Timed("직접")
        public String direct() {
            return "direct 본문";
        }
    }
}
