package com.example.demo.notes.sieve.sc;

import com.example.demo.notes.sieve.common.Opt;
import com.example.demo.notes.sieve.common.Text;
import com.example.demo.notes.sieve.pol.Policy;
import com.example.demo.notes.sieve.work.Work;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * M1 ~ M3: Zipf(1.0) 에 다른 모양을 섞었을 때. 크기 1% · 10%, seed 3개 중앙값.
 *
 * M1 새 키: 요청의 일부가 처음 보는 키(한 번 쓰이고 끝). "다시 오는 키" 요청의 미스 비율만 센다
 *    (새 키는 어느 정책이든 미스이므로).
 * M2 한 번 훑기: Zipf 요청 (20 × 크기)번마다 처음 보는 키 (2 × 크기)개를 차례로 읽는다. Zipf 요청의 미스만 센다.
 * M3 되풀이 고리: 요청의 30%가 키 (1.5 × 크기)개를 차례로 끝없이 돈다. 고리 · Zipf 미스를 따로 센다.
 *
 * 옵션: --sv.keys=1000000 --sv.reqs=10000000 --sv.warm=1000000 --sv.sizes=1,10 --sv.seeds=3
 *       --sv.fracs=0,0.2,0.4 --sv.part=all|onehit|scan|loop
 */
public final class MixLab {

    private MixLab() {}

    public static void run(Opt o) {
        int n = o.i("keys", 1_000_000);
        int reqs = o.i("reqs", 10_000_000);
        int warm = o.i("warm", 1_000_000);
        String[] sizes = o.str("sizes", "1,10").split(",");
        int seeds = o.i("seeds", 3);
        String part = o.str("part", "all");
        List<String> pols = List.of(o.str("pols", String.join(",", Sim.ALL)).split(","));
        double s = 1.0;

        if (part.equals("all") || part.equals("onehit")) {
            System.out.printf(
                    "## M1 새 키 섞기 — Zipf %.1f, 키 %,d개, 요청 %,d번(앞 %,d번 버림), " + "다시 오는 키 요청의 미스 비율 %%, seed %d개 중앙값%n",
                    s, n, reqs, warm, seeds);
            String[] fracs = o.str("fracs", "0,0.2,0.4").split(",");
            Map<String, List<Double>> res = new TreeMap<>();
            for (String fStr : fracs) {
                for (int seed = 1; seed <= seeds; seed++) {
                    boolean[] fresh = new boolean[reqs];
                    int[] st = Work.oneHit(n, s, reqs, Double.parseDouble(fStr), seed, fresh);
                    for (String sz : sizes) {
                        runAll(pols, res, fStr + "|" + sz, st, cap(n, sz), warm, fresh);
                    }
                }
            }
            table(pols, res, fracs, sizes, "새 키");
        }
        if (part.equals("all") || part.equals("scan")) {
            System.out.println();
            double se = o.d("scanevery", 20);
            double sl = o.d("scanlen", 2);
            boolean old = o.str("scanmode", "fresh").equals("old");
            System.out.printf(
                    "## M2 한 번 훑기 — Zipf %.1f, Zipf 요청 (%s×크기)번마다 %s (%s×크기)개, " + "Zipf 요청의 미스 비율 %%, seed %d개 중앙값%n",
                    s, Text.num(se), old ? "기존 키를 이어서" : "처음 보는 키", Text.num(sl), seeds);
            Map<String, List<Double>> res = new TreeMap<>();
            String[] modes = {"없음", "있음"};
            for (int seed = 1; seed <= seeds; seed++) {
                for (String sz : sizes) {
                    int cap = cap(n, sz);
                    boolean[] mark = new boolean[reqs];
                    int[] st = Work.scan(
                            n, s, reqs, (int) Math.round(se * cap), (int) Math.round(sl * cap), seed, mark, old);
                    int[] base = Work.zipf(n, s, reqs, seed);
                    runAll(pols, res, "없음|" + sz, base, cap, warm, null);
                    runAll(pols, res, "있음|" + sz, st, cap, warm, mark);
                }
            }
            table(pols, res, modes, sizes, "훑기");
        }
        if (part.equals("all") || part.equals("loop")) {
            System.out.println();
            double lx = o.d("loopx", 1.5);
            double lf = o.d("loopfrac", 0.3);
            int ls = o.i("loopstart", 0);
            if (ls > 0) {
                System.out.printf("(고리는 %,d번째 요청부터 섞는다)%n", ls);
            }
            System.out.printf(
                    "## M3 되풀이 고리 — Zipf %.1f %.0f%% + 키 (%s×크기)개를 차례로 도는 요청 %.0f%%, ",
                    s, 100 * (1 - lf), Text.num(lx), 100 * lf);
            System.out.printf("미스 비율 %%, seed %d개 중앙값%n", seeds);
            Map<String, List<Double>> res = new TreeMap<>();
            for (int seed = 1; seed <= seeds; seed++) {
                for (String sz : sizes) {
                    int cap = cap(n, sz);
                    boolean[] mark = new boolean[reqs];
                    int[] st = Work.loop(n, s, reqs, (int) Math.max(1, Math.round(cap * lx)), lf, seed, mark, ls);
                    boolean[] notMark = new boolean[reqs];
                    for (int i = 0; i < reqs; i++) {
                        notMark[i] = !mark[i];
                    }
                    // 정책마다 한 번 흘리며 고리 · Zipf 미스를 함께 센다
                    pols.parallelStream().forEach(p -> {
                        Policy pol = Sim.make(p, cap, st);
                        long lm = 0, ln = 0, zm = 0, zn = 0;
                        for (int i = 0; i < st.length; i++) {
                            boolean hit = pol.access(st[i]);
                            if (i < warm) {
                                continue;
                            }
                            if (mark[i]) {
                                ln++;
                                lm += hit ? 0 : 1;
                            } else {
                                zn++;
                                zm += hit ? 0 : 1;
                            }
                        }
                        synchronized (res) {
                            res.computeIfAbsent("고리|" + sz + "|" + p, k -> new ArrayList<>())
                                    .add(100.0 * lm / ln);
                            res.computeIfAbsent("Zipf|" + sz + "|" + p, k -> new ArrayList<>())
                                    .add(100.0 * zm / zn);
                            res.computeIfAbsent("전체|" + sz + "|" + p, k -> new ArrayList<>())
                                    .add(100.0 * (lm + zm) / (ln + zn));
                        }
                    });
                    System.err.printf("  loop seed=%d 크기=%s%% 끝%n", seed, sz);
                }
            }
            table(pols, res, new String[] {"고리", "Zipf", "전체"}, sizes, "요청");
        }
    }

