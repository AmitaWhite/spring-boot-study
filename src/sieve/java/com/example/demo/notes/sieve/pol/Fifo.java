package com.example.demo.notes.sieve.pol;

import com.example.demo.notes.sieve.common.IntIntMap;

/** FIFO: 먼저 들어온 것을 버린다. 적중해도 아무것도 안 한다. 고리 배열. */
public final class Fifo implements Policy {

    final int cap;
    final int[] key;
    final IntIntMap where;
    int next;
    int size;

    public Fifo(int cap) {
        this.cap = cap;
        key = new int[cap];
        where = new IntIntMap(cap);
    }

    @Override
    public boolean access(int k) {
        if (where.get(k) >= 0) {
            return true;
        }
        if (size == cap) {
            where.remove(key[next]);
        } else {
            size++;
        }
        key[next] = k;
        where.put(k, next);
        next = (next + 1) % cap;
        return false;
    }

    public boolean contains(int k) {
        return where.get(k) >= 0;
    }

    @Override
    public String name() {
        return "FIFO";
    }
}
