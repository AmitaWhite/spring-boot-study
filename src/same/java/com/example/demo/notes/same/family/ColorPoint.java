package com.example.demo.notes.same.family;

import lombok.EqualsAndHashCode;

/** 3절. Point 에 색을 더한 자식. */
@EqualsAndHashCode(callSuper = true)
public class ColorPoint extends Point {
    private final String color;

    public ColorPoint(int x, int y, String color) {
        super(x, y);
        this.color = color;
    }
}
