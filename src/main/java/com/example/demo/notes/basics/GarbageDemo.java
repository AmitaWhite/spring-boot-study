package com.example.demo.notes.basics;

import java.util.ArrayList;
import java.util.List;

/**
 * 금방 버려지는 객체를 잔뜩 만들면 GC 가 어떻게 치우는지 로그로 본다.
 *
 *   ./gradlew -q runMain -Pmain=com.example.demo.notes.basics.GarbageDemo -Pjvm='-Xmx64m -Xlog:gc::uptime'
 *
 * 2천만 개의 문자열을 만들지만 계속 들고 있는 건 1만 개 중 1개뿐이다.
 * 인자로 leak 을 주면 전부 들고 있는다 → 힙이 모자라 OutOfMemoryError.
 *
 *   ./gradlew -q runMain -Pmain=com.example.demo.notes.basics.GarbageDemo -Pjvm='-Xmx64m -Xlog:gc::uptime' -Pargs=leak
 */
public class GarbageDemo {

    public static void main(String[] args) {
        int keepEvery = args.length > 0 && args[0].equals("leak") ? 1 : 10_000;
        List<String> kept = new ArrayList<>();
        long t0 = System.nanoTime();
        for (int i = 0; i < 20_000_000; i++) {
            String s = "order-" + i;               // 매번 새 String 객체 (약 40~50바이트)
            if (i % keepEvery == 0) {
                kept.add(s);                       // 기본: 1만 개 중 1개만 살려 둔다
            }
        }
        long ms = (System.nanoTime() - t0) / 1_000_000;
        System.out.printf("만든 문자열 20,000,000개, 살려 둔 것 %,d개, %,d ms%n", kept.size(), ms);
    }
}
