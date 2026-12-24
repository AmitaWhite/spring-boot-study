package com.example.demo.notes.fs;

import org.openjdk.jol.info.ClassLayout;

/**
 * 4절 — 필드가 객체 안 몇 바이트째(OFF)에 놓이는지 JOL로 본다.
 *   ./gradlew -q fsLab -Pmain=Layout
 * fsLab 은 -XX:-RestrictContended 를 켜서 띄운다. 빼면 @Contended 가 조용히 무시된다.
 */
public final class Layout {

    public static void main(String[] args) {
        System.out.println(ClassLayout.parseClass(Fields.Stats.class).toPrintable());
        System.out.println(ClassLayout.parseClass(Fields.PaddedStats.class).toPrintable());
    }

    private Layout() {}
}
