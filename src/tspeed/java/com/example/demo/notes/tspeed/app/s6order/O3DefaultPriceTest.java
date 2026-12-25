package com.example.demo.notes.tspeed.app.s6order;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demo.notes.tspeed.app.ext.PricePolicy;
import org.junit.jupiter.api.Test;

/** Spring 없는 단위 테스트. 기본 가격은 4500. */
class O3DefaultPriceTest {

    @Test
    void defaultPrice() {
        assertThat(PricePolicy.welcome()).isEqualTo(4500);
    }
}
