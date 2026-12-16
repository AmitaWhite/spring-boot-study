package com.example.demo.notes.sieve.pol;

import com.example.demo.notes.sieve.common.IntIntMap;

/**
 * CLOCK (= FIFO-Reinsertion = Second Chance, 논문 각주 5).
 *
 * 고리 배열의 칸 순서가 곧 큐 순서다. hand 는 언제나 가장 오래된 칸(tail)에 있다.
 * visited = 1 인 칸은 0으로 바꾸고 지나간다 — 큐로 보면 "head 로 다시 넣기"와 같다.
 * 0 인 칸을 버리고 그 자리에 새 객체를 넣는다(새 객체도 head 에 들어가는 셈).
 * SIEVE 와 같게 새 객체는 visited = 0 으로 넣는다. 다른 점은 살려 둔 객체가 새 객체와 섞이느냐뿐이다.
 */
public final class Clock implements Policy {

    final int cap;
    final int[] key;
    final boolean[] visited;
    final IntIntMap where;
    int hand;
    int size;

    public Clock(int cap) {
        this.cap = cap;
        key = new int[cap];
        visited = new boolean[cap];
        where = new IntIntMap(cap);
    }

    @Override
    public boolean access(int k) {
        int i = where.get(k);
        if (i >= 0) {
            visited[i] = true;
            return true;
        }
        int slot;
        if (size < cap) {
            slot = size++;
        } else {
            while (visited[hand]) {
                visited[hand] = false;
                hand = (hand + 1) % cap;
            }
            slot = hand;
            where.remove(key[slot]);
            hand = (hand + 1) % cap;
        }
        key[slot] = k;
        visited[slot] = false;
        where.put(k, slot);
        return false;
    }

    public boolean contains(int k) {
        return where.get(k) >= 0;
    }

    @Override
    public String name() {
        return "CLOCK";
    }
}
