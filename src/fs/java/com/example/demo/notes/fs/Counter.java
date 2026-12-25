package com.example.demo.notes.fs;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.State;

/**
 * 3절 — 모든 스레드가 "하나의" 카운터를 올린다. 요청 수 세기 같은 일.
 * 스레드 수는 -t 로. 결과는 모든 스레드를 합친 초당 증가 횟수.
 */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
public class Counter {

    final AtomicLong atomic = new AtomicLong();
    final LongAdder adder = new LongAdder();
    long locked;

    @Benchmark
    public long atomicLong() {
        return atomic.incrementAndGet();
    }

    @Benchmark
    public void longAdder() {
        adder.increment();
    }

    @Benchmark
    public synchronized void synchronizedLong() {
        locked++;
    }
}
