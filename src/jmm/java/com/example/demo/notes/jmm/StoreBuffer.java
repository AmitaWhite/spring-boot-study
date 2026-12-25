package com.example.demo.notes.jmm;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import org.openjdk.jcstress.annotations.*;
import org.openjdk.jcstress.infra.results.II_Result;

// 두 스레드가 각자 자기 변수에 1을 쓰고, 상대 변수를 읽는다.
// 순서대로만 돈다면 (0, 0)은 나올 수 없다. 한 쪽은 먼저 썼을 테니까.
public class StoreBuffer {

    @JCStressTest
    @Outcome(
            id = {"0, 1", "1, 0", "1, 1"},
            expect = Expect.ACCEPTABLE,
            desc = "순서대로 돈 결과")
    @Outcome(id = "0, 0", expect = Expect.ACCEPTABLE_INTERESTING, desc = "둘 다 상대의 쓰기를 못 봤다")
    @State
    public static class Plain {
        int x, y;

        @Actor
        public void a(II_Result r) {
            x = 1;
            r.r1 = y;
        }

        @Actor
        public void b(II_Result r) {
            y = 1;
            r.r2 = x;
        }
    }

    @JCStressTest
    @Outcome(
            id = {"0, 1", "1, 0", "1, 1"},
            expect = Expect.ACCEPTABLE,
            desc = "순서대로 돈 결과")
    @Outcome(id = "0, 0", expect = Expect.FORBIDDEN, desc = "volatile이면 나오면 안 된다")
    @State
    public static class Volatile {
        volatile int x, y;

        @Actor
        public void a(II_Result r) {
            x = 1;
            r.r1 = y;
        }

        @Actor
        public void b(II_Result r) {
            y = 1;
            r.r2 = x;
        }
    }

    // 2-1: 읽기는 acquire, 쓰기는 release(VarHandle). volatile보다 약한 약속
    @JCStressTest
    @Outcome(
            id = {"0, 1", "1, 0", "1, 1"},
            expect = Expect.ACCEPTABLE,
            desc = "순서대로 돈 결과")
    @Outcome(id = "0, 0", expect = Expect.ACCEPTABLE_INTERESTING, desc = "release · acquire로는 막지 못한다")
    @State
    public static class AcquireRelease {
        static final VarHandle X, Y;

        static {
            try {
                var l = MethodHandles.lookup();
                X = l.findVarHandle(AcquireRelease.class, "x", int.class);
                Y = l.findVarHandle(AcquireRelease.class, "y", int.class);
            } catch (ReflectiveOperationException e) {
                throw new ExceptionInInitializerError(e);
            }
        }

        int x, y;

        @Actor
        public void a(II_Result r) {
            X.setRelease(this, 1);
            r.r1 = (int) Y.getAcquire(this);
        }

        @Actor
        public void b(II_Result r) {
            Y.setRelease(this, 1);
            r.r2 = (int) X.getAcquire(this);
        }
    }
}
