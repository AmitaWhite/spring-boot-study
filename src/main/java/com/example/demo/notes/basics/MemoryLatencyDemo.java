package com.example.demo.notes.basics;

import java.util.Random;

/**
 * 메모리 계층 실측 — 배열 크기를 키워 가며 "한 번 읽는 데 몇 ns 걸리나"를 잰다.
 *
 * 배열 안에 "다음에 읽을 칸 번호"를 무작위 순서로 적어 두고 그걸 따라간다(pointer chasing).
 * 다음 주소를 알려면 지금 값을 읽어야 하므로 CPU 가 미리 읽어 오기(prefetch)로 속일 수 없다.
 * 배열이 L1 · L2 · L3 캐시에 다 들어가는 동안은 빠르고, 넘치는 순간 계단처럼 느려진다.
 *
 *   ./gradlew -q runMain -Pmain=com.example.demo.notes.basics.MemoryLatencyDemo
 */
public class MemoryLatencyDemo {

    public static void main(String[] args) {
        long[] sizesKb = { 16, 32, 128, 256, 1024, 4096, 8192, 32768, 131072 };
        System.out.printf("%10s %12s %14s%n", "배열 크기", "무작위(ns)", "순서대로(ns)");
        for (long kb : sizesKb) {
            int n = (int) (kb * 1024 / 4);           // int 4바이트
            int[] next = randomCycle(n);
            int[] seq = new int[n];
            for (int i = 0; i < n; i++) {
                seq[i] = (i + 1) % n;                // 바로 옆 칸으로
            }
            chase(next, 5_000_000);                  // 워밍업 (JIT 컴파일 + 캐시 채우기)
            chase(seq, 5_000_000);
            double random = measure(next);
            double sequential = measure(seq);
            System.out.printf("%8s %14.2f %16.2f%n", label(kb), random, sequential);
        }
    }

    static double measure(int[] next) {
        int steps = 20_000_000;
        long t0 = System.nanoTime();
        int sink = chase(next, steps);
        long t1 = System.nanoTime();
        if (sink == -1) {
            System.out.println();                    // 결과를 쓰는 척해서 JIT 가 루프를 지우지 못하게
        }
        return (double) (t1 - t0) / steps;
    }

    static int chase(int[] next, int steps) {
        int p = 0;
        for (int i = 0; i < steps; i++) {
            p = next[p];
        }
        return p;
    }

    /** 0 → ... → 0 으로 모든 칸을 한 번씩 도는 무작위 순환 (Sattolo 알고리즘). */
    static int[] randomCycle(int n) {
        int[] order = new int[n];
        for (int i = 0; i < n; i++) {
            order[i] = i;
        }
        Random r = new Random(42);
        for (int i = n - 1; i > 0; i--) {
            int j = r.nextInt(i);
            int t = order[i];
            order[i] = order[j];
            order[j] = t;
        }
        int[] next = new int[n];
        for (int i = 0; i < n; i++) {
            next[order[i]] = order[(i + 1) % n];
        }
        return next;
    }

    static String label(long kb) {
        return kb >= 1024 ? (kb / 1024) + " MB" : kb + " KB";
    }
}
