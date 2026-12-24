package com.example.demo.notes.prof;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 3절 — CPU를 쓰느라 느린 배치.
 * 주문 줄 20만 개를 검사하고 보고서 한 줄씩 만든다.
 * 느린 판: 줄마다 String.matches(정규식) · String.format.
 * 고친 판: 정규식을 한 번만 컴파일, StringBuilder로 직접 붙이기.
 * 반쪽 고침 둘(정규식만 · format만)로 프로파일의 비율이 실제 개선 폭과 맞는지 본다.
 */
class CpuBatch {

    static final String REGEX = "ORD-\\d{6},\\d{1,7},[A-Z]{3}";
    static final Pattern COMPILED = Pattern.compile(REGEX);
    static final int ROWS = 200_000;
    static final int ROUNDS = 5;   // 같은 일을 다섯 라운드 (JIT이 자리 잡은 뒤를 보려고)

    static List<String> lines() {
        List<String> l = new ArrayList<>(ROWS);
        for (int i = 0; i < ROWS; i++) {
            String city = (i % 97 == 0) ? "seoul" : "SEL";   // 97줄에 한 줄은 틀린 줄
            l.add("ORD-%06d,%d,%s".formatted(i, (i * 7919) % 1_000_000, city));
        }
        return l;
    }

    static long slow(List<String> lines) {
        long h = 0;
        for (String line : lines) {
            if (!line.matches(REGEX)) continue;             // 부를 때마다 Pattern.compile
            String[] f = line.split(",");
            String out = String.format("%s|%,d원|%s", f[0], Long.parseLong(f[1]), f[2]);
            h = h * 31 + out.hashCode();
        }
        return h;
    }

    /** 반쪽 고침 ①: 정규식만 한 번 컴파일. format은 그대로. */
    static long fixRegex(List<String> lines) {
        long h = 0;
        for (String line : lines) {
            if (!COMPILED.matcher(line).matches()) continue;
            String[] f = line.split(",");
            String out = String.format("%s|%,d원|%s", f[0], Long.parseLong(f[1]), f[2]);
            h = h * 31 + out.hashCode();
        }
        return h;
    }

    /** 반쪽 고침 ②: format만 직접 붙이기로. 정규식은 그대로(줄마다 컴파일). */
    static long fixFormat(List<String> lines) {
        long h = 0;
        StringBuilder sb = new StringBuilder(48);
        for (String line : lines) {
            if (!line.matches(REGEX)) continue;
            int a = line.indexOf(','), b = line.indexOf(',', a + 1);
            long amount = Long.parseLong(line, a + 1, b, 10);
            sb.setLength(0);
            sb.append(line, 0, a).append('|');
            appendGrouped(sb, amount);
            sb.append("원|").append(line, b + 1, line.length());
            h = h * 31 + sb.toString().hashCode();
        }
        return h;
    }

    static long fast(List<String> lines) {
        long h = 0;
        StringBuilder sb = new StringBuilder(48);
        for (String line : lines) {
            if (!COMPILED.matcher(line).matches()) continue;
            int a = line.indexOf(','), b = line.indexOf(',', a + 1);
            long amount = Long.parseLong(line, a + 1, b, 10);
            sb.setLength(0);
            sb.append(line, 0, a).append('|');
            appendGrouped(sb, amount);
            sb.append("원|").append(line, b + 1, line.length());
            h = h * 31 + sb.toString().hashCode();
        }
        return h;
    }

    /** 1234567 → "1,234,567" (String.format("%,d")와 같은 결과) */
    static void appendGrouped(StringBuilder sb, long v) {
        String s = Long.toString(v);
        int first = s.length() % 3 == 0 ? 3 : s.length() % 3;
        sb.append(s, 0, first);
        for (int i = first; i < s.length(); i += 3) sb.append(',').append(s, i, i + 3);
    }

    static void run(String variant) {
        List<String> lines = lines();
        int rounds = Recorder.rounds(ROUNDS, 3, 7);   // 프로파일할 땐 3라운드 예열 뒤 7라운드만 기록
        System.out.printf("## 3절 · 주문 줄 %,d개 검사 + 보고서 한 줄씩, %d라운드%n", ROWS, rounds);
        ProfLab.header();
        for (int round = 1; round <= rounds; round++) {
            Recorder.round(round, 3);
            if (!variant.equals("fast")) ProfLab.row("느린 판 " + round, ProfLab.measure(() -> slow(lines)));
            if (variant.equals("both")) {
                ProfLab.row("정규식만 " + round, ProfLab.measure(() -> fixRegex(lines)));
                ProfLab.row("format만 " + round, ProfLab.measure(() -> fixFormat(lines)));
            }
            if (!variant.equals("slow")) ProfLab.row("고친 판 " + round, ProfLab.measure(() -> fast(lines)));
        }
        Recorder.stop();
    }
}
