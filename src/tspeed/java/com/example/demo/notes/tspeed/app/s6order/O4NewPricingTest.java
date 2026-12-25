package com.example.demo.notes.tspeed.app.s6order;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demo.notes.tspeed.app.ext.FeatureFlags;
import com.example.demo.notes.tspeed.app.ext.PricePolicy;
import org.junit.jupiter.api.Test;

/** 새 가격 정책을 켜고 확인한다. static 플래그를 바꾼다. */
class O4NewPricingTest {

    @Test
    void newPrice() {
        FeatureFlags.newPricing = true;
        assertThat(PricePolicy.welcome()).isEqualTo(4000);
    }
}
