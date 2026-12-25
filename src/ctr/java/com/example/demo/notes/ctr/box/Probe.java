package com.example.demo.notes.ctr.box;

import com.example.demo.notes.ctr.common.Cg;
import com.sun.management.HotSpotDiagnosticMXBean;
import java.lang.management.ManagementFactory;
import java.util.concurrent.ForkJoinPool;

/**
 * 컨테이너 안에서 "JVM이 자기 몫을 얼마로 보는가"를 한 줄로 찍는다 (1절).
 * <p>
 * 인자 없음: KV 한 줄. 인자 "watch 초": 10ms마다 availableProcessors 를 보고, 바뀔 때마다 한 줄 찍는다
 * (바깥에서 docker update --cpus 로 제한을 바꾸는 실험).
 */
public final class Probe {

    public static void main(String[] args) throws Exception {
        if (args.length > 0 && "watch".equals(args[0])) {
            watch(Integer.parseInt(args[1]));
            return;
        }
        var hs = ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class);
        String gc = flag(hs, "UseSerialGC").equals("true")
                ? "Serial"
                : flag(hs, "UseG1GC").equals("true")
                        ? "G1"
                        : flag(hs, "UseParallelGC").equals("true")
                                ? "Parallel"
                                : flag(hs, "UseZGC").equals("true") ? "Z" : "?";
        long maxHeap = Long.parseLong(flag(hs, "MaxHeapSize"));
        System.out.println("KV cpus=" + Runtime.getRuntime().availableProcessors()
                + ";heapMb=" + (maxHeap >> 20)
                + ";gc=" + gc
                + ";pgc=" + flag(hs, "ParallelGCThreads")
                + ";cgc=" + flag(hs, "ConcGCThreads")
                + ";cic=" + flag(hs, "CICompilerCount")
                + ";fj=" + ForkJoinPool.commonPool().getParallelism()
                + ";cpuMax=" + Cg.read("cpu.max").replace(' ', '/')
                + ";cpuWeight=" + Cg.read("cpu.weight")
                + ";cpuset=" + Cg.read("cpuset.cpus.effective")
                + ";memMax=" + Cg.num("memory.max")
                + ";swapMax=" + Cg.num("memory.swap.max"));
    }

    private static String flag(HotSpotDiagnosticMXBean hs, String name) {
        return hs.getVMOption(name).getValue();
    }

    private static void watch(int seconds) throws InterruptedException {
        long t0 = System.nanoTime();
        int last = Runtime.getRuntime().availableProcessors();
        var hs = ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class);
        System.out.println("WATCH start cpus=" + last + " pgc=" + flag(hs, "ParallelGCThreads") + " fj="
                + ForkJoinPool.commonPool().getParallelism());
        System.out.flush();
        while (System.nanoTime() - t0 < seconds * 1_000_000_000L) {
            int now = Runtime.getRuntime().availableProcessors();
            if (now != last) {
                System.out.println("WATCH change cpus=" + last + "->" + now + " cpuMax="
                        + Cg.read("cpu.max").replace(' ', '/')
                        + " pgc=" + flag(hs, "ParallelGCThreads")
                        + " fj=" + ForkJoinPool.commonPool().getParallelism());
                System.out.flush();
                last = now;
            }
            Thread.sleep(10);
        }
        System.out.println("WATCH end cpus=" + last);
    }
}
