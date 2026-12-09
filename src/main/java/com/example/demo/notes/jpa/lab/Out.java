package com.example.demo.notes.jpa.lab;

import java.util.List;

/**
 * 출력 도우미. 문서 코드 블록에 그대로 붙이려고 한 줄을 80칸 이내로 맞춘다 (한글은 2칸).
 */
final class Out {

    private Out() {
    }

    static void title(String t) {
        System.out.println();
        System.out.println("== " + t);
    }

    static void line(String s) {
        System.out.println(("  " + s).stripTrailing());
    }

    static void blank() {
        System.out.println();
    }

    /** 한글은 터미널에서 두 칸을 차지하므로 printf("%-20s") 로는 줄이 안 맞는다. */
    static int width(String s) {
        int w = 0;
        for (char c : s.toCharArray()) {
            w += (c >= 0x1100 && c <= 0x115F) || (c >= 0xAC00 && c <= 0xD7A3) || (c >= 0x3130 && c <= 0x318F)
                    ? 2 : 1;
        }
        return w;
    }

    static String pad(String s, int n) {
        return s + " ".repeat(Math.max(1, n - width(s)));
    }

    static String lpad(Object o, int n) {
        String s = String.valueOf(o);
        return " ".repeat(Math.max(1, n - width(s))) + s;
    }

    /** 10ms 미만은 소수 한 자리, 그 이상은 정수. */
    static String ms(double ms) {
        return ms < 10 ? String.format("%.1f", ms) : String.valueOf(Math.round(ms));
    }

    /** 공백을 한 칸으로 줄이고, 폭을 넘으면 앞부분만 남기고 … 를 붙인다. */
    static String shortSql(String sql, int max) {
        String s = sql.replaceAll("\\s+", " ").strip();
        if (width(s) <= max) {
            return s;
        }
        StringBuilder b = new StringBuilder();
        int w = 0;
        for (char c : s.toCharArray()) {
            int cw = width(String.valueOf(c));
            if (w + cw > max - 1) {
                break;
            }
            b.append(c);
            w += cw;
        }
        return b.append('…').toString();
    }

    /** 실행된 SQL 을 번호 붙여 찍는다. 많으면 앞 몇 개와 개수만. */
    static void sqls(List<String> sqls, int limit) {
        for (int i = 0; i < Math.min(limit, sqls.size()); i++) {
            System.out.println("      " + (i + 1) + ". " + shortSql(sqls.get(i), 68));
        }
        if (sqls.size() > limit) {
            System.out.println("      … 외 " + (sqls.size() - limit) + "개");
        }
    }

    /** 메시지를 64칸 단위로 끊어 들여 쓴다 (문서 코드 블록 폭 80칸에 맞추려고). */
    static void wrap(String text) {
        String rest = text == null ? "" : text.replaceAll("\\s+", " ").strip();
        while (!rest.isEmpty()) {
            int cut = Math.min(64, rest.length());
            if (cut < rest.length()) {
                int space = rest.lastIndexOf(' ', cut);
                if (space > 20) {
                    cut = space;
                }
            }
            System.out.println("        " + rest.substring(0, cut).strip());
            rest = rest.substring(cut).strip();
        }
    }

    static String firstLine(String s) {
        if (s == null) {
            return "";
        }
        return s.lines().findFirst().orElse("");
    }
}
