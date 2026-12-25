package com.example.demo.notes.valid;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import java.util.List;

/**
 * 9-1: 안쪽 객체 · 목록. @Valid 가 붙은 것만 안으로 들어가 본다.
 */
public final class Nested {

    private Nested() {
    }

    public record Address(@NotBlank String city) {
    }

    public record Item(@NotBlank String name, @Min(1) int qty) {
    }

    public record OrderForm(
            Address home,                    // @Valid 없음
            @Valid Address office,           // @Valid 있음
            List<Item> items,                // @Valid 없음
            @Valid List<Item> checkedItems,  // @Valid 있음
            List<@Phone String> phones) {    // 원소에 제약(TYPE_USE)
    }
}
