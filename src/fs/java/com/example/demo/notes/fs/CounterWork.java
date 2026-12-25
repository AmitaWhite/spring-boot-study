package com.example.demo.notes.fs;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.infra.Blackhole;

/**
 * 5절 — 카운터를 올리는 사이에 다른 일(work)을 끼운다. 실제 코드는 쉬지 않고 올리기만 하지 않는다.
 * work 는 Blackhole.consumeCPU 의 토큰 수(계산만 하는 빈 일). 0이면 3절 Counter 와 같다.
 * 결과는 모든 스레드를 합친 1µs당 "일 + 증가" 횟수.
 */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
public class CounterWork {

    @Param({"0", "100", "1000"})
    public long work;

    final AtomicLong atomic = new AtomicLong();
    final LongAdder adder = new LongAdder();

    @Benchmark
    public void workOnly() {
        Blackhole.consumeCPU(work);
    }

    @Benchmark
    public long atomicLong() {
        Blackhole.consumeCPU(work);
        return atomic.incrementAndGet();
    }

    @Benchmark
    public void longAdder() {
        Blackhole.consumeCPU(work);
        adder.increment();
    }
}
