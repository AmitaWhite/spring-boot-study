package com.example.demo.notes.ctr.box;

import com.example.demo.notes.ctr.common.Cg;
import java.lang.management.ManagementFactory;
import java.util.Map;
import java.util.SplittableRandom;

/**
 * 정해진 양의 할당을 하는 일 (7절). 살아 있는 데이터(live set)를 일정하게 들고 있으면서 그 일부를 계속 바꿔 끼운다.
 * 일의 양이 정해져 있으니 "끝날 때까지 걸린 시간"으로 GC 방식 · GC 스레드 수를 비교할 수 있다.
 * <p>
 * 인자: 총 할당 GB, live set MB. GC 멈춤은 -Xlog:gc 출력에서 바깥(CtrLab)이 읽는다.
 */
public final class GcWork {

    public static void main(String[] args) {
        double totalGb = Double.parseDouble(args[0]);
        int liveMb = Integer.parseInt(args[1]);
        int slots = liveMb * 1024; // 평균 1KB 짜리
        byte[][] live = new byte[slots][];
        SplittableRandom r = new SplittableRandom(7);
        for (int i = 0; i < slots; i++) {
            live[i] = new byte[1024];
        }
        var os = (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
        Map<String, Long> s0 = Cg.kv("cpu.stat");
        long cpu0 = os.getProcessCpuTime();
        long t0 = System.nanoTime();
        long budget = (long) (totalGb * (1L << 30));
        long done = 0;
        long sink = 0;
        while (done < budget) {
            int size = 64 + r.nextInt(1984); // 64B ~ 2KB, 평균 약 1KB
            byte[] b = new byte[size];
            b[0] = (byte) done;
            done += size + 16;
            if (r.nextInt(16) == 0) {
                live[r.nextInt(slots)] = b; // 1/16 은 오래 살아남는 쪽으로 (옛 세대 일)
            } else {
                sink += b[0];
            }
        }
        double wallS = (System.nanoTime() - t0) / 1e9;
        double cpuS = (os.getProcessCpuTime() - cpu0) / 1e9;
        Map<String, Long> s1 = Cg.kv("cpu.stat");
        long gcCount = 0;
        long gcMs = 0;
        for (var g : ManagementFactory.getGarbageCollectorMXBeans()) {
            gcCount += Math.max(0, g.getCollectionCount());
            gcMs += Math.max(0, g.getCollectionTime());
        }
        System.out.printf(
                "KV wallS=%.2f;cpuS=%.2f;throttled=%d;throttledMs=%.0f;gcCount=%d;gcMxMs=%d;sink=%d%n",
                wallS,
                cpuS,
                s1.getOrDefault("nr_throttled", 0L) - s0.getOrDefault("nr_throttled", 0L),
                (s1.getOrDefault("throttled_usec", 0L) - s0.getOrDefault("throttled_usec", 0L)) / 1000.0,
                gcCount,
                gcMs,
                sink & 1);
    }
}
