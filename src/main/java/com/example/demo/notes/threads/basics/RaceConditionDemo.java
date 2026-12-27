package com.example.demo.notes.threads.basics;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 여러 스레드가 공유 변수를 동시에 고칠 때 생기는 경쟁 조건(race condition)과 세 가지 결과 비교.
 *
 * <pre>
 * ./gradlew -q runMain -Pmain=com.example.demo.notes.threads.basics.RaceConditionDemo
 * </pre>
 *
 * count++ 는 한 줄이지만 실제로는 읽기 → 더하기 → 쓰기 세 단계라, 사이에 다른 스레드가 끼어들면 증가분이 사라진다.
 */
public class RaceConditionDemo {

    static final int THREADS = 4;
    static final int PER_THREAD = 1_000_000;

    // 보호 없음
    static int unsafeCount = 0;

    // synchronized — 모니터 락으로 한 번에 한 스레드만
    static int syncCount = 0;

    static synchronized void syncIncrement() {
        syncCount++;
    }

    // AtomicInteger — CPU 원자 명령으로 락 없이 증가 (x86 JIT는 lock xadd 하나, CAS 반복이 아님)
    static final AtomicInteger atomicCount = new AtomicInteger();

    public static void main(String[] args) throws InterruptedException {
        int expected = THREADS * PER_THREAD;
        System.out.printf("스레드 %d개 × %,d번 증가 → 기대값 %,d%n%n", THREADS, PER_THREAD, expected);

        for (int round = 1; round <= 3; round++) {
            unsafeCount = 0;
            syncCount = 0;
            atomicCount.set(0);

            long unsafeMs = run(() -> unsafeCount++);
            long syncMs = run(RaceConditionDemo::syncIncrement);
            long atomicMs = run(atomicCount::incrementAndGet);

            System.out.printf("[%d회차]%n", round);
            System.out.printf(
                    "  보호 없음      %,11d  (잃어버린 증가 %,d)  %4dms%n", unsafeCount, expected - unsafeCount, unsafeMs);
            System.out.printf("  synchronized  %,11d  %4dms%n", syncCount, syncMs);
            System.out.printf("  AtomicInteger %,11d  %4dms%n", atomicCount.get(), atomicMs);
        }
    }

    static long run(Runnable increment) throws InterruptedException {
        List<Thread> threads = new ArrayList<>();
        long start = System.nanoTime();
        for (int i = 0; i < THREADS; i++) {
            Thread t = new Thread(() -> {
                for (int j = 0; j < PER_THREAD; j++) {
                    increment.run();
                }
            });
            threads.add(t);
            t.start();
        }
        for (Thread t : threads) {
            t.join();
        }
        return (System.nanoTime() - start) / 1_000_000;
    }
}
