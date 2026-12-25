package com.example.demo.notes.fs;

import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.State;

/** 1절 — 같은 sqrt 를 JMH로. 결과를 돌려주면 JMH가 받아서(Blackhole) 지우지 못하게 한다. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class Sqrt {

    double x = 12345.678;

    @Benchmark
    public void dropped() {
        Math.sqrt(x);
    } // 결과를 버린다

    @Benchmark
    public double returned() {
        return Math.sqrt(x);
    } // 결과를 돌려준다

    @Benchmark
    public double constant() {
        return Math.sqrt(12345.678);
    } // 상수를 넣는다
}
