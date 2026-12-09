package com.example.demo.notes.resilience.lab;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 지연 시간(latency)을 모아서 p50 · p99 · max 를 낸다.
 *
 * p50 = 절반의 요청이 이 시간 안에 끝났다 (중앙값)
 * p99 = 100개 중 99개가 이 시간 안에 끝났다 (나머지 1개가 "꼬리")
 */
public final class Stats {

    private final List<Long> nanos = new ArrayList<>();
    private int ok;
    private int fail;

    public synchronized void ok(long elapsedNanos) {
        ok++;
        nanos.add(elapsedNanos);
    }

    public synchronized void fail(long elapsedNanos) {
        fail++;
        nanos.add(elapsedNanos);
    }

    public synchronized int ok() {
        return ok;
    }

    public synchronized int fail() {
        return fail;
    }

    public synchronized int total() {
        return ok + fail;
    }

    /** q = 0.5 이면 p50. 단위 ms. */
    public synchronized double pct(double q) {
        if (nanos.isEmpty()) {
            return 0;
        }
        List<Long> s = new ArrayList<>(nanos);
        Collections.sort(s);
        int i = (int) Math.ceil(q * s.size()) - 1;
        return s.get(Math.max(0, Math.min(i, s.size() - 1))) / 1e6;
    }

    public synchronized double max() {
        return nanos.isEmpty() ? 0 : Collections.max(nanos) / 1e6;
    }

    public synchronized double avg() {
        return nanos.stream().mapToLong(Long::longValue).average().orElse(0) / 1e6;
    }

    /** 한글은 화면에서 2칸을 차지하므로 그만큼 덜 채운다 */
    public static String pad(String s, int width) {
        int w = 0;
        for (char c : s.toCharArray()) {
            w += (c >= 0xAC00 && c <= 0xD7A3) || (c >= 0x3130 && c <= 0x318F) ? 2 : 1;
        }
        return s + " ".repeat(Math.max(0, width - w));
    }

    /** 1.23 → "1.2ms", 1234 → "1234ms" 처럼 자릿수를 맞춘다. */
    public static String ms(double v) {
        if (v < 10) {
            return String.format("%.2fms", v);
        }
        if (v < 100) {
            return String.format("%.1fms", v);
        }
        return String.format("%.0fms", v);
    }
}
