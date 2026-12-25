package com.example.demo.notes.aop;

/** 애스펙트 · 인터셉터가 찍은 줄을 센다. 출력은 "    [timed] …" 처럼 들여 쓴다. */
public final class Hits {
    private static int count;

    private Hits() {
    }

    public static synchronized void line(String s) {
        count++;
        System.out.println("    " + s);
    }

    public static synchronized int reset() {
        int c = count;
        count = 0;
        return c;
    }
}
