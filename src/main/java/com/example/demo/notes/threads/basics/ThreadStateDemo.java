package com.example.demo.notes.threads.basics;

import java.util.concurrent.CountDownLatch;

/**
 * Thread.State 6가지를 실제로 하나씩 만들어 관찰한다.
 *
 * <pre>
 * ./gradlew -q runMain -Pmain=com.example.demo.notes.threads.basics.ThreadStateDemo
 * </pre>
 *
 * NEW → RUNNABLE → (BLOCKED | WAITING | TIMED_WAITING) → TERMINATED
 */
public class ThreadStateDemo {

    private static final Object LOCK = new Object();

    public static void main(String[] args) throws Exception {
        // NEW: 객체만 만들고 start() 전
        Thread t = new Thread(ThreadStateDemo::busy, "worker");
        print("new Thread() 직후", t);

        // RUNNABLE: start() 후 CPU 를 쓰는 중 (또는 OS 가 스케줄 대기 중 — 자바는 둘을 구분하지 않는다)
        t.start();
        Thread.sleep(50);
        print("start() 후 계산 중", t);
        t.interrupt();
        t.join();

        // TIMED_WAITING: sleep(ms), wait(ms), join(ms) — 시간이 지나면 스스로 깨어난다
        Thread sleeper = new Thread(() -> sleepQuietly(1_000), "sleeper");
        sleeper.start();
        Thread.sleep(50);
        print("Thread.sleep(1000) 중", sleeper);

        // WAITING: wait(), join(), LockSupport.park() — 누가 깨워 줘야(notify/countDown) 한다
        CountDownLatch latch = new CountDownLatch(1);
        Thread waiter = new Thread(() -> awaitQuietly(latch), "waiter");
        waiter.start();
        Thread.sleep(50);
        print("latch.await() 중", waiter);

        // BLOCKED: synchronized 모니터를 다른 스레드가 쥐고 있어 들어가지 못함
        Thread blocked;
        synchronized (LOCK) { // main 이 락을 쥔 채로
            blocked = new Thread(
                    () -> {
                        synchronized (LOCK) {
                            /* 들어가고 싶다 */
                        }
                    },
                    "blocked");
            blocked.start();
            Thread.sleep(50);
            print("synchronized 진입 대기", blocked);
        } // 여기서 락을 놓으면 blocked 가 들어간다

        latch.countDown();
        sleeper.join();
        waiter.join();
        blocked.join();

        // TERMINATED: run() 이 끝남
        print("run() 종료 후", t);
        print("run() 종료 후", waiter);
    }

    // 인터럽트될 때까지 CPU 를 쓰는 작업
    static void busy() {
        long x = 0;
        while (!Thread.currentThread().isInterrupted()) {
            x++;
        }
    }

    static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    static void print(String when, Thread th) {
        System.out.printf("%-24s %-8s → %s%n", when, th.getName(), th.getState());
    }
}
