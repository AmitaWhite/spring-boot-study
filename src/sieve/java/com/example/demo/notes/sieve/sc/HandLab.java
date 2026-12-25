package com.example.demo.notes.sieve.sc;

import com.example.demo.notes.sieve.common.Opt;
import com.example.demo.notes.sieve.common.Text;
import com.example.demo.notes.sieve.pol.CaffeinePol;
import com.example.demo.notes.sieve.pol.Clock;
import com.example.demo.notes.sieve.pol.Fifo;
import com.example.demo.notes.sieve.pol.Lru;
import com.example.demo.notes.sieve.pol.Policy;
import com.example.demo.notes.sieve.pol.S3Fifo;
import com.example.demo.notes.sieve.pol.Sieve;
import com.example.demo.notes.sieve.work.Work;
import com.example.demo.notes.sieve.work.Zipf;
import java.util.List;

/**
 * H1 SIEVE 의 hand 가 어디에 있나(논문 그림 9c를 따라 함): Zipf s 마다, 일정 요청마다 hand 위치(tail 0 ~ head 1)를 적는다.
 *    hand 가 head 를 지나 tail 로 돌아간 횟수(바퀴)와, 쫓아낼 때 hand 가 지나간 평균 칸 수도.
 * H2 인기 객체 비율(논문 5.3절의 popular object ratio): 끝난 순간 캐시 안에 "가장 인기 있는 C 개"가 몇 % 있나.
 *
 * 옵션: --sv.keys=1000000 --sv.reqs=20000000 --sv.size=1 --sv.every=200000 --sv.s=0.8,1.0,1.2
 */
public final class HandLab {

    private HandLab() {}

    public static void run(Opt o) {
        int n = o.i("keys", 1_000_000);
        int reqs = o.i("reqs", 20_000_000);
        double size = o.d("size", 1);
        int every = o.i("every", 200_000);
        String[] ss = o.str("s", "0.8,1.0,1.2").split(",");
        int cap = (int) Math.round(n * size / 100);
        System.out.printf(
                "## H1 SIEVE hand 위치 — 키 %,d개, 크기 %.1f%% (%,d개), 요청 %,d번, %,d요청마다 "
                        + "(0 = tail · 오래된 쪽, 1 = head · 새 쪽), seed 1%n",
                n, size, cap, reqs, every);
        for (String sStr : ss) {
            int[] st = Work.zipf(n, Double.parseDouble(sStr), reqs, 1);
            Sieve sv = new Sieve(cap);
            StringBuilder sb = new StringBuilder();
            long evict = 0;
            long lastWraps = 0;
            StringBuilder wrapAt = new StringBuilder();
            double gapSum = 0;
            int gapN = 0;
            for (int i = 0; i < reqs; i++) {
                if (!sv.access(st[i]) && i >= cap) {
                    evict++;
                }
                if (sv.wraps != lastWraps) {
                    lastWraps = sv.wraps;
                    wrapAt.append(String.format("%.1f ", (i + 1) / 1e6));
                }
                if ((i + 1) % every == 0) {
                    double pos = sv.handPosition();
                    sb.append(String.format("%.2f ", pos));
                    if (sv.wraps > 0) {
                        gapSum += (1 - pos) * (cap - 1);
                        gapN++;
                    }
                }
            }
            System.out.printf(
                    "s=%s 바퀴 %d · 쫓아낸 수 %,d · 한 번 쫓을 때 hand 가 본 칸 평균 %.3f · " + "끝난 순간 hand 앞(head 쪽) 칸 %,d개%n",
                    sStr,
                    sv.wraps,
                    evict,
                    (double) sv.examined / Math.max(1, evict),
                    Math.round((1 - sv.handPosition()) * (cap - 1)));
            System.out.printf(
                    "  첫 바퀴 뒤 표본 %d개의 hand 앞 칸 평균 %.0f개 · 바퀴를 돈 시각(백만 요청): %s%n",
                    gapN, gapSum / Math.max(1, gapN), wrapAt.toString().trim());
            System.out.println("  " + sb.toString().trim());
        }

        System.out.println();
        System.out.printf("## H2 인기 객체 비율 — Zipf, 요청 %,d번 끝난 순간, 캐시 안에 인기 상위 C개(C = 크기)가 몇 %%인가, " + "seed 1%n", reqs);
        List<String> pols = List.of("FIFO", "LRU", "CLOCK", "SIEVE", "S3-FIFO", "Caffeine");
        StringBuilder h = new StringBuilder(Text.pad("s", 5) + Text.pad("크기", 7));
        for (String p : pols) {
            h.append(Text.rpad(p, 10));
        }
        System.out.println(h);
        for (String sStr : ss) {
            double s = Double.parseDouble(sStr);
            int[] st = Work.zipf(n, s, reqs, 1);
            Zipf z = new Zipf(n, s, 1);
            for (double szp : new double[] {1, 10}) {
                int c = (int) Math.round(n * szp / 100);
                StringBuilder row = new StringBuilder(Text.pad(sStr, 5) + Text.pad((int) szp + "%", 7));
                for (String p : pols) {
                    Policy pol = Sim.make(p, c, st);
                    for (int k : st) {
                        pol.access(k);
                    }
                    int in = 0;
                    for (int r = 0; r < c; r++) {
                        if (contains(pol, z.keyOfRank(r))) {
                            in++;
                        }
                    }
                    row.append(Text.rpad(String.format("%.1f", 100.0 * in / c), 10));
                }
                System.out.println(row);
            }
        }
    }

    static boolean contains(Policy p, int k) {
        if (p instanceof Sieve x) {
            return x.contains(k);
        }
        if (p instanceof Lru x) {
            return x.contains(k);
        }
        if (p instanceof Fifo x) {
            return x.contains(k);
        }
        if (p instanceof Clock x) {
            return x.contains(k);
        }
        if (p instanceof S3Fifo x) {
            return x.contains(k);
        }
        if (p instanceof CaffeinePol x) {
            return x.contains(k);
        }
        throw new IllegalArgumentException(p.name());
    }
}
