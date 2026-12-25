package com.example.demo.notes.same.gen;

import java.util.Objects;
import lombok.Data;

/** 8-1. @Data 인데 equals 만 손으로 썼다. 경고 문구가 @EqualsAndHashCode 때와 같은가. */
@Data
public class DataEqualsOnly {
    private String name;

    @Override
    public boolean equals(Object o) {
        return o instanceof DataEqualsOnly other && Objects.equals(name, other.name);
    }
}
