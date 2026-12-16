package com.example.demo.notes.sieve.common;

/**
 * int → int 해시 맵 (열린 주소법, 선형 탐색, 지울 때 뒤 칸을 당겨 묘비를 남기지 않는다).
 *
 * 시뮬레이션에서 HashMap&lt;Integer, Integer&gt;의 박싱 비용을 피하려고 쓴다. 정책끼리 같은 맵을 쓰므로
 * 맵 비용이 비교를 흐리지 않는다. 키 Integer.MIN_VALUE 는 빈 칸 표시라 쓰지 못한다. 없으면 -1.
 */
public final class IntIntMap {

    private static final int EMPTY = Integer.MIN_VALUE;
    private int[] keys;
    private int[] vals;
    private int mask;
    private int size;

    public IntIntMap(int expected) {
        int cap = Integer.highestOneBit(Math.max(4, expected * 2) - 1) << 1;
        keys = new int[cap];
        vals = new int[cap];
        mask = cap - 1;
        java.util.Arrays.fill(keys, EMPTY);
    }

    private static int mix(int k) {
        int h = k * 0x9E3779B9;
        return h ^ (h >>> 16);
    }

    public int get(int k) {
        int i = mix(k) & mask;
        while (true) {
            int c = keys[i];
            if (c == k) {
                return vals[i];
            }
            if (c == EMPTY) {
                return -1;
            }
            i = (i + 1) & mask;
        }
    }

    public void put(int k, int v) {
        if ((size + 1) * 2 > keys.length) {
            grow();
        }
        int i = mix(k) & mask;
        while (true) {
            int c = keys[i];
            if (c == k) {
                vals[i] = v;
                return;
            }
            if (c == EMPTY) {
                keys[i] = k;
                vals[i] = v;
                size++;
                return;
            }
            i = (i + 1) & mask;
        }
    }

    public void remove(int k) {
        int i = mix(k) & mask;
        while (true) {
            int c = keys[i];
            if (c == EMPTY) {
                return;
            }
            if (c == k) {
                break;
            }
            i = (i + 1) & mask;
        }
        // 뒤에 이어진 칸을 당긴다(backward shift)
        int j = i;
        while (true) {
            j = (j + 1) & mask;
            int c = keys[j];
            if (c == EMPTY) {
                break;
            }
            int home = mix(c) & mask;
            boolean between = i <= j ? (i < home && home <= j) : (i < home || home <= j);
            if (!between) {
                keys[i] = c;
                vals[i] = vals[j];
                i = j;
            }
        }
        keys[i] = EMPTY;
        size--;
    }

    public int size() {
        return size;
    }

    private void grow() {
        int[] ok = keys;
        int[] ov = vals;
        keys = new int[ok.length * 2];
        vals = new int[ok.length * 2];
        mask = keys.length - 1;
        java.util.Arrays.fill(keys, EMPTY);
        size = 0;
        for (int i = 0; i < ok.length; i++) {
            if (ok[i] != EMPTY) {
                put(ok[i], ov[i]);
            }
        }
    }
}
