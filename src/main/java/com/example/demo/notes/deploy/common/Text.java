package com.example.demo.notes.deploy.common;

import java.util.ArrayList;
import java.util.List;

/** 한글이 섞인 표를 터미널에서 줄 맞추기 (한글 · 전각 = 2칸) + 작은 통계. */
public final class Text {

    private Text() {}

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

    /** 왼쪽 정렬로 n칸 채우기. */
    public static String pad(String s, int n) {
        return s + " ".repeat(Math.max(0, n - width(s)));
    }

    /** 오른쪽 정렬로 n칸 채우기. */
    public static String rpad(String s, int n) {
        return " ".repeat(Math.max(0, n - width(s))) + s;
    }

    public static double median(List<Double> xs) {
        if (xs.isEmpty()) {
            return Double.NaN;
        }
        List<Double> s = new ArrayList<>(xs);
        s.sort(null);
        int n = s.size();
        return n % 2 == 1 ? s.get(n / 2) : (s.get(n / 2 - 1) + s.get(n / 2)) / 2;
    }

    public static double min(List<Double> xs) {
        return xs.stream().mapToDouble(Double::doubleValue).min().orElse(Double.NaN);
    }

    public static double max(List<Double> xs) {
        return xs.stream().mapToDouble(Double::doubleValue).max().orElse(Double.NaN);
    }

    /** "중앙값 (최소~최대)" — 소수 자릿수 d. */
    public static String mmm(List<Double> xs, int d) {
        String f = "%." + d + "f";
        return String.format(f + " (" + f + "~" + f + ")", median(xs), min(xs), max(xs));
    }
}
