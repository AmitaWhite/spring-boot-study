package com.example.demo.notes.same.proxy;

/** 5-2. canEqual 은 protected 라 같은 패키지에서 부른다. */
public final class Probe {
    private Probe() {}

    /** a.canEqual(b) */
    public static boolean canEqual(Item a, Object b) {
        return a.canEqual(b);
    }
}
