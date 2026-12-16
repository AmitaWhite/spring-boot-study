package com.example.demo.notes.sieve.sc;

import com.example.demo.notes.sieve.common.Opt;

/** 모든 시나리오에 공통인 옵션. --sv.s3t=1|2 (S3-FIFO 의 S → M 문턱). */
public final class SimOpts {

    private SimOpts() {
    }

    public static void apply(Opt o) {
        Sim.s3t = o.i("s3t", 2);
        if (Sim.s3t != 2) {
            System.out.println("(S3-FIFO 문턱: freq >= " + Sim.s3t + ")");
        }
    }
}
