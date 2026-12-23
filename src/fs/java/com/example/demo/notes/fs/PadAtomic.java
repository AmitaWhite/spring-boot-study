package com.example.demo.notes.fs;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLongArray;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;

/**
 * 2절 — Pad 와 같고, 칸을 AtomicLongArray 로 원자적으로 올린다(통계 · 카운터 코드에 흔한 모양). 스레드마다 "자기" 칸만 올린다. 칸 사이 거리(stride, long 단위)만 바꾼다.
 *   stride 1  : 칸이 8바이트씩 붙어 있다 → 8개가 한 캐시 라인(64바이트)
 *   stride 8  : 64바이트씩 떨어짐 → 칸마다 다른 캐시 라인
 *   stride 16 : 128바이트씩 떨어짐
 * 스레드 수는 JMH 옵션 -t 로 바꾼다. 결과는 모든 스레드를 합친 초당 증가 횟수.
 */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
public class PadAtomic {

    @Param({"1", "8", "16"})
    public int stride;

    AtomicLongArray cells;
    final AtomicInteger next = new AtomicInteger();

    @Setup
    public void setup() {
        cells = new AtomicLongArray(64 * 16 + 32);
        next.set(0);
    }

    @State(Scope.Thread)
    public static class Me {
        int idx;

        @Setup
        public void setup(PadAtomic p) {
            idx = 16 + p.next.getAndIncrement() * p.stride;   // 앞 16칸은 배열 머리와 떨어뜨린다
        }
    }

    @Benchmark
    public void inc(Me me) {
        cells.incrementAndGet(me.idx);   // 원자적으로 올린다(내 칸만)
    }
}
