package com.example.demo.notes.same.family;

import lombok.EqualsAndHashCode;

/** 3절. canEqual 이 있는 부모. */
@EqualsAndHashCode
public class Point {
    private final int x;
    private final int y;

    public Point(int x, int y) {
        this.x = x;
        this.y = y;
    }
}
