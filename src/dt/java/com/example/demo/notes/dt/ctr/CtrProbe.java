package com.example.demo.notes.dt.ctr;

import java.time.Instant;
import java.util.TimeZone;

/**
 * 4-2 · 6-1절: 컨테이너 안 JVM 의 기본 시간대와 Instant.now() 의 자릿수.
 *
 * 의존성이 없는 파일 하나라 컨테이너 안에서 소스 그대로 돌린다(runbook 「컨테이너 JVM」).
 *   docker run --rm --pull=never -v "$PWD/src/dt/java/com/example/demo/notes/dt/ctr:/w:ro" \
 *     eclipse-temurin:21-jdk java /w/CtrProbe.java
 */
public final class CtrProbe {

    private CtrProbe() {
    }

    public static void main(String[] args) {
        System.out.println(System.getProperty("os.name") + " · " + System.getProperty("java.vm.vendor") + " "
                + System.getProperty("java.version"));
        System.out.println("TZ=" + System.getenv("TZ") + " · user.timezone=" + System.getProperty("user.timezone")
                + " · 기본 시간대 " + TimeZone.getDefault().getID());
        System.out.println("Instant.now() 10만 번 중 마이크로초 아래(ns)가 0 이 아닌 것");
        for (int r = 1; r <= 3; r++) {
            int non = 0;
            for (int i = 0; i < 100_000; i++) {
                if (Instant.now().getNano() % 1000 != 0) {
                    non++;
                }
            }
            System.out.println("   " + r + "회 " + non + " / 100000");
        }
    }
}
