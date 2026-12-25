package com.example.demo.notes.same.family;

/** 3절. canEqual 없이 instanceof 만으로 손으로 쓴 equals — 부모와 자식을 한 파일에. */
public class HandPoint {
    final int x;
    final int y;

    public HandPoint(int x, int y) {
        this.x = x;
        this.y = y;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof HandPoint p && x == p.x && y == p.y;
    }

    @Override
    public int hashCode() {
        return 31 * x + y;
    }

    public static class Color extends HandPoint {
        final String color;

        public Color(int x, int y, String color) {
            super(x, y);
            this.color = color;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Color c && super.equals(o) && color.equals(c.color);
        }

        @Override
        public int hashCode() {
            return 31 * super.hashCode() + color.hashCode();
        }
    }
}
