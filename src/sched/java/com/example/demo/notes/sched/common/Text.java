package com.example.demo.notes.sched.common;

import java.util.List;
import java.util.stream.Collectors;

/** 출력용 칸 맞추기(한글 폭 2칸). */
public final class Text {

    private Text() {}

    public static int width(String s) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            n += (c >= 0x1100
                            && (c <= 0x115F
                                    || (c >= 0x2E80 && c <= 0xA4CF)
                                    || (c >= 0xAC00 && c <= 0xD7A3)
                                    || (c >= 0xF900 && c <= 0xFAFF)
                                    || (c >= 0xFF00 && c <= 0xFF60)))
                    ? 2
                    : 1;
        }
        return n;
    }

    public static String pad(String s, int w) {
        StringBuilder b = new StringBuilder(s);
        for (int i = width(s); i < w; i++) {
            b.append(' ');
        }
        return b.toString();
    }

    public static String lpad(String s, int w) {
        StringBuilder b = new StringBuilder();
        for (int i = width(s); i < w; i++) {
            b.append(' ');
        }
        return b.append(s).toString();
    }

    public static String join(List<?> xs) {
        return xs.stream().map(String::valueOf).collect(Collectors.joining(" · "));
    }

    /** 사건 한 줄: "  5003ms  scheduling-1      B  2회  실행" */
    public static String ev(Proc.Ev e, boolean withServer) {
        return lpad(e.ms() + "ms", 9) + "  " + pad(e.thread().replace("SpringApplicationShutdownHook", "셧다운 훅"), 20)
                + (withServer ? pad(e.server(), 3) : "") + pad(e.job(), 8) + lpad(e.round() + "회", 4) + "  " + e.what();
    }
}
