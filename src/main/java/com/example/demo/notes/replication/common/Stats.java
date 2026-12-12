package com.example.demo.notes.replication.common;

import java.util.Arrays;

/** 백분위수와 Wilson 95% 구간. */
public final class Stats {

    private Stats() {
    }

    /** 정렬된 배열의 p 백분위수 (가장 가까운 순위). */
    public static double pct(double[] sorted, double p) {
        if (sorted.length == 0) {
            return Double.NaN;
        }
        int i = (int) Math.ceil(p / 100.0 * sorted.length) - 1;
        return sorted[Math.max(0, Math.min(sorted.length - 1, i))];
    }

    public static double[] sorted(double[] xs) {
        double[] s = xs.clone();
        Arrays.sort(s);
        return s;
    }

    /** Wilson 95% 구간 [하한, 상한] (비율, 0~1). */
    public static double[] wilson(int k, int n) {
        if (n == 0) {
            return new double[] { 0, 1 };
        }
        double z = 1.96;
        double p = (double) k / n;
        double d = 1 + z * z / n;
        double c = (p + z * z / (2.0 * n)) / d;
        double h = z * Math.sqrt(p * (1 - p) / n + z * z / (4.0 * n * n)) / d;
        return new double[] { Math.max(0, c - h), Math.min(1, c + h) };
    }

    /** "12/2000 (0.6%, 0.3~1.0%)" 꼴. */
    public static String ratio(int k, int n) {
        double[] w = wilson(k, n);
        return String.format("%d/%d (%s, %s~%s)", k, n, pc(100.0 * k / n), pc(100 * w[0]), pc(100 * w[1]));
    }

    static String pc(double v) {
        return v >= 10 ? String.format("%.0f%%", v) : String.format("%.1f%%", v);
    }
}
