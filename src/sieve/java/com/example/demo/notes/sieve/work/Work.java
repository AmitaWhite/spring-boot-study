package com.example.demo.notes.sieve.work;

import java.util.SplittableRandom;

/**
 * 요청 줄(키 배열) 만들기. 같은 seed 면 매번 같은 줄이 나온다.
 * 모든 정책이 같은 줄을 받는다.
 */
public final class Work {

    private Work() {
    }

    /** Zipf(s) 키 n 개(0..n-1)에서 reqs 번. */
    public static int[] zipf(int n, double s, int reqs, long seed) {
        Zipf z = new Zipf(n, s, seed);
        int[] st = new int[reqs];
        for (int i = 0; i < reqs; i++) {
            st[i] = z.next();
        }
        return st;
    }

    /** 인기 순서(permSeed)는 같고 뽑는 순서(seed)만 다른 Zipf 줄. 여러 스레드가 같은 인기 키를 나눠 부를 때. */
    public static int[] zipf(int n, double s, int reqs, long seed, long permSeed) {
        Zipf z = new Zipf(n, s, seed, permSeed);
        int[] st = new int[reqs];
        for (int i = 0; i < reqs; i++) {
            st[i] = z.next();
        }
        return st;
    }

    /**
     * 웹 캐시처럼 새 키가 계속 생기는 줄: 요청의 frac 비율은 처음 보는 키(한 번만 쓰이고 다시 안 옴),
     * 나머지는 Zipf(s). 새 키는 n, n+1, … 로 붙인다. freshMark[i] = true 면 새 키 요청.
     */
    public static int[] oneHit(int n, double s, int reqs, double frac, long seed, boolean[] freshMark) {
        Zipf z = new Zipf(n, s, seed);
        SplittableRandom r = new SplittableRandom(seed * 17 + 3);
        int[] st = new int[reqs];
        int fresh = n;
        for (int i = 0; i < reqs; i++) {
            if (r.nextDouble() < frac) {
                st[i] = fresh++;
                freshMark[i] = true;
            } else {
                st[i] = z.next();
            }
        }
        return st;
    }

    /**
     * 한 번 훑기(scan): Zipf 요청 every 번마다, 처음 보는 키 len 개를 차례로 한 번씩 읽는다.
     * scanMark[i] = true 면 i 번째 요청이 훑기 요청이다(적중률을 셀 때 빼려고).
     */
    public static int[] scan(int n, double s, int reqs, int every, int len, long seed, boolean[] scanMark) {
        return scan(n, s, reqs, every, len, seed, scanMark, false);
    }

    /** old = true 면 처음 보는 키 대신 기존 키 0, 1, 2 … 를 이어서 차례로 읽는다(인기 키도 섞인다). */
    public static int[] scan(int n, double s, int reqs, int every, int len, long seed, boolean[] scanMark,
            boolean old) {
        Zipf z = new Zipf(n, s, seed);
        int[] st = new int[reqs];
        int fresh = n;
        int cursor = 0;
        int sinceScan = 0;
        int i = 0;
        while (i < reqs) {
            if (sinceScan == every) {
                for (int j = 0; j < len && i < reqs; j++, i++) {
                    if (old) {
                        st[i] = cursor;
                        cursor = (cursor + 1) % n;
                    } else {
                        st[i] = fresh++;
                    }
                    scanMark[i] = true;
                }
                sinceScan = 0;
                continue;
            }
            st[i++] = z.next();
            sinceScan++;
        }
        return st;
    }

    /**
     * 되풀이 고리(loop): 요청의 frac 비율은 키 loopLen 개를 0, 1, 2, … 순서로 끝없이 돈다(블록 캐시의 반복 읽기 흉내).
     * 나머지는 Zipf(s). 고리 키는 n 부터. loopMark[i] = true 면 고리 요청.
     */
    public static int[] loop(int n, double s, int reqs, int loopLen, double frac, long seed, boolean[] loopMark) {
        return loop(n, s, reqs, loopLen, frac, seed, loopMark, 0);
    }

    /** start 번째 요청 전까지는 Zipf 만, 그 뒤부터 고리를 섞는다(캐시가 찬 뒤 시작하는 고리). */
    public static int[] loop(int n, double s, int reqs, int loopLen, double frac, long seed, boolean[] loopMark,
            int start) {
        Zipf z = new Zipf(n, s, seed);
        SplittableRandom r = new SplittableRandom(seed * 13 + 5);
        int[] st = new int[reqs];
        int p = 0;
        for (int i = 0; i < reqs; i++) {
            if (r.nextDouble() < frac && i >= start) {
                st[i] = n + p;
                p = (p + 1) % loopLen;
                loopMark[i] = true;
            } else {
                st[i] = z.next();
            }
        }
        return st;
    }

    /** 인기 이동(논문 그림 10): 앞 절반은 키 0..n-1 의 Zipf, 뒤 절반은 겹치지 않는 키 n..2n-1 의 Zipf. */
    public static int[] shift(int n, double s, int reqs, long seed) {
        Zipf a = new Zipf(n, s, seed);
        Zipf b = new Zipf(n, s, seed + 1000);
        int[] st = new int[reqs];
        for (int i = 0; i < reqs; i++) {
            st[i] = i < reqs / 2 ? a.next() : n + b.next();
        }
        return st;
    }
}
