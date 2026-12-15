package com.example.demo.notes.cache.sim;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;

import com.example.demo.notes.cache.common.Opt;
import com.example.demo.notes.cache.common.Text;
import com.example.demo.notes.cache.common.Zipf;

/**
 * S8 적중률 시뮬레이션 (Docker 없음, 순수 자바).
 *
 * 키 10만 개를 Zipf(s)로 요청하고, 캐시 크기 · 교체 정책마다 적중률을 센다.
 * - 정적 상위 k: 가장 인기 있는 k개를 처음부터 넣어 둔 이론상 최선(교체 없음)
 * - LRU: 가장 오래 안 쓴 것을 버림 (LinkedHashMap accessOrder)
 * - FIFO: 먼저 들어온 것을 버림
 * - 표본 LRU: 무작위로 5개를 뽑아 그중 가장 오래 안 쓴 것을 버림 (Redis 근사 LRU를 단순화한 모형.
 *   Redis 는 후보 풀 16칸을 더 쓰므로 실제 Redis 는 이보다 LRU 에 더 가깝다)
 * - 표본+1초 시계: 위와 같되 "마지막 사용 시각"을 1만 요청 단위로 뭉갠다(초당 1만 요청에서 1초 해상도 —
 *   Redis 의 LRU 시계가 기본 1초 해상도라서)
 *
 * 요청 200만 번 중 앞 20만 번은 워밍업으로 버린다. seed 3개의 중앙값과 범위.
 * 덤(scan): LRU 캐시에 인기 없는 키 2만 개를 한 번 훑고 지나갈 때 적중률이 어떻게 떨어졌다 돌아오나.
 */
public final class HitSim {

    interface Cache {
        /** 요청 하나. 있으면 true(적중), 없으면 넣고 false. */
        boolean access(int key);
    }

    static final class Lru implements Cache {
        final int cap;
        final LinkedHashMap<Integer, Boolean> m;

        Lru(int cap) {
            this.cap = cap;
            this.m = new LinkedHashMap<>(cap * 2, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Integer, Boolean> e) {
                    return size() > Lru.this.cap;
                }
            };
        }

