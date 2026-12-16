package com.example.demo.notes.sieve.pol;

/** 교체 정책 하나. 크기는 객체 개수(모든 객체 크기가 같다고 본다 — 논문 4.2절과 같은 가정). */
public interface Policy {

    /** 요청 하나. 있으면 true(적중), 없으면 넣고 false(미스). */
    boolean access(int key);

    String name();
}
