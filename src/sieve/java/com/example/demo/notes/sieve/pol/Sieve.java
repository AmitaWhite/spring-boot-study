package com.example.demo.notes.sieve.pol;

import com.example.demo.notes.sieve.common.IntIntMap;

/**
 * SIEVE (Zhang 외, NSDI '24, Algorithm 1).
 *
 * 큐 하나(head = 새것, tail = 오래된 것), 포인터 hand 하나, 객체마다 visited 1비트.
 * - 적중: visited = 1. 그것뿐이다. 객체를 옮기지 않는다.
 * - 미스(가득 참): hand가 가리키는 객체부터(없으면 tail부터) head 쪽으로 가며
 *   visited = 1 이면 0으로 바꾸고 지나가고(제자리에 남는다), 0 인 첫 객체를 버린다.
 *   hand 는 버린 객체의 한 칸 head 쪽에 남는다. head 를 지나면 tail 로 돌아간다.
 * - 새 객체는 head 에 visited = 0 으로 넣는다.
 *
 * 노드는 배열 칸이다: newer[i] = head 쪽 이웃, older[i] = tail 쪽 이웃, 없으면 -1.
 */
public final class Sieve implements Policy {

    final int cap;
    final int[] key;
    final int[] newer;
    final int[] older;
    final boolean[] visited;
    final IntIntMap where;
    int head = -1;
    int tail = -1;
    int hand = -1;
    int size;
    /** hand 가 지나간 칸 수(살려 둔 객체 + 버린 객체). 그림용. */
    public long examined;
    /** hand 가 head 를 지나 tail 로 돌아간 횟수(바퀴). 그림용. */
    public long wraps;

    public Sieve(int cap) {
        this.cap = cap;
        key = new int[cap];
        newer = new int[cap];
        older = new int[cap];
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
        int node;
        if (size == cap) {
            int o = hand;
            if (o == -1) {
                o = tail;
                if (examined > 0) {
                    wraps++;
                }
            }
            while (visited[o]) {
                visited[o] = false;
                examined++;
                o = newer[o];
                if (o == -1) {
                    o = tail;
                    wraps++;
                }
            }
            examined++;
            hand = newer[o];
            unlink(o);
            where.remove(key[o]);
            node = o;
        } else {
            node = size++;
        }
        key[node] = k;
        visited[node] = false;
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

    /** hand 의 위치: tail = 0, head = 1. hand 가 비어 있으면(다음은 tail부터) 0. 칸을 세므로 느리다(그림용). */
    public double handPosition() {
        if (hand == -1 || size == 0) {
            return 0;
        }
        int p = 0;
        for (int o = tail; o != -1 && o != hand; o = newer[o]) {
            p++;
        }
        return (double) p / Math.max(1, size - 1);
    }

    public boolean contains(int k) {
        return where.get(k) >= 0;
    }

    @Override
    public String name() {
        return "SIEVE";
    }
}
