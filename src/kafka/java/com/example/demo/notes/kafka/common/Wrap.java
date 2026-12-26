package com.example.demo.notes.kafka.common;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

/**
 * 지휘자의 표준 출력을 화면 폭 80칸(한글 2칸)에 맞춰 접는다. 노트의 코드 칸에 그대로 옮기려는 것이다.
 * 긴 줄은 " · " · " | " · ", " 경계에서, 없으면 빈칸에서 접고, 이은 줄은 원래 들여쓰기 + 4칸으로 시작한다.
 */
public final class Wrap extends OutputStream {

    static final int WIDTH = 80;
    private final OutputStream out;
    private final ByteArrayOutputStream line = new ByteArrayOutputStream();

    private Wrap(OutputStream out) {
        this.out = out;
    }

    public static void install() {
        System.setOut(new PrintStream(new Wrap(System.out), true, StandardCharsets.UTF_8));
    }

    @Override
    public synchronized void write(int b) throws java.io.IOException {
        if (b == '\n') {
            String s = line.toString(StandardCharsets.UTF_8);
            line.reset();
            out.write((fold(s) + "\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
        } else {
            line.write(b);
        }
    }

    @Override
    public synchronized void flush() throws java.io.IOException {
        out.flush();
    }

    static String fold(String s) {
        if (width(s) <= WIDTH) {
            return s;
        }
        int lead = 0;
        while (lead < s.length() && s.charAt(lead) == ' ') {
            lead++;
        }
        String indent = " ".repeat(Math.min(lead + 4, 20));
        StringBuilder b = new StringBuilder();
        String rest = s;
        boolean first = true;
        while (width(rest) > WIDTH) {
            int cut = -1;
            for (String sep : new String[] {" · ", " | ", ", ", " "}) {
                int from = rest.length();
                while ((from = rest.lastIndexOf(sep, from - 1)) > indent.length()) {
                    if (width(rest.substring(0, from + sep.length() - 1)) <= WIDTH) {
                        cut = from + sep.length() - (sep.equals(" ") ? 1 : 1);
                        break;
                    }
                }
                if (cut > 0) {
                    break;
                }
            }
            if (cut <= 0) {
                cut = 0;
                while (cut < rest.length() && width(rest.substring(0, cut + 1)) <= WIDTH) {
                    cut++;
                }
            }
            b.append(first ? "" : "\n").append(rest.substring(0, cut).stripTrailing());
            rest = indent + rest.substring(cut).stripLeading();
            first = false;
        }
        return b.append("\n").append(rest).toString();
    }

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
}
