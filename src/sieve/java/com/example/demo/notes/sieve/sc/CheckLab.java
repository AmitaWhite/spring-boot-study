package com.example.demo.notes.sieve.sc;

import com.example.demo.notes.sieve.SieveCache;
import com.example.demo.notes.sieve.common.Opt;
import com.example.demo.notes.sieve.pol.Belady;
import com.example.demo.notes.sieve.pol.Clock;
import com.example.demo.notes.sieve.pol.Fifo;
import com.example.demo.notes.sieve.pol.Lru;
import com.example.demo.notes.sieve.pol.Policy;
import com.example.demo.notes.sieve.pol.S3Fifo;
import com.example.demo.notes.sieve.pol.Sieve;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;

/**
 * C1 구현 점검: 빠른 구현(배열 · IntIntMap)을 느리지만 뻔한 참조 구현과 요청 하나하나 견준다.
 * 적중/미스가 한 번이라도 다르면 멈춘다. OPT 의 미스가 다른 어느 정책보다 많아도 멈춘다.
 * 옵션: --sv.trials=200 --sv.len=20000
 */
public final class CheckLab {

    private CheckLab() {}

    /** 참조 SIEVE: 리스트 0 = tail(오래된 것) … 끝 = head(새것), hand 는 칸 번호(-1 = 다음엔 tail부터). */
    static final class RefSieve implements Policy {
        final int cap;
        final List<Integer> q = new ArrayList<>();
        final Map<Integer, Boolean> vis = new HashMap<>();
        int hand = -1;

        RefSieve(int cap) {
            this.cap = cap;
        }

        public boolean access(int k) {
            if (vis.containsKey(k)) {
                vis.put(k, true);
                return true;
            }
            if (q.size() == cap) {
                int o = hand == -1 ? 0 : hand;
                while (vis.get(q.get(o))) {
                    vis.put(q.get(o), false);
                    o++;
                    if (o == q.size()) {
                        o = 0;
                    }
                }
                vis.remove(q.remove(o));
                hand = o == q.size() ? -1 : o; // 버린 칸의 한 칸 head 쪽(지운 뒤에는 같은 번호)
            }
            q.add(k);
            vis.put(k, false);
            return false;
        }

        public String name() {
            return "ref-SIEVE";
        }
    }

    /** 참조 CLOCK = FIFO-Reinsertion: 가장 오래된 것이 visited 면 비트를 끄고 맨 뒤(새것 쪽)로 다시 넣는다. */
    static final class RefClock implements Policy {
        final int cap;
        final ArrayDeque<Integer> q = new ArrayDeque<>();
        final Map<Integer, Boolean> vis = new HashMap<>();

        RefClock(int cap) {
            this.cap = cap;
        }

        public boolean access(int k) {
            if (vis.containsKey(k)) {
                vis.put(k, true);
                return true;
            }
            if (q.size() == cap) {
                while (vis.get(q.peekFirst())) {
                    int x = q.pollFirst();
                    vis.put(x, false);
                    q.addLast(x);
                }
                vis.remove(q.pollFirst());
            }
            q.addLast(k);
            vis.put(k, false);
            return false;
        }

        public String name() {
            return "ref-CLOCK";
        }
    }

    static Policy lhm(int cap, boolean accessOrder) {
        Map<Integer, Boolean> m = new LinkedHashMap<>(16, 0.75f, accessOrder) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Integer, Boolean> e) {
                return size() > cap;
            }
        };
        return new Policy() {
            public boolean access(int k) {
                if (m.get(k) != null) {
                    return true;
                }
                m.put(k, Boolean.TRUE);
                return false;
            }

            public String name() {
                return accessOrder ? "ref-LRU" : "ref-FIFO";
            }
        };
    }

    public static void run(Opt o) {
        int trials = o.i("trials", 200);
        int len = o.i("len", 20_000);
        SplittableRandom r = new SplittableRandom(7);
        long compared = 0;
        for (int t = 0; t < trials; t++) {
            int keys = 5 + r.nextInt(200);
            int cap = 1 + r.nextInt(Math.max(1, keys / 2));
            int[] st = new int[len];
            boolean skew = r.nextBoolean();
            for (int i = 0; i < len; i++) {
                // 절반은 고르게, 절반은 앞쪽 키에 몰리게
                st[i] = skew ? (int) (keys * Math.pow(r.nextDouble(), 3)) : r.nextInt(keys);
            }
            SieveCache<Integer, Integer> sc = new SieveCache<>(cap);
            boolean[] loaded = new boolean[1];
            Policy readable = new Policy() {
                public boolean access(int k) {
                    loaded[0] = false;
                    sc.get(k, x -> {
                        loaded[0] = true;
                        return x;
                    });
                    return !loaded[0];
                }

                public String name() {
                    return "SieveCache";
                }
            };
            Policy[][] pairs = {
                {new Sieve(cap), new RefSieve(cap)},
                {readable, new RefSieve(cap)},
                {new Clock(cap), new RefClock(cap)},
                {new Lru(cap), lhm(cap, true)},
                {new Fifo(cap), lhm(cap, false)}
            };
            for (Policy[] pr : pairs) {
                for (int i = 0; i < len; i++) {
                    boolean a = pr[0].access(st[i]);
                    boolean b = pr[1].access(st[i]);
                    if (a != b) {
                        throw new IllegalStateException(
                                pr[0].name() + " 가 참조와 다름: 시도 " + t + ", 요청 " + i + ", 키 " + st[i] + ", 크기 " + cap);
                    }
                    compared++;
                }
            }
            // OPT 는 누구보다 미스가 적어야 한다. S3-FIFO 는 크기를 넘지 않아야 한다(참조가 없어 불변식만 본다).
            Policy opt = new Belady(cap, st);
            Policy[] others = {
                new Sieve(cap),
                new Clock(cap),
                new Lru(cap),
                new Fifo(cap),
                new S3Fifo(cap),
                Sim.make("Caffeine", cap, st)
            };
            long optMiss = 0;
            long[] miss = new long[others.length];
            S3Fifo s3 = (S3Fifo) others[4];
            int s3live = 0;
            for (int i = 0; i < len; i++) {
                if (!opt.access(st[i])) {
                    optMiss++;
                }
                for (int j = 0; j < others.length; j++) {
                    if (!others[j].access(st[i])) {
                        miss[j]++;
                    }
                }
            }
            for (int k = 0; k < keys; k++) {
                if (s3.contains(k)) {
                    s3live++;
                }
            }
            if (s3live > cap) {
                throw new IllegalStateException("S3-FIFO 가 크기를 넘음: " + s3live + " > " + cap);
            }
            for (int j = 0; j < others.length; j++) {
                if (miss[j] < optMiss) {
                    throw new IllegalStateException(others[j].name() + " 의 미스가 OPT 보다 적음: 시도 " + t);
                }
            }
        }
        System.out.printf("## C1 구현 점검 — 무작위 요청 줄 %d개(키 5 ~ 204개, 크기 1 ~ 키의 절반, 줄마다 %,d요청)%n", trials, len);
        System.out.printf(
                "SIEVE · SieveCache(노트에 싣는 코드) · CLOCK · LRU · FIFO 가 참조 구현과 요청 %,d번 모두 같음. "
                        + "OPT 미스 ≤ 모든 정책, S3-FIFO 크기 넘침 없음.%n",
                compared);
    }
}
