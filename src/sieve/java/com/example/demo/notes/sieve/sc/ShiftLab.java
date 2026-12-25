package com.example.demo.notes.sieve.sc;

import com.example.demo.notes.sieve.common.Opt;
import com.example.demo.notes.sieve.common.Text;
import com.example.demo.notes.sieve.pol.Policy;
import com.example.demo.notes.sieve.work.Work;
import java.util.ArrayList;
import java.util.List;

/**
 * S1 인기 이동(논문 그림 10을 따라 함): 앞 절반은 키 집합 A 의 Zipf, 뒤 절반은 겹치지 않는 B 의 Zipf.
 * 창(win 요청)마다 미스 비율을 센다. 바뀌기 직전 5창 평균, 바뀐 뒤 창들, 마지막 5창 평균.
 * 그리고 "바뀐 뒤 처음으로 마지막 5창 평균 + 2%p 안에 들어온 창"(회복까지 걸린 창 수).
 *
 * 옵션: --sv.keys=100000 --sv.reqs=4000000 --sv.win=20000 --sv.sizes=1,10 --sv.seed=1 --sv.series=1
 */
public final class ShiftLab {

    private ShiftLab() {}

    public static void run(Opt o) {
        int n = o.i("keys", 100_000);
        int reqs = o.i("reqs", 4_000_000);
        int win = o.i("win", 20_000);
        String[] sizes = o.str("sizes", "1,10").split(",");
        long seed = o.i("seed", 1);
        boolean series = o.i("series", 1) == 1;
        List<String> pols =
                List.of(o.str("pols", "FIFO,LRU,CLOCK,SIEVE,S3-FIFO,Caffeine").split(","));
        int[] st = Work.shift(n, 1.0, reqs, seed);
        int windows = reqs / win;
        int mid = windows / 2;
        System.out.printf(
                "## S1 인기 이동 — 키 %,d개 → 겹치지 않는 %,d개, Zipf 1.0, 요청 %,d번(%,d번째에 바뀜), " + "창 %,d요청마다 미스 비율 %%, seed %d%n",
                n, n, reqs, reqs / 2, win, seed);
        for (String sz : sizes) {
            int cap = Math.max(1, (int) Math.round(n * Double.parseDouble(sz) / 100.0));
            double[][] w = new double[pols.size()][windows];
            List<Integer> idx = new ArrayList<>();
            for (int i = 0; i < pols.size(); i++) {
                idx.add(i);
            }
            idx.parallelStream().forEach(pi -> {
                Policy p = Sim.make(pols.get(pi), cap, st);
                for (int b = 0; b < windows; b++) {
                    int miss = 0;
                    for (int j = b * win; j < (b + 1) * win; j++) {
                        if (!p.access(st[j])) {
                            miss++;
                        }
                    }
                    w[pi][b] = 100.0 * miss / win;
                }
            });
            System.out.println();
            System.out.printf("크기 %s%% (%,d개)%n", sz, cap);
            StringBuilder h = new StringBuilder(Text.pad("창", 16));
            for (String p : pols) {
                h.append(Text.rpad(p, 10));
            }
            System.out.println(h);
            line(pols, "바뀌기 전 5창", i -> avg(w[i], mid - 5, mid));
            for (int b = mid; b < mid + 8; b++) {
                final int bb = b;
                line(pols, "바뀐 뒤 " + (b - mid + 1), i -> w[i][bb]);
            }
            line(pols, "마지막 5창", i -> avg(w[i], windows - 5, windows));
            line(pols, "회복 창 수", i -> {
                double target = avg(w[i], windows - 5, windows) + 2;
                for (int b = mid; b < windows; b++) {
                    if (w[i][b] <= target) {
                        return b - mid + 1;
                    }
                }
                return Double.NaN;
            });
            line(pols, "뒤 절반 평균", i -> avg(w[i], mid, windows));
            // 바뀐 뒤 30창 동안, 바뀌기 전 5창 평균을 넘은 미스의 합(%p·창). 회복 창 수보다 "치른 값"을 잘 보인다
            line(pols, "초과 면적 30창", i -> {
                double base = avg(w[i], mid - 5, mid);
                double a = 0;
                for (int b = mid; b < Math.min(windows, mid + 30); b++) {
                    a += Math.max(0, w[i][b] - base);
                }
                return a;
            });
            if (series) {
                System.out.println("창별 값(그림용, 바뀌기 10창 전부터 30창):");
                for (int i = 0; i < pols.size(); i++) {
                    StringBuilder sb = new StringBuilder(Text.pad(pols.get(i), 10));
                    for (int b = mid - 10; b < mid + 30; b++) {
                        sb.append(String.format("%.1f ", w[i][b]));
                    }
                    System.out.println(sb.toString().trim());
                }
            }
        }
    }

    interface F {
        double v(int i);
    }

    static void line(List<String> pols, String label, F f) {
        StringBuilder sb = new StringBuilder(Text.pad(label, 16));
        for (int i = 0; i < pols.size(); i++) {
            double v = f.v(i);
            sb.append(Text.rpad(
                    v == Math.rint(v) && label.startsWith("회복") ? String.format("%.0f", v) : String.format("%.2f", v),
                    10));
        }
        System.out.println(sb);
    }

    static double avg(double[] a, int from, int to) {
        double s = 0;
        for (int i = from; i < to; i++) {
            s += a[i];
        }
        return s / (to - from);
    }
}
