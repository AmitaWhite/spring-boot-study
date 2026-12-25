package com.example.demo.notes.threads.c10k;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

/**
 * C10K 를 "동시에 대기하는 작업 N개"로 단순화해, 플랫폼 스레드와 가상 스레드가 각각 몇 개까지 버티는지 본다.
 *
 * <pre>
 * ./gradlew -q runMain -Pmain=com.example.demo.notes.threads.c10k.PlatformVsVirtualDemo -Pargs='platform 10000'
 * ./gradlew -q runMain -Pmain=com.example.demo.notes.threads.c10k.PlatformVsVirtualDemo -Pargs='virtual 100000'
 * </pre>
 *
 * 각 작업은 "응답을 기다리는 요청"처럼 그냥 잠들어 있다(블로킹 I/O 대기의 흉내).
 * 플랫폼 스레드 = OS 스레드 1:1 이라 OS 한도에 걸리고, 가상 스레드는 잠든 동안 OS 스레드를 놓아 준다.
 */
public class PlatformVsVirtualDemo {

    public static void main(String[] args) throws Exception {
        String mode = args.length > 0 ? args[0] : "virtual";
        int n = args.length > 1 ? Integer.parseInt(args[1]) : 10_000;
        System.out.printf(
                "모드=%s, 목표 동시 작업 수=%,d, CPU 코어=%d%n",
                mode, n, Runtime.getRuntime().availableProcessors());

        if (mode.equals("platform")) {
            platform(n);
        } else {
            virtual(n);
        }
    }

    // 플랫폼 스레드: 모두 latch 에서 대기시켜 "동시에 살아 있는" 상태를 만든다
    static void platform(int n) throws InterruptedException {
        CountDownLatch release = new CountDownLatch(1);
        List<Thread> threads = new ArrayList<>();
        long start = System.nanoTime();
        try {
            for (int i = 0; i < n; i++) {
                Thread t = new Thread(() -> awaitQuietly(release));
                t.start();
                threads.add(t);
                if ((i + 1) % 500 == 0) {
                    System.out.printf("  %,6d개 생성 (JVM 스레드 %,d)%n", i + 1, liveThreads());
                }
            }
            System.out.printf("성공: %,d개 동시 대기, %dms%n", threads.size(), ms(start));
        } catch (OutOfMemoryError e) {
            // 힙이 아니라 OS 가 스레드를 더 안 만들어 줘서 나는 OOM 이다
            System.out.printf("실패: %,d개째에서 OutOfMemoryError%n  → %s%n", threads.size() + 1, e.getMessage());
            System.out.printf("  그 순간 JVM 스레드 수 %,d (macOS 프로세스당 한도 kern.num_taskthreads=2048)%n", liveThreads());
        } finally {
            release.countDown();
            for (Thread t : threads) {
                t.join();
            }
        }
    }

    // 가상 스레드: 각자 1초 잠들었다 깬다. 잠든 동안 실제로 몇 개의 OS 스레드(캐리어)가 쓰였는지 센다
    static void virtual(int n) throws InterruptedException {
        Set<String> carriers = ConcurrentHashMap.newKeySet();
        CountDownLatch done = new CountDownLatch(n);
        AtomicReference<String> sample = new AtomicReference<>();
        long start = System.nanoTime();
        for (int i = 0; i < n; i++) {
            Thread.ofVirtual().start(() -> {
                carriers.add(carrierName());
                sample.compareAndSet(null, Thread.currentThread().toString());
                sleepQuietly(1_000);
                carriers.add(carrierName()); // 깨어날 땐 다른 캐리어일 수도 있다
                done.countDown();
            });
        }
        long launched = ms(start);
        int peakPlatform = liveThreads();
        done.await();
        System.out.printf("성공: 가상 스레드 %,d개 (생성 %dms, 전부 끝날 때까지 %dms)%n", n, launched, ms(start));
        System.out.printf("  그동안 JVM 의 플랫폼(OS) 스레드 수 %d, 실제로 쓰인 캐리어 스레드 %d개%n", peakPlatform, carriers.size());
        System.out.printf("  실행 중인 가상 스레드의 toString() 예: %s%n", sample.get());
    }

    // VirtualThread[#21]/runnable@ForkJoinPool-1-worker-3 → ForkJoinPool-1-worker-3
    static String carrierName() {
        String s = Thread.currentThread().toString();
        int at = s.indexOf('@');
        return at < 0 ? s : s.substring(at + 1);
    }

    static int liveThreads() {
        return ManagementFactory.getThreadMXBean().getThreadCount(); // 가상 스레드는 세지 않는다
    }

    static long ms(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }

    static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }
}
