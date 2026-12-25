package com.example.demo.notes.prof;

import java.lang.management.ManagementFactory;
import java.util.Map;
import java.util.function.Supplier;

/**
 * docs/notes/profiling — "배치가 느리다"를 받았을 때 무엇부터 재나.
 *
 *   ./gradlew -q profLab -Pscenario=cpu    (cpu · db · lock)
 *
 * 각 시나리오는 같은 일을 "느린 판"과 "고친 판"으로 한다.
 * 출력의 핵심은 걸린 시간(벽시계)과 쓴 CPU 시간의 비율이다.
 *   CPU ÷ 벽시계 ≈ 일하는 스레드 수 → CPU를 쓰느라 느리다
 *   CPU ÷ 벽시계 ≪ 1               → 무언가를 기다리느라 느리다
 */
public class ProfLab {

    public static void main(String[] args) throws Exception {
        String scenario = args.length > 0 ? args[0] : "cpu";
        String variant = args.length > 1 ? args[1] : "both";
        System.out.printf(
                "# profLab %s · JDK %s · 코어 %d · pid %d%n",
                scenario,
                Runtime.version().feature(),
                Runtime.getRuntime().availableProcessors(),
                ProcessHandle.current().pid());
        Map<String, Runnable> s = Map.of(
                "cpu", () -> CpuBatch.run(variant),
                "db", () -> DbBatch.run(variant),
                "lock", () -> LockBatch.run(variant));
        Runnable r = s.get(scenario);
        if (r == null) throw new IllegalArgumentException("scenario: cpu · db · lock");
        r.run();
    }

    /** 프로세스 전체가 쓴 CPU 시간(ns). JIT · GC 스레드 몫도 들어 있다. */
    static long processCpuNanos() {
        var os = (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
        return os.getProcessCpuTime();
    }

    record Result<T>(T value, long wallMs, long cpuMs) {
        double ratio() {
            return wallMs == 0 ? 0 : (double) cpuMs / wallMs;
        }
    }

    static <T> Result<T> measure(Supplier<T> work) {
        long c0 = processCpuNanos();
        long t0 = System.nanoTime();
        T v = work.get();
        long wall = (System.nanoTime() - t0) / 1_000_000;
        long cpu = (processCpuNanos() - c0) / 1_000_000;
        return new Result<>(v, wall, cpu);
    }

    static void header() {
        System.out.println("  판         벽시계 ms  CPU ms CPU÷벽시계  결과");
    }

    static void row(String name, Result<?> r) {
        System.out.printf("  %s %9d %7d %10.2f   %s%n", pad(name, 10), r.wallMs(), r.cpuMs(), r.ratio(), r.value());
    }

    /** 한글은 두 칸으로 쳐서 오른쪽을 공백으로 채운다 (열 맞춤). */
    static String pad(String s, int width) {
        int w = 0;
        for (char ch : s.toCharArray()) w += (ch >= 0xAC00 && ch <= 0xD7A3) ? 2 : 1;
        return s + " ".repeat(Math.max(0, width - w));
    }
}
