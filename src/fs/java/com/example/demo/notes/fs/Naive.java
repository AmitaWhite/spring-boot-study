package com.example.demo.notes.fs;

/**
 * 1절 — JMH 없이 System.nanoTime() 으로 잰다. 결과를 쓰지 않는 계산은 JIT가 지울 수 있다.
 *   ./gradlew -q fsLab -Pmain=Naive
 */
public final class Naive {

    static double sink;

    public static void main(String[] args) {
        int n = 10_000_000;
        for (int round = 1; round <= 5; round++) {
            long t = System.nanoTime();
            for (int i = 0; i < n; i++) {
                Math.sqrt(i + 1.0);                    // 결과를 버린다
            }
            double dropped = (System.nanoTime() - t) / (double) n;

            t = System.nanoTime();
            double acc = 0;
            for (int i = 0; i < n; i++) {
                acc += Math.sqrt(i + 1.0);             // 결과를 쓴다
            }
            sink = acc;
            double used = (System.nanoTime() - t) / (double) n;
            System.out.printf("라운드 %d: 결과를 버리면 %.2f ns · 결과를 쓰면 %.2f ns (sqrt 한 번)%n", round, dropped, used);
        }
    }

    private Naive() {}
}
