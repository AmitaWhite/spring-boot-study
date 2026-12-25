package com.example.demo.notes.sieve.sc;

import com.example.demo.notes.sieve.common.Opt;
import com.example.demo.notes.sieve.common.Text;
import com.example.demo.notes.sieve.pol.Lru;
import com.example.demo.notes.sieve.pol.Sieve;
import com.example.demo.notes.sieve.work.Work;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.atomic.LongAdder;

/**
 * P1 여러 스레드가 캐시 하나를 함께 쓸 때의 처리량(초당 요청 수). 뒤에 DB 는 없다(미스면 바로 넣는다).
 *
 * - 흔한 LRU: Collections.synchronizedMap(new LinkedHashMap(…, true)) — 자바에서 가장 흔히 짜는 LRU.
 * - LRU(잠금 하나): 이 노트의 Lru 를 synchronized 로 감쌈.
 * - SIEVE(잠금 하나): 이 노트의 Sieve 를 synchronized 로 감쌈. 위와 견주면 "알고리즘" 차이만 남는다.
 * - SIEVE(적중은 잠금 없이): ConcurrentHashMap 으로 찾고, 적중이면 visited 만 켠다. 미스(넣기 · 쫓기)만 잠근다.
 * - Caffeine: 기본 설정(정리 작업은 ForkJoinPool). Spring 이 쓰는 그대로.
 *
 * 스레드마다 따로 만든 Zipf 요청 줄을 하나씩 받는다(인기 키는 모두 같고, 부르는 순서만 다르다). 실행마다 캐시를 새로 만들고 한 스레드로 미리 채운 뒤 잰다.
 * 1번 버리고 5번 재서 중앙값. 옵션: --sv.keys=1000000 --sv.size=10 --sv.s=1.0 --sv.len=2000000
 *       --sv.threads=1,2,4,8 --sv.runs=5
 */
public final class SpeedLab {

    private SpeedLab() {}

    interface C {
        boolean access(int k);
    }

    /** SIEVE: 적중은 잠금 없이 visited 만 켜고, 미스만 잠근다. */
    static final class ConcSieve implements C {
        static final class Node {
            final int key;
            boolean visited;
            Node newer;
            Node older;

            Node(int key) {
                this.key = key;
            }
        }

        final int cap;
        final ConcurrentHashMap<Integer, Node> map;
        Node head;
        Node tail;
        Node hand;
        int size;

        ConcSieve(int cap) {
            this.cap = cap;
            map = new ConcurrentHashMap<>(cap * 2);
        }

        @Override
        public boolean access(int k) {
            Node n = map.get(k);
            if (n != null) {
                if (!n.visited) {
                    n.visited = true;
                }
                return true;
            }
            synchronized (this) {
                if (map.containsKey(k)) {
                    return false; // 그 사이 다른 스레드가 넣었다(미스로 센다)
                }
                if (size == cap) {
                    Node o = hand != null ? hand : tail;
                    while (o.visited) {
                        o.visited = false;
                        o = o.newer != null ? o.newer : tail;
                    }
                    hand = o.newer;
                    unlink(o);
                    map.remove(o.key);
                    size--;
                }
                Node x = new Node(k);
                x.older = head;
                if (head != null) {
                    head.newer = x;
                }
                head = x;
                if (tail == null) {
                    tail = x;
                }
                size++;
                map.put(k, x);
                return false;
            }
        }

        private void unlink(Node n) {
            if (n.newer != null) {
                n.newer.older = n.older;
            } else {
                head = n.older;
            }
            if (n.older != null) {
                n.older.newer = n.newer;
            } else {
                tail = n.newer;
            }
        }
    }

