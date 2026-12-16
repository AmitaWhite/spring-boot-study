package com.example.demo.notes.sieve.work;

import java.util.Arrays;
import java.util.SplittableRandom;

/**
 * Zipf 분포 표본기: 순위 r(1..n)이 뽑힐 확률 ∝ 1 / r^s.
 *
 * 누적분포를 미리 계산해 두고, 균등 난수로 이진 탐색한다. seed 를 고정하면 매번 같은 순서가 나온다.
 * 순위와 키는 무작위로 짝짓는다(perm): 인기 키가 id 1, 2, 3 … 처럼 붙어 있지 않게.
 */
public final class Zipf {

    private final double[] cdf;
    private final int[] perm;
    private final SplittableRandom rnd;

    public Zipf(int n, double s, long seed) {
        this(n, s, seed, seed);
    }

    /** permSeed 가 같으면 "어느 키가 인기인가"가 같고, seed 는 뽑는 순서만 바꾼다(스레드마다 다른 줄). */
    public Zipf(int n, double s, long seed, long permSeed) {
        cdf = new double[n];
        double sum = 0;
        for (int r = 1; r <= n; r++) {
            sum += 1.0 / Math.pow(r, s);
            cdf[r - 1] = sum;
        }
        for (int i = 0; i < n; i++) {
            cdf[i] /= sum;
        }
        rnd = new SplittableRandom(seed);
        perm = new int[n];
        for (int i = 0; i < n; i++) {
            perm[i] = i;
        }
        SplittableRandom shuffle = new SplittableRandom(permSeed * 31 + 7);
        for (int i = n - 1; i > 0; i--) {
            int j = shuffle.nextInt(i + 1);
            int t = perm[i];
            perm[i] = perm[j];
            perm[j] = t;
        }
    }

    /** 순위(0부터). 0 이 가장 인기. */
    public int nextRank() {
        int i = Arrays.binarySearch(cdf, rnd.nextDouble());
        return i >= 0 ? i : Math.min(cdf.length - 1, -i - 1);
    }

    /** 키(0..n-1). 순위를 섞인 키로 바꾼다. */
    public int next() {
        return perm[nextRank()];
    }

    /** 순위 r(0부터)의 키. */
    public int keyOfRank(int r) {
        return perm[r];
    }

    /** 상위 k개 순위가 차지하는 확률(이론상 크기 k 캐시의 최선 적중률). */
    public double topShare(int k) {
        return k <= 0 ? 0 : cdf[Math.min(k, cdf.length) - 1];
    }
}
