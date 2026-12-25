package com.example.demo.notes.fs;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.TearDown;
import org.openjdk.jol.vm.VM;

/**
 * 2-3절 — PadAtomic(stride 1, 바로 붙은 칸)과 같다. 다만 칸이 캐시 라인 경계의 어디에 놓일지 정한다.
 *   same  : 0번 칸이 줄의 맨 앞(주소 % 64 == 0) → 스레드 둘의 칸이 같은 줄
 *   split : 0번 칸이 줄의 맨 끝(주소 % 64 == 56) → 1번 칸은 다음 줄
 * 배열 주소는 JOL로 읽는다. AtomicLongArray 도 안에서 같은 VarHandle 을 쓴다.
 * 스레드 2개로 돌린다: -Pargs='-t 2'
 */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
public class PadAlign {

    static final VarHandle AA = MethodHandles.arrayElementVarHandle(long[].class);

    @Param({"same", "split"})
    public String mode;

    long[] cells;
    int start;
    final AtomicInteger next = new AtomicInteger();

    @Setup
    public void setup() {
        cells = new long[64 * 16 + 32];
        next.set(0);
        int target = mode.equals("same") ? 0 : 56;
        start = 16;
        while (((address() + start * 8L) & 63) != target) {
            start++;
        }
        System.out.printf(
                "%n[칸 위치] %s: 0번 칸 %% 64 = %d, 1번 칸 %% 64 = %d%n",
                mode, (address() + start * 8L) & 63, (address() + start * 8L + 8) & 63);
    }

    long address() {
        return VM.current().addressOf(cells) + VM.current().arrayBaseOffset("long");
    }

    @TearDown
    public void check() { // 측정 중에 GC가 배열을 옮기지 않았는지 확인
        System.out.printf("%n[끝난 뒤] 0번 칸 %% 64 = %d%n", (address() + start * 8L) & 63);
    }

    @State(Scope.Thread)
    public static class Me {
        int idx;

        @Setup
        public void setup(PadAlign p) {
            idx = p.start + p.next.getAndIncrement();
        }
    }

    @Benchmark
    public long inc(Me me) {
        return (long) AA.getAndAdd(cells, me.idx, 1L); // incrementAndGet 과 같은 원자 연산
    }
}
