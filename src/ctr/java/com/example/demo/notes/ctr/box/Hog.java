package com.example.demo.notes.ctr.box;

import com.example.demo.notes.ctr.common.Cg;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.locks.LockSupport;

/**
 * 메모리를 일부러 쓰는 작은 프로그램 (4 · 5절). 진행 상황을 한 줄씩 찍는다(stdout, 바로 flush).
 * <ul>
 * <li>direct — ByteBuffer.allocateDirect(1MB)를 계속 붙잡는다. 힙 밖(direct buffer) 메모리.</li>
 * <li>threads N — 잠든 스레드 N개를 만든다. 스레드마다 스택을 예약하지만 실제로 쓰는 양은 작다.</li>
 * <li>idle — 아무것도 안 하고 2초 뒤 memory.current · RSS 를 찍는다(-Xms · AlwaysPreTouch 비교).</li>
 * </ul>
 */
public final class Hog {

    public static void main(String[] args) throws Exception {
        switch (args[0]) {
            case "direct" -> direct();
            case "threads" -> threads(Integer.parseInt(args[1]));
            case "idle" -> idle();
            default -> throw new IllegalArgumentException(args[0]);
        }
    }

    private static void say(String s) {
        System.out.println(s);
        System.out.flush();
    }

    private static void direct() {
        List<ByteBuffer> held = new ArrayList<>();
        say("START cur=" + Cg.memMb() + " rss=" + Cg.rssMb());
        while (true) {
            try {
                held.add(ByteBuffer.allocateDirect(1 << 20));
            } catch (OutOfMemoryError e) {
                say("JAVA_OOM held=" + held.size() + " cur=" + Cg.memMb() + " msg=" + e.getMessage());
                System.exit(1);
            }
            if (held.size() % 16 == 0) {
                say("HELD mb=" + held.size() + " cur=" + Cg.memMb() + " rss=" + Cg.rssMb() + " heapUsedMb="
                        + ((Runtime.getRuntime().totalMemory()
                                        - Runtime.getRuntime().freeMemory())
                                >> 20));
            }
        }
    }

    private static void threads(int n) throws InterruptedException {
        long before = Cg.num("memory.current");
        long rss0 = Cg.rssMb();
        List<Thread> ts = new ArrayList<>();
        for (int k = 0; k < n; k++) {
            Thread t = new Thread(() -> LockSupport.park());
            t.setDaemon(true);
            t.start();
            ts.add(t);
        }
        Thread.sleep(1000);
        long after = Cg.num("memory.current");
        say("THREADS n=" + n + " curBeforeMb=" + (before >> 20) + " curAfterMb=" + (after >> 20) + " perThreadKb="
                + ((after - before) / n >> 10) + " rss=" + rss0 + "->" + Cg.rssMb());
    }

    private static void idle() throws InterruptedException {
        Thread.sleep(2000);
        var rt = Runtime.getRuntime();
        say("IDLE cur=" + Cg.memMb() + " rss=" + Cg.rssMb() + " anonMb="
                + (Cg.kv("memory.stat").getOrDefault("anon", 0L) >> 20) + " heapCommittedMb=" + (rt.totalMemory() >> 20)
                + " heapMaxMb=" + (rt.maxMemory() >> 20));
    }
}
