package com.example.demo.notes.sieve.sc;

import java.util.List;
import java.util.function.IntFunction;

import com.example.demo.notes.sieve.pol.Belady;
import com.example.demo.notes.sieve.pol.CaffeinePol;
import com.example.demo.notes.sieve.pol.Clock;
import com.example.demo.notes.sieve.pol.Fifo;
import com.example.demo.notes.sieve.pol.Lru;
import com.example.demo.notes.sieve.pol.Policy;
import com.example.demo.notes.sieve.pol.S3Fifo;
import com.example.demo.notes.sieve.pol.Sieve;

/** 시뮬레이션 공통: 정책 만들기, 요청 줄 흘려보내기. */
final class Sim {

    private Sim() {
    }

    /** 표에 늘어놓는 순서. OPT 는 미래를 아는 기준선. */
    static final List<String> ALL = List.of("OPT", "FIFO", "LRU", "CLOCK", "SIEVE", "S3-FIFO", "Caffeine");

    /** S3-FIFO 의 S → M 문턱(--sv.s3t). 기본 2 = 논문 알고리즘 1의 freq > 1. */
    static int s3t = 2;

    static Policy make(String name, int cap, int[] stream) {
        return switch (name) {
            case "OPT" -> new Belady(cap, stream);
            case "FIFO" -> new Fifo(cap);
            case "LRU" -> new Lru(cap);
            case "CLOCK" -> new Clock(cap);
            case "SIEVE" -> new Sieve(cap);
            case "S3-FIFO" -> new S3Fifo(cap, s3t);
            case "Caffeine" -> new CaffeinePol(cap);
            default -> throw new IllegalArgumentException(name);
        };
    }

    static IntFunction<Policy> factory(String name, int[] stream) {
        return cap -> make(name, cap, stream);
    }

    /**
     * 요청 줄을 처음부터 끝까지 흘리고, warm 번째 요청부터 skip[i] 가 아닌 요청의 미스 비율(%)을 돌려준다.
     * (OPT 때문에 줄은 언제나 처음부터 흘린다.)
     */
    static double missPct(Policy p, int[] st, int warm, boolean[] skip) {
        long miss = 0;
        long n = 0;
        for (int i = 0; i < st.length; i++) {
            boolean hit = p.access(st[i]);
            if (i >= warm && (skip == null || !skip[i])) {
                n++;
                if (!hit) {
                    miss++;
                }
            }
        }
        return 100.0 * miss / Math.max(1, n);
    }
}
