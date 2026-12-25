package com.example.demo.notes.tspeed.app.ext;

/** static 상태의 예(6절). 테스트가 바꾸고 되돌리지 않으면 다음 테스트로 샌다. */
public final class FeatureFlags {
    public static boolean newPricing = false;

    private FeatureFlags() {}
}
