package com.example.demo.notes.fs;

import java.lang.management.ManagementFactory;

/**
 * 4절 — 객체 하나가 힙에서 실제로 몇 바이트인지, 10만 개를 만들고 늘어난 할당 바이트로 잰다.
 * JOL 표(parseClass)는 마지막 @Contended 필드 뒤의 빈칸을 보여 주지 않는다.
 *   ./gradlew -q fsLab -Pmain=Size
 */
public final class Size {

    static Object[] keep = new Object[100_000];

    public static void main(String[] args) {
        var mx = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long me = Thread.currentThread().threadId();
        for (int round = 1; round <= 3; round++) {
            long b0 = mx.getThreadAllocatedBytes(me);
            for (int i = 0; i < keep.length; i++) keep[i] = new Fields.Stats();
            long b1 = mx.getThreadAllocatedBytes(me);
            for (int i = 0; i < keep.length; i++) keep[i] = new Fields.PaddedStats();
            long b2 = mx.getThreadAllocatedBytes(me);
            System.out.printf(
                    "라운드 %d: Stats %.1f 바이트, PaddedStats %.1f 바이트%n",
                    round, (b1 - b0) / (double) keep.length, (b2 - b1) / (double) keep.length);
        }
    }

    private Size() {}
}
