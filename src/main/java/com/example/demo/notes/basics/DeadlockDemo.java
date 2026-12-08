package com.example.demo.notes.basics;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;

/**
 * 데드락: 두 스레드가 락 두 개를 반대 순서로 잡으면 서로를 영원히 기다린다.
 * JVM 은 데드락을 "찾아 줄" 수는 있지만 풀어 주지는 않는다 (DB 와 다른 점).
 *
 *   ./gradlew -q runMain -Pmain=com.example.demo.notes.basics.DeadlockDemo
 *   ./gradlew -q runMain -Pmain=com.example.demo.notes.basics.DeadlockDemo -Pargs=ordered
 */
public class DeadlockDemo {

    static final Object ACCOUNT_A = new Object();
    static final Object ACCOUNT_B = new Object();

    public static void main(String[] args) throws Exception {
        boolean ordered = args.length > 0 && args[0].equals("ordered");
        long t0 = System.nanoTime();

        // 이체 1: A → B,  이체 2: B → A
        Thread t1 = new Thread(() -> transfer(ACCOUNT_A, ACCOUNT_B, "A→B", t0), "transfer-1");
        Thread t2 = ordered
                ? new Thread(() -> transfer(ACCOUNT_A, ACCOUNT_B, "B→A", t0), "transfer-2") // 항상 A 먼저
                : new Thread(() -> transfer(ACCOUNT_B, ACCOUNT_A, "B→A", t0), "transfer-2");
        t1.setDaemon(true);
        t2.setDaemon(true);
        t1.start();
        t2.start();
        t1.join(2000);
        t2.join(100);

        ThreadMXBean mx = ManagementFactory.getThreadMXBean();
        long[] ids = mx.findDeadlockedThreads();
        if (ids == null) {
            log(t0, "main", "데드락 없음 — 두 이체 모두 끝남");
            return;
        }
        log(t0, "main", "2초가 지나도 안 끝남 → JVM 에 물어보니 데드락:");
        for (ThreadInfo info : mx.getThreadInfo(ids)) {
            System.out.printf("          %s 는 %s 를 기다리는 중, 그 락의 주인은 %s%n",
                    info.getThreadName(), shortLock(info.getLockName()), info.getLockOwnerName());
        }
    }

    static void transfer(Object first, Object second, String name, long t0) {
        synchronized (first) {
            log(t0, name, "첫 번째 락 잡음");
            sleep(100);                              // 이 사이에 상대도 자기 첫 번째 락을 잡는다
            log(t0, name, "두 번째 락 기다리는 중...");
            synchronized (second) {
                log(t0, name, "두 번째 락 잡음 → 이체 완료");
            }
        }
    }

    static String shortLock(String lockName) {
        // "java.lang.Object@1b2c3d" → 어느 계좌인지
        return lockName.endsWith(Integer.toHexString(System.identityHashCode(ACCOUNT_A))) ? "계좌 A" : "계좌 B";
    }

    static void log(long t0, String who, String msg) {
        System.out.printf("%5.2fs  %-5s %s%n", (System.nanoTime() - t0) / 1e9, who, msg);
    }

    static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
