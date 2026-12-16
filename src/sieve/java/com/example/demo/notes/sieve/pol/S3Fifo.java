package com.example.demo.notes.sieve.pol;

import com.example.demo.notes.sieve.common.IntIntMap;

/**
 * S3-FIFO (Yang 외, SOSP '23, Algorithm 1) — SIEVE 저자들의 앞선 알고리즘. 비교용.
 *
 * FIFO 셋: S(작은 큐, 캐시의 10%), M(큰 큐, 나머지), G(유령 큐: 키만, M 만큼).
 * - 적중: freq = min(freq + 1, 3).
 * - 새 객체: G 에 있던 키면 M 의 head, 아니면 S 의 head. freq = 0.
 * - 쫓아낼 때: S 가 10% 이상이면 S 에서, 아니면 M 에서.
 *   S 의 tail: freq &gt; 1 이면 M 으로 옮긴다(M 이 가득이면 M 에서 하나 쫓는다). 아니면 버리고 키만 G 에 적는다.
 *   M 의 tail: freq &gt; 0 이면 freq 를 1 줄여 M 의 head 로 다시 넣고, 0 이면 버린다.
 * 원문 의사코드 그대로 옮겼다. "M 이 가득" = M 이 캐시의 90% 이상.
 */
public final class S3Fifo implements Policy {

    final int cap;
    final int sCap;
    final int mCap;
    final int[] key;
    final int[] newer;
    final int[] older;
    final byte[] freq;
    final boolean[] inS;
    final IntIntMap where;
    final int[] free;
    int freeTop;
    int sHead = -1;
    int sTail = -1;
    int mHead = -1;
    int mTail = -1;
    int sSize;
    int mSize;
    // 유령 큐: 고리 배열 + 키 → 넣은 순번
    final int[] ghost;
    final IntIntMap ghostAt;
    long ghostIns;

    /** S 에서 쫓길 때 freq 가 이 값 이상이면 M 으로 옮긴다. 논문 알고리즘 1은 "freq > 1"(= 2). */
    final int moveAt;

    public S3Fifo(int cap) {
        this(cap, 2);
    }

    public S3Fifo(int cap, int moveAt) {
        this.moveAt = moveAt;
        this.cap = cap;
        this.sCap = Math.max(1, cap / 10);
        this.mCap = cap - sCap;
        key = new int[cap];
        newer = new int[cap];
        older = new int[cap];
        freq = new byte[cap];
        inS = new boolean[cap];
        where = new IntIntMap(cap);
        free = new int[cap];
        for (int i = 0; i < cap; i++) {
            free[i] = cap - 1 - i;
        }
        freeTop = cap;
        ghost = new int[Math.max(1, mCap)];
        ghostAt = new IntIntMap(Math.max(1, mCap));
    }

    @Override
    public boolean access(int k) {
        int i = where.get(k);
        if (i >= 0) {
            if (freq[i] < 3) {
                freq[i]++;
            }
            return true;
        }
        while (sSize + mSize >= cap) {
            if (sSize >= sCap) {
                evictS();
            } else {
                evictM();
            }
        }
        int n = free[--freeTop];
        key[n] = k;
        freq[n] = 0;
        if (ghostAt.get(k) >= 0) {
            ghostAt.remove(k);
            pushM(n);
        } else {
            pushS(n);
        }
        where.put(k, n);
        return false;
    }

    private void evictS() {
        boolean evicted = false;
        while (!evicted && sSize > 0) {
            int t = sTail;
            unlinkS(t);
            if (freq[t] >= moveAt) {
                pushM(t);
                if (mSize >= mCap) {
                    evictM();
                }
            } else {
                toGhost(key[t]);
                where.remove(key[t]);
                free[freeTop++] = t;
                evicted = true;
            }
        }
    }

    private void evictM() {
        boolean evicted = false;
        while (!evicted && mSize > 0) {
            int t = mTail;
            unlinkM(t);
            if (freq[t] > 0) {
                freq[t]--;
                pushM(t);
            } else {
                where.remove(key[t]);
                free[freeTop++] = t;
                evicted = true;
            }
        }
    }

    private void toGhost(int k) {
        int g = ghost.length;
        int slot = (int) (ghostIns % g);
        if (ghostIns >= g) {
            int old = ghost[slot];
            if (ghostAt.get(old) == slot) {
                ghostAt.remove(old);
            }
        }
        ghost[slot] = k;
        ghostAt.put(k, slot);
        ghostIns++;
    }

    private void pushS(int n) {
        inS[n] = true;
        newer[n] = -1;
        older[n] = sHead;
        if (sHead != -1) {
            newer[sHead] = n;
        }
        sHead = n;
        if (sTail == -1) {
            sTail = n;
        }
        sSize++;
    }

    private void pushM(int n) {
        inS[n] = false;
        newer[n] = -1;
        older[n] = mHead;
        if (mHead != -1) {
            newer[mHead] = n;
        }
        mHead = n;
        if (mTail == -1) {
            mTail = n;
        }
        mSize++;
    }

    private void unlinkS(int n) {
        int a = newer[n];
        int b = older[n];
        if (a != -1) {
            older[a] = b;
        } else {
            sHead = b;
        }
        if (b != -1) {
            newer[b] = a;
        } else {
            sTail = a;
        }
        sSize--;
    }

    private void unlinkM(int n) {
        int a = newer[n];
        int b = older[n];
        if (a != -1) {
            older[a] = b;
        } else {
            mHead = b;
        }
        if (b != -1) {
            newer[b] = a;
        } else {
            mTail = a;
        }
        mSize--;
    }

    public boolean contains(int k) {
        return where.get(k) >= 0;
    }

    @Override
    public String name() {
        return "S3-FIFO";
    }
}