    static int cap(int n, String sz) {
        return Math.max(1, (int) Math.round(n * Double.parseDouble(sz) / 100.0));
    }

    static void runAll(
            List<String> pols, Map<String, List<Double>> res, String tag, int[] st, int cap, int warm, boolean[] skip) {
        pols.parallelStream().forEach(p -> {
            double m = Sim.missPct(Sim.make(p, cap, st), st, warm, skip);
            synchronized (res) {
                res.computeIfAbsent(tag + "|" + p, k -> new ArrayList<>()).add(m);
            }
        });
        System.err.printf("  %s 끝%n", tag);
    }

    static void table(List<String> pols, Map<String, List<Double>> res, String[] rows, String[] sizes, String rowName) {
        StringBuilder h = new StringBuilder(Text.pad(rowName, 7) + Text.pad("크기", 7));
        for (String p : pols) {
            h.append(Text.rpad(p, 10));
        }
        System.out.println(h);
        double spread = 0;
        for (String sz : sizes) {
            for (String r : rows) {
                StringBuilder row = new StringBuilder(Text.pad(r, 7) + Text.pad(sz + "%", 7));
                for (String p : pols) {
                    List<Double> v = res.get(r + "|" + sz + "|" + p);
                    row.append(Text.rpad(String.format("%.2f", Text.median(v)), 10));
                    spread = Math.max(spread, Text.max(v) - Text.min(v));
                }
                System.out.println(row);
            }
        }
        System.out.printf("(seed 사이 폭은 모든 칸에서 %.2f%%p 안)%n", spread);
    }
}
