package com.example.demo.notes.obs.common;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * JMH 없이 작은 비용을 재는 측정기. 한 JVM 에서 조건 하나만 잰다(조건마다 JVM 을 새로 띄운다 — Fork).
 *
 * <ul>
 * <li>한 번 호출을 따로 재지 않고 N번을 한 묶음(약 50ms)으로 재서 N으로 나눈다.</li>
 * <li>미리 데우기 1초 · 2만 번 이상 → 묶음 크기 정하기 → 워밍업 → 묶음 크기 다시 정하기.</li>
 * <li>워밍업: 200ms 묶음을 돌려 연속 5개의 최대가 최소의 1.1배 안에 들면 끝 (상한 -Dob.warmMax 초, 기본 10).</li>
 * <li>측정: 묶음 10개 → 시간은 묶음들의 중앙값.</li>
 * <li>할당: 부른 스레드의 할당 바이트 + JVM 전체 할당 바이트(다른 스레드로 옮겨 간 일 포함).</li>
 * <li>CPU: 부른 스레드의 CPU 시간 + 프로세스 전체 CPU 시간.</li>
 * <li>죽은 코드 제거를 막으려고 op 의 반환값을 모아 volatile 필드에 쓴다.</li>
 * </ul>
 */
public final class Bench {

    private Bench() {}

    /** 한 번의 작업. i 는 호출 번호(인자 배열을 돌려 쓰는 데 쓴다). 반환값은 버리지 않고 모은다. */
    public interface Op {
        long run(long i);
    }

    public static volatile long sink;

