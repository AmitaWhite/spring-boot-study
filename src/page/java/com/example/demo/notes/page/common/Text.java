package com.example.demo.notes.page.common;

/** 표 출력용: 한글은 두 칸으로 세어 칸을 맞춘다. */
public final class Text {

    private Text() {}

    public static int width(String s) {
        int w = 0;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            w += (ch >= 0x1100
                            && (ch <= 0x115F
                                    || (ch >= 0x2E80 && ch <= 0xA4CF)
                                    || (ch >= 0xAC00 && ch <= 0xD7A3)
                                    || (ch >= 0xF900 && ch <= 0xFAFF)
                                    || (ch >= 0xFF00 && ch <= 0xFF60)))
                    ? 2
                    : 1;
        }
        return w;
    }

    /** 왼쪽 정렬 */
    public static String l(Object o, int w) {
        String s = String.valueOf(o);
        return s + " ".repeat(Math.max(0, w - width(s)));
    }

    /** 오른쪽 정렬 */
    public static String r(Object o, int w) {
        String s = String.valueOf(o);
        return " ".repeat(Math.max(0, w - width(s))) + s;
    }

    /** 긴 줄을 width 칸 안에서 띄어쓰기 자리로 나눠 여러 줄로. 이어지는 줄은 indent 로 들여 쓴다. */
    public static String wrap(String s, int width, String indent) {
        StringBuilder out = new StringBuilder();
        StringBuilder line = new StringBuilder();
        for (String word : s.split(" ")) {
            if (!line.isEmpty() && width(line + " " + word) > width) {
                out.append(line).append('\n').append(indent);
                line.setLength(0);
            }
            line.append(line.isEmpty() ? "" : " ").append(word);
        }
        return out.append(line).toString();
    }

    /** 예외의 가장 안쪽 원인 한 줄 */
    public static String root(Throwable t) {
        Throwable r = t;
        while (r.getCause() != null && r.getCause() != r) {
            r = r.getCause();
        }
        String m = String.valueOf(r.getMessage()).split("\n")[0];
        return r.getClass().getSimpleName() + ": " + m;
    }
}
