package com.example.demo.notes.sieve.common;

import java.util.ArrayList;
import java.util.List;

/** 한글이 섞인 표를 터미널에서 줄 맞추기 (한글 = 2칸) + 작은 통계. 캐시 노트의 Text와 같다. */
public final class Text {

    private Text() {}

    /** 1.5 → "1.5", 20.0 → "20". */
    public static String num(double x) {
        return x == Math.rint(x) ? String.valueOf((long) x) : String.valueOf(x);
    }

    public static int width(String s) {
        int w = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            w += (c >= 0x1100
                            && (c <= 0x115F
                                    || (c >= 0x2E80 && c <= 0xA4CF)
                                    || (c >= 0xAC00 && c <= 0xD7A3)
                                    || (c >= 0xF900 && c <= 0xFAFF)
                                    || (c >= 0xFF00 && c <= 0xFF60)))
                    ? 2
                    : 1;
        }
        return w;
    }

    public static String pad(String s, int n) {
        return s + " ".repeat(Math.max(0, n - width(s)));
    }

    public static String rpad(String s, int n) {
        return " ".repeat(Math.max(0, n - width(s))) + s;
    }

    public static double median(List<Double> xs) {
        List<Double> s = new ArrayList<>(xs);
        s.sort(null);
        int n = s.size();
        return n == 0 ? Double.NaN : n % 2 == 1 ? s.get(n / 2) : (s.get(n / 2 - 1) + s.get(n / 2)) / 2;
    }

    public static double min(List<Double> xs) {
        return xs.stream().mapToDouble(Double::doubleValue).min().orElse(Double.NaN);
    }

    public static double max(List<Double> xs) {
        return xs.stream().mapToDouble(Double::doubleValue).max().orElse(Double.NaN);
    }
}
