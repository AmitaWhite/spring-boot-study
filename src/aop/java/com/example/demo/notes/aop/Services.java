package com.example.demo.notes.aop;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;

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
