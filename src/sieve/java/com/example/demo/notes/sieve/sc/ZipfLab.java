package com.example.demo.notes.sieve.sc;

import com.example.demo.notes.sieve.common.Opt;
import com.example.demo.notes.sieve.common.Text;
import com.example.demo.notes.sieve.work.Work;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Z1 Zipf 적중률: 키 n 개를 Zipf(s)로 요청하고, 크기(키 수의 %)와 정책마다 미스 비율을 센다.
 *
 * 옵션: --sv.keys=1000000 --sv.reqs=10000000 --sv.warm=1000000 --sv.s=0.6,0.8,1.0,1.2
 *       --sv.sizes=0.1,1,10 --sv.seeds=3 --sv.pols=OPT,FIFO,…
 * 정책끼리는 서로 다른 스레드에서 돌린다(적중 여부만 세므로 결과는 스레드와 상관없다).
 */
public final class ZipfLab {

    private ZipfLab() {}

    public static void run(Opt o) {
        int n = o.i("keys", 1_000_000);
        int reqs = o.i("reqs", 10_000_000);
        int warm = o.i("warm", 1_000_000);
        String[] ss = o.str("s", "0.6,0.8,1.0,1.2").split(",");
        String[] sizes = o.str("sizes", "0.1,1,10").split(",");
        int seeds = o.i("seeds", 3);
        List<String> pols = List.of(o.str("pols", String.join(",", Sim.ALL)).split(","));

        System.out.printf("## Z1 Zipf 미스 비율 — 키 %,d개, 요청 %,d번(앞 %,d번 버림), seed %d개 중앙값, 단위 %%%n", n, reqs, warm, seeds);
        // 결과[s][크기][정책] = seed 별 값
        Map<String, List<Double>> res = new LinkedHashMap<>();
        for (String sStr : ss) {
            double s = Double.parseDouble(sStr);
            for (int seed = 1; seed <= seeds; seed++) {
                int[] st = Work.zipf(n, s, reqs, seed);
                for (String szStr : sizes) {
                    int cap = Math.max(1, (int) Math.round(n * Double.parseDouble(szStr) / 100.0));
                    final int sd = seed;
                    pols.parallelStream().forEach(p -> {
                        double m = Sim.missPct(Sim.make(p, cap, st), st, warm, null);
                        synchronized (res) {
                            res.computeIfAbsent(sStr + "|" + szStr + "|" + p, k -> new ArrayList<>())
                                    .add(m);
                        }
                    });
                    System.err.printf("  s=%s seed=%d 크기=%s%% 끝%n", sStr, sd, szStr);
                }
            }
        }
        StringBuilder h = new StringBuilder(Text.pad("s", 5) + Text.pad("크기", 7));
        for (String p : pols) {
            h.append(Text.rpad(p, 10));
        }
        System.out.println(h);
        double[] spread = new double[pols.size()];
        for (String sStr : ss) {
            for (String szStr : sizes) {
                StringBuilder row = new StringBuilder(Text.pad(sStr, 5) + Text.pad(szStr + "%", 7));
                for (int i = 0; i < pols.size(); i++) {
                    List<Double> v = res.get(sStr + "|" + szStr + "|" + pols.get(i));
                    row.append(Text.rpad(String.format("%.2f", Text.median(v)), 10));
                    spread[i] = Math.max(spread[i], Text.max(v) - Text.min(v));
                }
                System.out.println(row);
            }
        }
        StringBuilder sp = new StringBuilder(Text.pad("seed 폭", 12));
        for (double d : spread) {
            sp.append(Text.rpad(String.format("%.2f", d), 10));
        }
        System.out.println(sp + "   (칸마다 최대 − 최소 중 가장 큰 값, %p)");

        if (pols.contains("LRU")) {
            System.out.println();
            System.out.println("## Z1 LRU 대비 미스 감소 — (LRU − 정책) / LRU, 중앙값끼리, 단위 % (음수면 LRU보다 미스가 많다)");
            StringBuilder h2 = new StringBuilder(Text.pad("s", 5) + Text.pad("크기", 7));
            for (String p : pols) {
                if (!p.equals("LRU")) {
                    h2.append(Text.rpad(p, 10));
                }
            }
            System.out.println(h2);
            for (String sStr : ss) {
                for (String szStr : sizes) {
                    double lru = Text.median(res.get(sStr + "|" + szStr + "|LRU"));
                    StringBuilder row = new StringBuilder(Text.pad(sStr, 5) + Text.pad(szStr + "%", 7));
                    for (String p : pols) {
                        if (!p.equals("LRU")) {
                            double v = Text.median(res.get(sStr + "|" + szStr + "|" + p));
                            row.append(Text.rpad(String.format("%+.1f", 100 * (lru - v) / lru), 10));
                        }
                    }
                    System.out.println(row);
                }
            }
        }
    }
}
