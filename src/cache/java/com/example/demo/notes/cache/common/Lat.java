package com.example.demo.notes.cache.common;

import java.util.Arrays;
import java.util.concurrent.locks.LockSupport;

/**
 * 지연 시간 표본을 모으고 백분위수를 내는 작은 도구.
 *
 * 백분위수는 "가장 가까운 순위" 방식으로 구한다: 표본 n개를 줄 세운 뒤
 * p% 위치(올림)의 값을 고른다. p99 = 100개 중 99번째로 빠른 값.
 * 표본이 많지 않으니 전부 배열에 담아 정렬한다(근사 없음).
 */
public final class Lat {

    private long[] a = new long[1024];
    private int n;
    private long[] sorted;

    public synchronized void add(long nanos) {
        if (n == a.length) {
            a = Arrays.copyOf(a, n * 2);
        }
        a[n++] = nanos;
        sorted = null;
    }

    public synchronized int count() {
        return n;
    }

    private long[] sorted() {
        if (sorted == null) {
            sorted = Arrays.copyOf(a, n);
            Arrays.sort(sorted);
        }
        return sorted;
    }

    /** p 는 0~100. 가장 가까운 순위(nearest-rank). */
    public synchronized long pct(double p) {
        long[] s = sorted();
        if (s.length == 0) {
            return 0;
        }
        int idx = (int) Math.ceil(p / 100.0 * s.length) - 1;
        return s[Math.max(0, Math.min(s.length - 1, idx))];
    }

    public synchronized long max() {
        long[] s = sorted();
        return s.length == 0 ? 0 : s[s.length - 1];
    }

    public synchronized double mean() {
        long sum = 0;
        for (int i = 0; i < n; i++) {
            sum += a[i];
        }
        return n == 0 ? 0 : (double) sum / n;
    }

    /** limit 나노초 이상인 표본의 비율(0~1). */
    public synchronized double fractionAtLeast(long limit) {
        int c = 0;
        for (int i = 0; i < n; i++) {
            if (a[i] >= limit) {
                c++;
            }
        }
        return n == 0 ? 0 : (double) c / n;
    }

    /** lo 이상 hi 미만(나노초)인 표본의 비율(0~1). */
    public synchronized double fractionBetween(long lo, long hi) {
        int c = 0;
        for (int i = 0; i < n; i++) {
            if (a[i] >= lo && a[i] < hi) {
                c++;
            }
        }
        return n == 0 ? 0 : (double) c / n;
    }

    /** 나노초 → 사람이 읽는 ms 문자열 (자릿수는 크기에 맞춰). */
    public static String ms(double nanos) {
        double m = nanos / 1e6;
        if (m >= 100) {
            return String.format("%,.0fms", m);
        }
        if (m >= 10) {
            return String.format("%.1fms", m);
        }
        return String.format("%.2fms", m);
    }

    /** 표 한 줄: 이름 · 개수 · 평균 · p50 · p90 · p99 · p99.9 · 최대. */
    public String row(String name) {
        return pad(name, 10)
                + String.format(
                        "%6d %8s %8s %8s %8s %8s %8s",
                        count(), ms(mean()), ms(pct(50)), ms(pct(90)), ms(pct(99)), ms(pct(99.9)), ms(max()));
    }

    public static String header() {
        return pad("", 10)
                + lpad("개수", 6)
                + lpad("평균", 9)
                + lpad("p50", 9)
                + lpad("p90", 9)
                + lpad("p99", 9)
                + lpad("p99.9", 9)
                + lpad("최대", 9);
    }

    /** 화면 폭: 한글은 두 칸. */
    public static int width(String s) {
        int w = 0;
        for (char ch : s.toCharArray()) {
            w += ch >= 0x1100 && (ch <= 0x115F || (ch >= 0xAC00 && ch <= 0xD7A3)) ? 2 : 1;
        }
        return w;
    }

    /** 왼쪽 정렬(오른쪽을 공백으로 채움). */
    public static String pad(String s, int w) {
        return s + " ".repeat(Math.max(0, w - width(s)));
    }

    /** 오른쪽 정렬(왼쪽을 공백으로 채움). */
    public static String lpad(String s, int w) {
        return " ".repeat(Math.max(0, w - width(s))) + s;
    }

    /** CPU 를 쓰며 정확히 기다리기(수 마이크로초 오차). 짧은 서비스 시간 흉내용. */
    public static void spin(long nanos) {
        long end = System.nanoTime() + nanos;
        while (System.nanoTime() < end) {
            Thread.onSpinWait();
        }
    }

    /**
     * 절대 시각 deadline(nanoTime)까지 기다리기: 멀면 재우고, 가까우면 돈다.
     * macOS 는 잠든 스레드를 수 ms 늦게 깨울 때가 있어서(이 랩에서 약 5.5ms), 넉넉히 일찍 깨운다.
     */
    public static void until(long deadline) {
        while (true) {
            long left = deadline - System.nanoTime();
            if (left <= 0) {
                return;
            }
            if (left > 12_000_000) {
                LockSupport.parkNanos(left - 10_000_000); // 10ms 일찍 깨서 나머지는 돈다 (맥에서 5ms 넘게 늦게 깬 적이 있다)
            } else {
                Thread.onSpinWait();
            }
        }
    }

    /** CPU 를 쓰지 않고 재우기. macOS 에서는 수십 µs~1ms 늦게 깰 수 있다. */
    public static void sleep(long nanos) {
        long end = System.nanoTime() + nanos;
        long left;
        while ((left = end - System.nanoTime()) > 0) {
            LockSupport.parkNanos(left);
        }
    }

    public Lat() {
        this(0);
    }

    public Lat(int capacity) {
        if (capacity > 0) {
            a = new long[capacity];
        }
    }
}
