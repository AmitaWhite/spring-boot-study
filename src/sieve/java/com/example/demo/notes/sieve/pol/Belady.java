package com.example.demo.notes.sieve.pol;

import java.util.TreeSet;

import com.example.demo.notes.sieve.common.IntIntMap;

/**
 * Bélády 의 최적(OPT): 앞으로 가장 늦게 다시 쓰일 객체를 버린다. 미래를 알아야 하므로 요청 줄 전체를 미리 받는다.
 * 실제로 쓸 수 없는 정책이고, "어떤 정책도 이보다 나을 수 없는" 기준선으로만 쓴다.
 * 미스면 반드시 넣는다(다른 정책과 같은 조건).
 */
public final class Belady implements Policy {

    final int cap;
    final int[] stream;
    final int[] nextUse; // stream[i] 가 다음에 나오는 위치. 없으면 Integer.MAX_VALUE
    final TreeSet<Long> byNext = new TreeSet<>();
    final IntIntMap cachedNext; // 키 → 지금 기억하는 다음 사용 위치(넘치면 MAX)
    int pos;

    public Belady(int cap, int[] stream) {
        this.cap = cap;
        this.stream = stream;
        nextUse = new int[stream.length];
        IntIntMap last = new IntIntMap(1 << 20);
        for (int i = stream.length - 1; i >= 0; i--) {
            int k = stream[i];
            int l = last.get(k);
            nextUse[i] = l >= 0 ? l : Integer.MAX_VALUE;
            last.put(k, i);
        }
        cachedNext = new IntIntMap(cap);
    }

    private static long enc(int next, int key) {
        return ((long) next << 32) | (key & 0xffffffffL);
    }

    /** stream 의 순서대로 불러야 한다. */
    @Override
    public boolean access(int k) {
        int i = pos++;
        if (stream[i] != k) {
            throw new IllegalStateException("Belady 는 미리 받은 요청 줄 순서대로만 부를 수 있다");
        }
        int nx = nextUse[i];
        int old = cachedNext.get(k);
        if (old != -1) {
            byNext.remove(enc(old, k));
            byNext.add(enc(nx, k));
            cachedNext.put(k, nx);
            return true;
        }
        if (cachedNext.size() == cap) {
            long v = byNext.pollLast();
            cachedNext.remove((int) v);
        }
        byNext.add(enc(nx, k));
        cachedNext.put(k, nx);
        return false;
    }

    @Override
    public String name() {
        return "OPT";
    }
}
