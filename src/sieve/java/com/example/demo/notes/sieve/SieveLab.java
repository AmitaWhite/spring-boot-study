package com.example.demo.notes.sieve;

import com.example.demo.notes.sieve.common.Opt;
import com.example.demo.notes.sieve.sc.CheckLab;
import com.example.demo.notes.sieve.sc.HandLab;
import com.example.demo.notes.sieve.sc.MixLab;
import com.example.demo.notes.sieve.sc.ShiftLab;
import com.example.demo.notes.sieve.sc.SpeedLab;
import com.example.demo.notes.sieve.sc.ZipfLab;

/**
 * docs/notes/sieve 실험의 입구.
 *
 *   ./gradlew -q sieveLab -Pscenario=check    구현 점검(참조 구현과 견주기)
 *   ./gradlew -q sieveLab -Pscenario=zipf     Zipf 적중률 — 크기 · 몰림 · 정책
 *   ./gradlew -q sieveLab -Pscenario=mix      새 키(한 번만 쓰임) · 한 번 훑기 · 되풀이 고리
 *   ./gradlew -q sieveLab -Pscenario=shift    인기 이동 — 창마다의 미스 비율
 *   ./gradlew -q sieveLab -Pscenario=hand     SIEVE hand 의 위치 · 인기 객체 비율
 *   ./gradlew -q sieveLab -Pscenario=speed    여러 스레드 처리량
 *
 * 그 밖의 설정은 -Pargs='--sv.키=값 …'. 각 실험 클래스 맨 위 주석에 옵션이 있다.
 */
public final class SieveLab {

    private SieveLab() {}

    public static void main(String[] args) throws Exception {
        Opt o = new Opt(args);
        String sc = o.str("scenario", "zipf");
        System.out.println("# sieveLab " + sc + " · " + System.getProperty("java.vm.name") + " "
                + System.getProperty("java.version") + " · 논리 CPU "
                + Runtime.getRuntime().availableProcessors()
                + "개 · 최대 힙 " + Runtime.getRuntime().maxMemory() / (1 << 20) + "MB");
        com.example.demo.notes.sieve.sc.SimOpts.apply(o);
        long t0 = System.nanoTime();
        switch (sc) {
            case "check" -> CheckLab.run(o);
            case "zipf" -> ZipfLab.run(o);
            case "mix" -> MixLab.run(o);
            case "shift" -> ShiftLab.run(o);
            case "hand" -> HandLab.run(o);
            case "speed" -> SpeedLab.run(o);
            default -> throw new IllegalArgumentException("모르는 scenario: " + sc);
        }
        System.out.printf("%n걸린 시간 %.0f초%n", (System.nanoTime() - t0) / 1e9);
    }
}
