package com.example.demo.notes.legacy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.TimeZone;
import java.util.function.ToLongFunction;

/**
 * 골든 마스터를 만들고 견주는 명령 (runbook ③ ④).
 *   record          v0 으로 1만 건을 계산해 src/legacyTest/resources/golden/orders.txt 에 쓴다
 *   diff <판>       그 파일과 견줘 다른 건수와 처음 몇 건을 보여 준다
 *   seeds <판> <k>  씨앗 1..k 로 주문을 새로 만들어(기록 없이 v0 와 직접 비교) 그 판을 몇 씨앗이 잡나 (5절)
 *   tz              Clock.systemDefaultZone() 이음매가 원본 LocalDate.now() 와 갈리는 경우 (3-2절)
 */
public final class LegacyLab {

    static final long SEED = 20261224L;
    static final int N = 10_000;
    static final Path FILE = Path.of("src/legacyTest/resources/golden/orders.txt");

    public static void main(String[] args) throws IOException {
        String cmd = args.length > 0 ? args[0] : "diff";
        String impl = args.length > 1 ? args[1] : "v0";
        try {
            switch (cmd) {
                case "record" -> record();
                case "diff" -> diff(impl);
                case "tz" -> timeZone();
                case "seeds" -> seeds(impl, args.length > 2 ? Integer.parseInt(args[2]) : 50);
                default -> System.out.println("record | diff <판> | seeds <판> <씨앗 수> | tz");
            }
        } finally {
            Seams.reset();
        }
    }

    static void record() throws IOException {
        List<String> lines = new ArrayList<>(N);
        for (GoldenMaster.Case c : GoldenMaster.cases(SEED, N)) {
            lines.add(c.no() + " " + GoldenMaster.run(c, Refactors.get("v0")));
        }
        Files.createDirectories(FILE.getParent());
        Files.writeString(FILE, String.join("\n", lines) + "\n"); // 줄바꿈을 \n 으로 고정 (Windows에서 기록해도 같은 파일)
        System.out.printf("기록: %,d건 → %s (%,d바이트)%n", N, FILE, Files.size(FILE));
    }

    static void diff(String name) throws IOException {
        List<String> master = Files.readAllLines(FILE);
        if (master.size() != N) throw new IllegalStateException("기록은 " + master.size() + "줄, N은 " + N + " — 다시 기록하라");
        ToLongFunction<Order> impl = Refactors.get(name);
        int differ = 0, negative = 0;
        java.util.TreeMap<Long, Integer> gaps = new java.util.TreeMap<>();
        List<String> shown = new ArrayList<>();
        List<GoldenMaster.Case> cases = GoldenMaster.cases(SEED, N);
        for (int i = 0; i < N; i++) {
            long expected = Long.parseLong(master.get(i).split(" ")[1]);
            long actual = GoldenMaster.run(cases.get(i), impl);
            if (expected != actual) {
                differ++;
                if (expected < 0) negative++;
                gaps.merge(actual - expected, 1, Integer::sum);
                if (shown.size() < 3) {
                    shown.add(String.format("  %s → %,d / %,d", cases.get(i).describe(), expected, actual));
                }
            }
        }
        System.out.printf(
                "%s (%s)%n  %,d건 중 %,d건 다름 · 그중 기록이 음수 %,d건%n", name, Refactors.ABOUT.get(name), N, differ, negative);
        if (gaps.size() > 3) {
            System.out.printf("  차이(지금 − 기록) %,d가지: %+,d원 ~ %+,d원%n", gaps.size(), gaps.firstKey(), gaps.lastKey());
        } else if (!gaps.isEmpty()) {
            StringBuilder sb = new StringBuilder("  차이(지금 − 기록)별 건수:");
            gaps.forEach((gap, n) -> sb.append(String.format(" %+,d원 %,d건 ·", gap, n)));
            System.out.println(sb.substring(0, sb.length() - 2));
        }
        if (!shown.isEmpty()) System.out.println("  처음 몇 건 — 주문 → 기록 / 지금");
        shown.forEach(System.out::println);
    }

    /**
     * 앱이 UTC로 뜬 뒤 누군가 기본 시간대를 서울로 바꿨다고 치자.
     * 원본(LocalDate.now)은 부를 때의 기본 시간대를, Clock.systemDefaultZone()은 만들 때의 시간대를 쓴다.
     */
    static void timeZone() {
        TimeZone before = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
            Clock clockSeam = Clock.systemDefaultZone(); // 클래스가 올라올 때 만든 이음매
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Seoul"));
            Instant moment =
                    ZonedDateTime.parse("2026-12-26T00:30+09:00[Asia/Seoul]").toInstant();
            LocalDate original = LocalDate.ofInstant(moment, ZoneId.systemDefault());
            LocalDate seam = LocalDate.ofInstant(moment, clockSeam.getZone());
            System.out.printf("기본 시간대 %s · Clock 이음매의 시간대 %s%n", ZoneId.systemDefault(), clockSeam.getZone());
            System.out.printf("서울 12-26 00:30 — 원본 %s · Clock 이음매 %s%n", original.getDayOfWeek(), seam.getDayOfWeek());
        } finally {
            TimeZone.setDefault(before);
        }
    }

    /** 씨앗만 바꿔 1만 건씩 — 골든 마스터가 그 판을 잡는 건 씨앗 운인가. */
    static void seeds(String name, int k) {
        ToLongFunction<Order> impl = Refactors.get(name);
        ToLongFunction<Order> base = Refactors.get("v0");
        int caught = 0;
        StringBuilder per = new StringBuilder();
        for (int seed = 1; seed <= k; seed++) {
            int differ = 0;
            for (GoldenMaster.Case c : GoldenMaster.cases(seed, N)) {
                if (GoldenMaster.run(c, base) != GoldenMaster.run(c, impl)) differ++;
            }
            if (differ > 0) caught++;
            per.append(differ).append(seed % 25 == 0 ? "\n  " : " ");
        }
        System.out.printf(
                "%s: 씨앗 %d개 중 %d개가 잡음 (씨앗마다 다른 건수)%n  %s%n",
                name, k, caught, per.toString().trim());
    }
}
