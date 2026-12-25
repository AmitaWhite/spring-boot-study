package com.example.demo.notes.replication.common;

/** 한글이 섞인 표를 터미널에서 줄 맞추기 (한글 · 전각 = 2칸). */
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
}