        public boolean access(int k) {
            if (m.get(k) != null) {
                return true;
            }
            m.put(k, Boolean.TRUE);
            return false;
        }
    }

    static final class Fifo implements Cache {
        final int cap;
        final LinkedHashMap<Integer, Boolean> m;

        Fifo(int cap) {
            this.cap = cap;
            this.m = new LinkedHashMap<>(cap * 2, 0.75f, false) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Integer, Boolean> e) {
                    return size() > Fifo.this.cap;
                }
            };
        }

        public boolean access(int k) {
            if (m.containsKey(k)) {
                return true;
            }
            m.put(k, Boolean.TRUE);
            return false;
        }
    }

    static final class Sampled implements Cache {
        final int cap;
        final int samples;
        final int[] keys;
        final long[] last;
        final HashMap<Integer, Integer> idx = new HashMap<>();
        final SplittableRandom rnd;
        int size;
        long clock;
        final long tick;

        Sampled(int cap, int samples, long seed) {
            this(cap, samples, seed, 1);
        }

        /** tick: 시계 한 칸에 해당하는 요청 수. 1만이면 "초당 1만 요청에서 1초 해상도 시계"(Redis LRU 시계 흉내). */
        Sampled(int cap, int samples, long seed, long tick) {
            this.tick = tick;
            this.cap = cap;
            this.samples = samples;
            this.keys = new int[cap];
            this.last = new long[cap];
            this.rnd = new SplittableRandom(seed);
        }

        public boolean access(int k) {
            clock++;
            long now = clock / tick;
            Integer i = idx.get(k);
            if (i != null) {
                last[i] = now;
                return true;
            }
            int slot;
            if (size < cap) {
                slot = size++;
            } else {
                slot = rnd.nextInt(cap);
                for (int t = 1; t < samples; t++) {
                    int c = rnd.nextInt(cap);
                    if (last[c] < last[slot]) {
                        slot = c;
                    }
                }
                idx.remove(keys[slot]);
            }
            keys[slot] = k;
            last[slot] = now;
            idx.put(k, slot);
            return false;
        }
    }

    static final class StaticTop implements Cache {
        final boolean[] in;

        StaticTop(Zipf z, int n, int cap) {
            in = new boolean[n];
            for (int r = 0; r < cap; r++) {
                in[z.keyOfRank(r)] = true;
            }
        }

        public boolean access(int k) {
            return in[k];
        }
    }

    public static void main(String[] args) {
        Opt o = new Opt(args);
        int n = o.i("keys", 100_000);
        int reqs = o.i("reqs", 2_000_000);
        int warm = o.i("warm", 200_000);
        String[] ss = o.str("s", "0.6,0.8,1.0,1.2").split(",");
        String[] sizes = o.str("sizes", "1,5,20").split(",");
        String[] pols = { "정적 상위 k", "LRU", "표본 LRU(5)", "표본+1초 시계", "FIFO" };
        long[] seeds = { 1, 2, 3 };
        int tick = o.i("tick", 10_000); // "표본+1초 시계"의 한 칸 = 초당 요청 수

        System.out.println("## S8 적중률 — 키 " + String.format("%,d", n) + "개, 요청 " + String.format("%,d", reqs)
                + "번(앞 " + String.format("%,d", warm) + "번 버림), seed 3개 중앙값 (최소~최대), 단위 %");
        StringBuilder h = new StringBuilder(Text.pad("s", 5) + Text.pad("크기", 7));
        for (String p : pols) {
            h.append(Text.rpad(p, 18));
        }
        System.out.println(h);
        long t0 = System.nanoTime();
        for (String sStr : ss) {
            double s = Double.parseDouble(sStr);
            for (String szStr : sizes) {
                double pct = Double.parseDouble(szStr);
                int cap = Math.max(1, (int) Math.round(n * pct / 100.0));
                StringBuilder row = new StringBuilder(Text.pad(sStr, 5) + Text.pad(szStr + "%", 7));
                // 같은 seed 면 모든 정책이 똑같은 요청 줄을 본다
                int[][] stream = new int[seeds.length][reqs];
                Zipf[] zz = new Zipf[seeds.length];
                for (int si = 0; si < seeds.length; si++) {
                    zz[si] = new Zipf(n, s, seeds[si]);
                    for (int i = 0; i < reqs; i++) {
                        stream[si][i] = zz[si].next();
                    }
                }
                for (int p = 0; p < pols.length; p++) {
                    List<Double> hits = new ArrayList<>();
                    for (int si = 0; si < seeds.length; si++) {
                        long seed = seeds[si];
                        Cache c = switch (p) {
                            case 0 -> new StaticTop(zz[si], n, cap);
                            case 1 -> new Lru(cap);
                            case 2 -> new Sampled(cap, 5, seed);
                            case 3 -> new Sampled(cap, 5, seed, tick);
                            default -> new Fifo(cap);
                        };
                        long hit = 0;
                        int[] st = stream[si];
                        for (int i = 0; i < reqs; i++) {
                            boolean ok = c.access(st[i]);
                            if (i >= warm && ok) {
                                hit++;
                            }
                        }
                        hits.add(100.0 * hit / (reqs - warm));
                    }
                    row.append(Text.rpad(Text.mmm(hits, 1), 18));
                }
                System.out.println(row);
            }
        }
        System.out.printf("(이론 확인) s=1.0, 크기 1%%: 상위 1,000개가 차지하는 확률 = %.1f%%%n",
                100 * new Zipf(n, 1.0, 1).topShare(n / 100));
        scan(n, o);
        System.out.printf("걸린 시간 %.0f초%n", (System.nanoTime() - t0) / 1e9);
    }

    /** LRU · FIFO · 표본 LRU 에 인기 없는 키 2만 개를 한 번 훑고 지나갈 때, 1만 요청 창마다의 적중률. */
    static void scan(int n, Opt o) {
        double s = o.d("scan.s", 1.0);
        int cap = (int) (n * o.d("scan.size", 5) / 100);
        int scanKeys = o.i("scan.keys", 20_000);
        int win = 10_000;
        System.out.println();
        System.out.println("## S8 덤 — scan 오염: s=" + s + ", 크기 " + cap + "개, 30만 요청 뒤 인기 없는 키 "
                + String.format("%,d", scanKeys) + "개를 한 번씩 읽음 (seed 1)");
        System.out.println(Text.pad("창(1만 요청)", 14) + Text.rpad("LRU", 8) + Text.rpad("표본 LRU", 10)
                + Text.rpad("FIFO", 8));
        Zipf z = new Zipf(n, s, 1);
        Cache[] cs = { new Lru(cap), new Sampled(cap, 5, 1), new Fifo(cap) };
        Zipf[] zs = { new Zipf(n, s, 1), new Zipf(n, s, 1), new Zipf(n, s, 1) };
        int warm = 300_000;
        for (int c = 0; c < cs.length; c++) {
            for (int i = 0; i < warm; i++) {
                cs[c].access(zs[c].next());
            }
        }
        // 가장 인기 없는 순위의 키들
        int[] cold = new int[scanKeys];
        for (int i = 0; i < scanKeys; i++) {
            cold[i] = z.keyOfRank(n - 1 - i);
        }
        for (int w = -3; w < 12; w++) {
            if (w == 0) {
                for (Cache c : cs) {
                    for (int k : cold) {
                        c.access(k);
                    }
                }
            }
            StringBuilder row = new StringBuilder(Text.pad(w < 0 ? "scan 전 " + (-w) : "scan 뒤 " + (w + 1), 14));
            for (int c = 0; c < cs.length; c++) {
                int hit = 0;
                for (int i = 0; i < win; i++) {
                    if (cs[c].access(zs[c].next())) {
                        hit++;
                    }
                }
                row.append(Text.rpad(String.format("%.1f", 100.0 * hit / win), c == 1 ? 10 : 8));
            }
            System.out.println(row);
        }
    }
}