    private static final com.sun.management.ThreadMXBean TM =
            (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
    private static final com.sun.management.OperatingSystemMXBean OS =
            (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();

    /**
     * @param nsPerOp       묶음(기본 10개)의 중앙값
     * @param nsMin         묶음 중 가장 빠른 값
     * @param nsMax         묶음 중 가장 느린 값
     * @param thrBytesPerOp 부른 스레드의 할당 / op
     * @param allBytesPerOp JVM 전체 할당 / op
     * @param thrCpuPerOp   부른 스레드 CPU ns / op
     * @param procCpuPerOp  프로세스 CPU ns / op
     * @param gcPerMop      100만 op 당 GC 횟수
     * @param ops           측정한 op 수
     */
    public record Result(
            double nsPerOp,
            double nsMin,
            double nsMax,
            double thrBytesPerOp,
            double allBytesPerOp,
            double thrCpuPerOp,
            double procCpuPerOp,
            double gcPerMop,
            long ops) {

        public String tsv() {
            return String.format(
                    "%.2f\t%.2f\t%.2f\t%.1f\t%.1f\t%.1f\t%.1f\t%.3f\t%d",
                    nsPerOp, nsMin, nsMax, thrBytesPerOp, allBytesPerOp, thrCpuPerOp, procCpuPerOp, gcPerMop, ops);
        }

        public static final String HEADER = "ns\tnsMin\tnsMax\tthrB\tallB\tthrCpu\tprocCpu\tgcPerMop\tops";
    }

    /** 한 스레드로 잰다. settle 은 측정이 끝난 뒤 다른 스레드의 남은 일(비동기 큐 등)을 기다리는 함수. */
    public static Result one(Op op, Runnable settle) {
        // 1) 미리 데우기: 1초 이상 + 2만 번 이상 (첫 호출은 클래스 로딩으로 수십 ms 라 그걸로 묶음 크기를 정하면 안 된다)
        prewarm(op);
        // 2) 묶음 크기 → 3) 수렴할 때까지 워밍업 → 4) 묶음 크기를 다시 정한다 (JIT 가 끝난 속도로)
        long n = calibrate(op);
        warmup(op, n);
        n = calibrate(op);
        long gc0 = gcCount();
        long thrB0 = TM.getCurrentThreadAllocatedBytes();
        long allB0 = TM.getTotalThreadAllocatedBytes();
        long thrC0 = TM.getCurrentThreadCpuTime();
        long procC0 = OS.getProcessCpuTime();
        List<Double> per = new ArrayList<>();
        long acc = 0;
        long i = 0;
        for (int b = 0; b < BATCHES; b++) {
            long t0 = System.nanoTime();
            for (long k = 0; k < n; k++) {
                acc ^= op.run(i++);
            }
            per.add((System.nanoTime() - t0) / (double) n);
        }
        // 묶음 평균과 "느린 묶음"(가장 빠른 묶음의 1.25배 넘음) 비율 — 한 실행 안에 두 모드가 섞이는지 본다
        lastMean = per.stream().mapToDouble(Double::doubleValue).average().orElse(0);
        double fastest = Text.min(per);
        lastSlowFrac = per.stream().filter(v -> v > fastest * 1.25).count() / (double) per.size();
        long thrC1 = TM.getCurrentThreadCpuTime();
        long thrB1 = TM.getCurrentThreadAllocatedBytes();
        if (settle != null) {
            settle.run();
        }
        long allB1 = TM.getTotalThreadAllocatedBytes();
        long procC1 = OS.getProcessCpuTime();
        long gc1 = gcCount();
        sink = acc;
        double ops = (double) i;
        return new Result(
                Text.median(per),
                Text.min(per),
                Text.max(per),
                (thrB1 - thrB0) / ops,
                (allB1 - allB0) / ops,
                (thrC1 - thrC0) / ops,
                (procC1 - procC0) / ops,
                (gc1 - gc0) * 1e6 / ops,
                i);
    }

    /**
     * threads 개 스레드가 동시에 sec 초 동안 돈다. 시간은 "스레드 하나가 op 하나에 쓴 벽시계 ns"
     * (= 경과 × 스레드 수 ÷ 전체 op). 워밍업은 같은 길이로 한 번 먼저 돈다.
     */
    public static Result many(Op op, int threads, double sec, Runnable settle) throws InterruptedException {
        runFor(op, threads, sec); // 워밍업
        long gc0 = gcCount();
        long allB0 = TM.getTotalThreadAllocatedBytes();
        long procC0 = OS.getProcessCpuTime();
        long t0 = System.nanoTime();
        long ops = runFor(op, threads, sec);
        long el = System.nanoTime() - t0;
        if (settle != null) {
            settle.run();
        }
        long allB1 = TM.getTotalThreadAllocatedBytes();
        long procC1 = OS.getProcessCpuTime();
        long gc1 = gcCount();
        double ns = el * (double) threads / ops;
        return new Result(
                ns,
                ns,
                ns,
                Double.NaN,
                (allB1 - allB0) / (double) ops,
                Double.NaN,
                (procC1 - procC0) / (double) ops,
                (gc1 - gc0) * 1e6 / ops,
                ops);
    }

    private static long runFor(Op op, int threads, double sec) throws InterruptedException {
        AtomicBoolean go = new AtomicBoolean(true);
        AtomicLong total = new AtomicLong();
        CountDownLatch start = new CountDownLatch(1);
        List<Thread> ts = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            final long base = (long) t << 40;
            ts.add(Thread.ofPlatform().name("bench-" + t).start(() -> {
                try {
                    start.await();
                } catch (InterruptedException e) {
                    return;
                }
                long acc = 0;
                long i = base;
                while (go.get()) {
                    for (int k = 0; k < 256; k++) {
                        acc ^= op.run(i++);
                    }
                }
                total.addAndGet(i - base);
                sink ^= acc;
            }));
        }
        start.countDown();
        Thread.sleep((long) (sec * 1000));
        go.set(false);
        for (Thread t : ts) {
            t.join();
        }
        return total.get();
    }

    private static void prewarm(Op op) {
        long t0 = System.nanoTime();
        long deadline = t0 + 10_000_000_000L;
        long acc = 0;
        long i = 0;
        while ((System.nanoTime() - t0 < 1_000_000_000L || i < 20_000) && System.nanoTime() < deadline) {
            acc ^= op.run(i++);
        }
        sink = acc;
    }

    /** 묶음 하나가 약 batchMs(기본 50ms) 가 되는 N. 묶음 10개 = 측정 창 약 0.5초. */
    private static long calibrate(Op op) {
        long target = (long) (Double.parseDouble(System.getProperty("ob.batchMs", "50")) * 1_000_000L);
        long n = 1;
        long i = 0;
        long acc = 0;
        while (true) {
            long t0 = System.nanoTime();
            for (long k = 0; k < n; k++) {
                acc ^= op.run(i++);
            }
            long el = System.nanoTime() - t0;
            if (el >= 10_000_000L || n >= (1L << 34)) {
                sink = acc;
                return Math.max(1, n * target / Math.max(1, el));
            }
            n *= 2;
        }
    }

    /** 워밍업이 상한까지 가도 수렴하지 않았으면 true (결과 줄에 표시한다). */
    public static volatile boolean warmCapped;
    /** 측정 묶음 수. 기본 10 (측정 창 약 0.5초). -Dob.batches 로 늘린다. */
    public static final int BATCHES = Integer.getInteger("ob.batches", 10);
    /** 마지막 one() 의 묶음 평균 ns/op (중앙값은 꼬리를 지우므로 같이 본다) */
    public static volatile double lastMean;
    /** 마지막 one() 에서 가장 빠른 묶음의 1.25배를 넘은 묶음의 비율 */
    public static volatile double lastSlowFrac;

    private static void warmup(Op op, long n) {
        warmCapped = true;
        // 워밍업 상한: 기본 10초. 로그처럼 파일이 커지는 실험은 -Dob.warmMax=3 으로 줄인다.
        long deadline = System.nanoTime() + (long) (Double.parseDouble(System.getProperty("ob.warmMax", "10")) * 1e9);
        List<Double> last = new ArrayList<>();
        long acc = 0;
        long i = 0;
        long per = Math.max(
                1,
                n
                        * 200_000_000L
                        / Math.max(1, (long)
                                (Double.parseDouble(System.getProperty("ob.batchMs", "50")) * 1_000_000L))); // 약 200ms
        while (System.nanoTime() < deadline) {
            long t0 = System.nanoTime();
            for (long k = 0; k < per; k++) {
                acc ^= op.run(i++);
            }
            last.add((System.nanoTime() - t0) / (double) per);
            if (last.size() > 5) {
                last.remove(0);
            }
            if (last.size() == 5) {
                double lo = Text.min(last);
                double hi = Text.max(last);
                if (hi <= lo * 1.10) {
                    warmCapped = false;
                    break;
                }
            }
        }
        sink = acc;
    }

    private static long gcCount() {
        long c = 0;
        for (var g : ManagementFactory.getGarbageCollectorMXBeans()) {
            c += Math.max(0, g.getCollectionCount());
        }
        return c;
    }
}
