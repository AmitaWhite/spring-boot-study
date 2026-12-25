package com.example.demo.notes.jmm;

import java.util.concurrent.atomic.AtomicInteger;
import org.openjdk.jcstress.annotations.*;
import org.openjdk.jcstress.infra.results.I_Result;

// 두 스레드가 같은 변수에 ++를 한 번씩 한다. 둘 다 끝난 뒤(Arbiter) 값을 본다.
public class LostUpdate {

    @JCStressTest
    @Outcome(id = "2", expect = Expect.ACCEPTABLE, desc = "둘 다 반영")
    @Outcome(id = "1", expect = Expect.ACCEPTABLE_INTERESTING, desc = "하나를 잃었다")
    @State
    public static class Plain {
        int x;

        @Actor
        public void a() {
            x++;
        }

        @Actor
        public void b() {
            x++;
        }

        @Arbiter
        public void end(I_Result r) {
            r.r1 = x;
        }
    }

    @JCStressTest
    @Outcome(id = "2", expect = Expect.ACCEPTABLE, desc = "둘 다 반영")
    @Outcome(id = "1", expect = Expect.ACCEPTABLE_INTERESTING, desc = "volatile이어도 잃는다")
    @State
    public static class Volatile {
        volatile int x;

        @Actor
        public void a() {
            x++;
        }

        @Actor
        public void b() {
            x++;
        }

        @Arbiter
        public void end(I_Result r) {
            r.r1 = x;
        }
    }

    @JCStressTest
    @Outcome(id = "2", expect = Expect.ACCEPTABLE, desc = "둘 다 반영")
    @Outcome(id = "1", expect = Expect.FORBIDDEN, desc = "원자적이면 나오면 안 된다")
    @State
    public static class Atomic {
        final AtomicInteger x = new AtomicInteger();

        @Actor
        public void a() {
            x.incrementAndGet();
        }

        @Actor
        public void b() {
            x.incrementAndGet();
        }

        @Arbiter
        public void end(I_Result r) {
            r.r1 = x.get();
        }
    }
}