    static C make(String name, int cap) {
        switch (name) {
            case "흔한 LRU": {
                Map<Integer, Boolean> m = Collections.synchronizedMap(new LinkedHashMap<>(cap * 2, 0.75f, true) {
                    @Override
                    protected boolean removeEldestEntry(Map.Entry<Integer, Boolean> e) {
                        return size() > cap;
                    }
                });
                return k -> {
                    if (m.get(k) != null) {
                        return true;
                    }
                    m.put(k, Boolean.TRUE);
                    return false;
                };
            }
            case "LRU(잠금)": {
                Lru l = new Lru(cap);
                return k -> {
                    synchronized (l) {
                        return l.access(k);
                    }
                };
            }
            case "SIEVE(잠금)": {
                Sieve s = new Sieve(cap);
                return k -> {
                    synchronized (s) {
                        return s.access(k);
                    }
                };
            }
            case "SIEVE(적중 무잠금)":
                return new ConcSieve(cap);
            case "SIEVE(CHM잠금)": {
                // 대조군: 적중 무잠금과 같은 구조(CHM + Node)에서 모든 요청을 잠근다
                ConcSieve cs = new ConcSieve(cap);
                return k -> {
                    synchronized (cs) {
                        return cs.access(k);
                    }
                };
            }
            case "Caffeine": {
                Cache<Integer, Boolean> c =
                        Caffeine.newBuilder().maximumSize(cap).build();
                return k -> {
                    if (c.getIfPresent(k) != null) {
                        return true;
                    }
                    c.put(k, Boolean.TRUE);
                    return false;
                };
            }
            default:
                throw new IllegalArgumentException(name);
        }
    }

    public static void run(Opt o) throws Exception {
        int n = o.i("keys", 1_000_000);
        double size = o.d("size", 10);
        double s = o.d("s", 1.0);
        int len = o.i("len", 2_000_000);
        int runs = o.i("runs", 5);
        int cap = (int) Math.round(n * size / 100);
        String[] ths = o.str("threads", "1,2,4,8").split(",");
        // -Pargs 는 공백으로 잘리므로 공백 없는 별칭(흔한LRU, SIEVE(적중무잠금))도 받는다
        List<String> impls = java.util.Arrays.stream(o.str("impls", "흔한 LRU,LRU(잠금),SIEVE(잠금),SIEVE(적중 무잠금),Caffeine")
                        .split(","))
                .map(x -> x.replace("흔한LRU", "흔한 LRU").replace("적중무잠금", "적중 무잠금"))
                .toList();
        int maxT = Integer.parseInt(ths[ths.length - 1]);
        int[][] streams = new int[maxT][];
        for (int t = 0; t < maxT; t++) {
            streams[t] = Work.zipf(n, s, len, 100 + t, 1);
        }
        int[] warmSt = Work.zipf(n, s, len, 99, 1);
        System.out.printf(
                "## P1 처리량 — 키 %,d개, 크기 %.0f%% (%,d개), Zipf %.1f, 스레드마다 요청 %,d번, "
                        + "1번 버리고 %d번 중앙값, 단위 백만 요청/초 (괄호: 미스 비율 %%)%n",
                n, size, cap, s, len, runs);
        StringBuilder h = new StringBuilder(Text.pad("구현", 22));
        for (String t : ths) {
            h.append(Text.rpad(t + "스레드", 16));
        }
        System.out.println(h);
        for (String impl : impls) {
            StringBuilder row = new StringBuilder(Text.pad(impl, 22));
            for (String tStr : ths) {
                int th = Integer.parseInt(tStr);
                List<Double> mops = new ArrayList<>();
                double missPct = 0;
                for (int r = 0; r <= runs; r++) {
                    C c = make(impl, cap);
                    for (int k : warmSt) {
                        c.access(k);
                    }
                    LongAdder miss = new LongAdder();
                    CyclicBarrier bar = new CyclicBarrier(th + 1);
                    Thread[] ts = new Thread[th];
                    for (int t = 0; t < th; t++) {
                        final int[] st = streams[t];
                        ts[t] = new Thread(() -> {
                            try {
                                bar.await();
                            } catch (Exception e) {
                                throw new RuntimeException(e);
                            }
                            long m = 0;
                            for (int k : st) {
                                if (!c.access(k)) {
                                    m++;
                                }
                            }
                            miss.add(m);
                        });
                        ts[t].start();
                    }
                    bar.await();
                    long t0 = System.nanoTime();
                    for (Thread t : ts) {
                        t.join();
                    }
                    double sec = (System.nanoTime() - t0) / 1e9;
                    if (r > 0) {
                        mops.add((double) th * len / sec / 1e6);
                        missPct = 100.0 * miss.sum() / ((double) th * len);
                    }
                }
                row.append(Text.rpad(String.format("%.1f (%.1f)", Text.median(mops), missPct), 16));
                System.err.printf("  %s %d스레드 %s%n", impl, th, mops);
            }
            System.out.println(row);
        }
    }
}
