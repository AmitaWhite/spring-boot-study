package com.example.demo.notes.sieve.pol;

import com.example.demo.notes.sieve.common.IntIntMap;

/** LRU: 적중하면 head 로 옮기고, tail 을 버린다. SIEVE 와 같은 배열 연결 리스트 · 같은 맵. */
public final class Lru implements Policy {

    final int cap;
    final int[] key;
    final int[] newer;
    final int[] older;
    final IntIntMap where;
    int head = -1;
    int tail = -1;
    int size;

    public Lru(int cap) {
        this.cap = cap;
        key = new int[cap];
        newer = new int[cap];
        older = new int[cap];
        where = new IntIntMap(cap);
    }

    @Override
    public boolean access(int k) {
        int i = where.get(k);
        if (i >= 0) {
            if (i != head) {
                unlink(i);
                pushHead(i);
            }
            return true;
        }
        int node;
        if (size == cap) {
            node = tail;
            unlink(node);
            where.remove(key[node]);
        } else {
            node = size++;
        }
        key[node] = k;
        pushHead(node);
        where.put(k, node);
        return false;
    }

    private void pushHead(int n) {
        newer[n] = -1;
        older[n] = head;
        if (head != -1) {
            newer[head] = n;
        }
        head = n;
        if (tail == -1) {
            tail = n;
        }
    }

    private void unlink(int n) {
        int a = newer[n];
        int b = older[n];
        if (a != -1) {
            older[a] = b;
        } else {
            head = b;
        }
        if (b != -1) {
            newer[b] = a;
        } else {
            tail = a;
        }
    }

    public boolean contains(int k) {
        return where.get(k) >= 0;
    }

    @Override
    public String name() {
        return "LRU";
    }
}
