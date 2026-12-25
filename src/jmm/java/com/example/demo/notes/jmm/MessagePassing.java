package com.example.demo.notes.jmm;

import java.lang.invoke.VarHandle;
import org.openjdk.jcstress.annotations.*;
import org.openjdk.jcstress.infra.results.II_Result;

// 한 스레드가 data를 채우고 ready를 켠다. 다른 스레드는 ready를 보고 data를 읽는다.
// ready = 1을 봤는데 data = 0이면, 두 쓰기의 순서가 뒤집혀 보인 것이다.
public class MessagePassing {

    @JCStressTest
    @Outcome(
            id = {"0, 0", "0, 42", "1, 42"},
            expect = Expect.ACCEPTABLE,
            desc = "순서대로 본 결과")
    @Outcome(id = "1, 0", expect = Expect.ACCEPTABLE_INTERESTING, desc = "ready는 봤는데 data는 못 봤다")
    @State
    public static class Plain {
        int data;
        int ready;

        @Actor
        public void writer() {
            data = 42;
            ready = 1;
        }

        @Actor
        public void reader(II_Result r) {
            r.r1 = ready;
            r.r2 = data;
        }
    }

    @JCStressTest
    @Outcome(
            id = {"0, 0", "0, 42", "1, 42"},
            expect = Expect.ACCEPTABLE,
            desc = "순서대로 본 결과")
    @Outcome(id = "1, 0", expect = Expect.FORBIDDEN, desc = "ready가 volatile이면 나오면 안 된다")
    @State
    public static class VolatileReady {
        int data;
        volatile int ready;

        @Actor
        public void writer() {
            data = 42;
            ready = 1;
        }

        @Actor
        public void reader(II_Result r) {
            r.r1 = ready;
            r.r2 = data;
        }
    }

    // 3-1 해 보기 (a): 깃발을 먼저 켜면? ready는 volatile인데 순서가 거꾸로
    @JCStressTest
    @Outcome(
            id = {"0, 0", "0, 42", "1, 42"},
            expect = Expect.ACCEPTABLE,
            desc = "순서대로 본 결과")
    @Outcome(id = "1, 0", expect = Expect.ACCEPTABLE_INTERESTING, desc = "깃발이 먼저라 data가 아직 없다")
    @State
    public static class FlagFirst {
        int data;
        volatile int ready;

        @Actor
        public void writer() {
            ready = 1;
            data = 42;
        }

        @Actor
        public void reader(II_Result r) {
            r.r1 = ready;
            r.r2 = data;
        }
    }

    // 3-1 해 보기 (b): volatile을 깃발이 아니라 data에 붙이면?
    @JCStressTest
    @Outcome(
            id = {"0, 0", "0, 42", "1, 42"},
            expect = Expect.ACCEPTABLE,
            desc = "순서대로 본 결과")
    @Outcome(id = "1, 0", expect = Expect.ACCEPTABLE_INTERESTING, desc = "data가 volatile이어도 깃발이 일반이면")
    @State
    public static class VolatileData {
        volatile int data;
        int ready;

        @Actor
        public void writer() {
            data = 42;
            ready = 1;
        }

        @Actor
        public void reader(II_Result r) {
            r.r1 = ready;
            r.r2 = data;
        }
    }

    // 확인 실험: 읽는 쪽 두 읽기 사이에 loadLoadFence. x86에서는 기계어가 안 나오고
    // 컴파일러가 두 읽기의 순서를 못 바꾸게만 한다. 여기서 사라지면 원인은 JIT다
    @JCStressTest
    @Outcome(
            id = {"0, 0", "0, 42", "1, 42"},
            expect = Expect.ACCEPTABLE,
            desc = "순서대로 본 결과")
    @Outcome(id = "1, 0", expect = Expect.ACCEPTABLE_INTERESTING, desc = "ready는 봤는데 data는 못 봤다")
    @State
    public static class ReaderLoadLoadFence {
        int data;
        int ready;

        @Actor
        public void writer() {
            data = 42;
            ready = 1;
        }

        @Actor
        public void reader(II_Result r) {
            int rd = ready;
            VarHandle.loadLoadFence();
            r.r1 = rd;
            r.r2 = data;
        }
    }

    // 확인 실험 2: 쓰는 쪽에도 storeStoreFence. 양쪽 다 묶으면 0이 되나
    @JCStressTest
    @Outcome(
            id = {"0, 0", "0, 42", "1, 42"},
            expect = Expect.ACCEPTABLE,
            desc = "순서대로 본 결과")
    @Outcome(id = "1, 0", expect = Expect.ACCEPTABLE_INTERESTING, desc = "ready는 봤는데 data는 못 봤다")
    @State
    public static class BothFences {
        int data;
        int ready;

        @Actor
        public void writer() {
            data = 42;
            VarHandle.storeStoreFence();
            ready = 1;
        }

        @Actor
        public void reader(II_Result r) {
            int rd = ready;
            VarHandle.loadLoadFence();
            r.r1 = rd;
            r.r2 = data;
        }
    }
}
