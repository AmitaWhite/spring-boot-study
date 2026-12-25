package com.example.demo.notes.jmm;

import java.util.concurrent.atomic.AtomicInteger;
import org.openjdk.jcstress.annotations.*;
import org.openjdk.jcstress.infra.results.II_Result;

// "없으면 만들어 둔다" 캐시. 두 요청이 동시에 처음 부르면 몇 번 만들까?
// r1 = 만든 횟수, r2 = 두 스레드가 같은 객체를 받았으면 1
public class LazyInit {

    static final class Config {}

    @JCStressTest
    @Outcome(id = "1, 1", expect = Expect.ACCEPTABLE, desc = "한 번 만들고 같이 썼다")
    @Outcome(id = "2, 0", expect = Expect.ACCEPTABLE_INTERESTING, desc = "두 번 만들고 서로 다른 걸 받았다")
    @Outcome(id = "2, 1", expect = Expect.ACCEPTABLE_INTERESTING, desc = "두 번 만들었다")
    @State
    public static class Plain {
        final AtomicInteger made = new AtomicInteger();
        Config cache;
        Config ra, rb;

        Config get() {
            if (cache == null) {
                made.incrementAndGet();
                cache = new Config();
            }
            return cache;
        }

        @Actor
        public void a() {
            ra = get();
        }

        @Actor
        public void b() {
            rb = get();
        }

        @Arbiter
        public void end(II_Result r) {
            r.r1 = made.get();
            r.r2 = (ra == rb) ? 1 : 0;
        }
    }

    @JCStressTest
    @Outcome(id = "1, 1", expect = Expect.ACCEPTABLE, desc = "한 번 만들고 같이 썼다")
    @Outcome(
            id = {"2, 0", "2, 1"},
            expect = Expect.FORBIDDEN,
            desc = "synchronized면 나오면 안 된다")
    @State
    public static class Synchronized {
        final AtomicInteger made = new AtomicInteger();
        Config cache;
        Config ra, rb;

        synchronized Config get() {
            if (cache == null) {
                made.incrementAndGet();
                cache = new Config();
            }
            return cache;
        }

        @Actor
        public void a() {
            ra = get();
        }

        @Actor
        public void b() {
            rb = get();
        }

        @Arbiter
        public void end(II_Result r) {
            r.r1 = made.get();
            r.r2 = (ra == rb) ? 1 : 0;
        }
    }

    // 확인 실험: 센다는 표시를 공개 뒤에, 각자 자기 필드에 일반 쓰기로.
    // AtomicInteger가 "확인 → 저장" 틈을 넓히는지 Plain과 같은 설정끼리 비교한다
    @JCStressTest
    @Outcome(id = "1, 1", expect = Expect.ACCEPTABLE, desc = "한 번 만들고 같이 썼다")
    @Outcome(
            id = {"2, 0", "2, 1"},
            expect = Expect.ACCEPTABLE_INTERESTING,
            desc = "두 번 만들었다")
    @State
    public static class PlainFlag {
        Config cache;
        Config ra, rb;
        int madeA, madeB;

        Config getA() {
            if (cache == null) {
                cache = new Config();
                madeA = 1;
            }
            return cache;
        }

        Config getB() {
            if (cache == null) {
                cache = new Config();
                madeB = 1;
            }
            return cache;
        }

        @Actor
        public void a() {
            ra = getA();
        }

        @Actor
        public void b() {
            rb = getB();
        }

        @Arbiter
        public void end(II_Result r) {
            r.r1 = madeA + madeB;
            r.r2 = (ra == rb) ? 1 : 0;
        }
    }
}
