package com.example.demo.notes.fs;

import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Group;
import org.openjdk.jmh.annotations.GroupThreads;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.State;

/**
 * 4절 — 한 객체의 필드 둘을 스레드 둘이 나눠 쓴다(통계 객체의 hits · misses 같은 모양).
 *   adjacent  : volatile long hits, misses 가 붙어 있다
 *   contended : 같은 필드에 @Contended — JVM이 앞뒤에 빈칸을 넣는다(-XX:-RestrictContended 필요)
 * 스레드는 그룹마다 2개(hits 1 · misses 1)로 고정. 결과는 두 스레드를 합친 초당 증가 횟수.
 */
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Fork(
        value = 1,
        jvmArgsAppend = {"-XX:-RestrictContended"})
public class Fields {

    @State(Scope.Group)
    public static class Stats {
        volatile long hits;
        volatile long misses;
    }

    @State(Scope.Group)
    public static class PaddedStats {
        @jdk.internal.vm.annotation.Contended
        volatile long hits;

        @jdk.internal.vm.annotation.Contended
        volatile long misses;
    }

    @Benchmark
    @Group("adjacent")
    @GroupThreads(1)
    public void hit(Stats s) {
        s.hits++;
    }

    @Benchmark
    @Group("adjacent")
    @GroupThreads(1)
    public void miss(Stats s) {
        s.misses++;
    }

    @Benchmark
    @Group("contended")
    @GroupThreads(1)
    public void hitPadded(PaddedStats s) {
        s.hits++;
    }

    @Benchmark
    @Group("contended")
    @GroupThreads(1)
    public void missPadded(PaddedStats s) {
        s.misses++;
    }
}
