package com.example.demo.notes.tspeed.app.ext;

/** static 플래그를 읽는 계산(7절). */
public final class PricePolicy {

    private PricePolicy() {}

    public static int welcome() {
        return FeatureFlags.newPricing ? 4000 : 4500;
    }
}
