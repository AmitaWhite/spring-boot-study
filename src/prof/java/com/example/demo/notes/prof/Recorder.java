package com.example.demo.notes.prof;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import jdk.jfr.Configuration;
import jdk.jfr.Recording;

/**
 * 예열이 끝난 라운드부터만 프로파일을 기록한다.
 * JVM 시작부터 기록하면 인터프리터 · C1 구간(1라운드가 5라운드의 4배)이 섞여서,
 * 예열 뒤에 잰 시간과 비교할 수 없다.
 *
 *   -Dprof.rec=jfr     JFR(settings=profile)을 코드에서 시작 · 멈춤
 *   -Dprof.rec=ap-cpu  async-profiler를 asprof로 자기 프로세스에 붙인다 (ap-wall도)
 *   -Dprof.out=파일    결과 파일 (.jfr · .html · .collapsed)
 *   -Dprof.sock0=true  JFR jdk.SocketRead 문턱을 0으로 (4-4절)
 *   -Dprof.mon0=true   JFR jdk.JavaMonitorEnter 문턱을 0으로 (5-2절)
 * build.gradle 의 -Pjfr · -Pap · -Pout · -Psock0 이 이 값들을 넘긴다.
 */
final class Recorder {

    static final String MODE = System.getProperty("prof.rec", "");
    static final String OUT = System.getProperty("prof.out", "build/prof/profile");
    static final String ASPROF = System.getProperty("prof.asprof", "build/tools/async-profiler-4.6-macos/bin/asprof");

    private static Recording jfr;
    private static boolean on;

    static boolean active() {
        return !MODE.isEmpty();
    }

    /** 프로파일할 때는 라운드를 늘린다: 앞 warm 라운드는 기록하지 않고, 그 뒤 rec 라운드만 기록한다. */
    static int rounds(int normal, int warm, int rec) {
        return active() ? warm + rec : normal;
    }

    /**
     * 라운드 시작마다 부른다(시간을 재기 전에).
     * round == 1 이면 프로파일러를 한 번 켰다 끈다. JFR은 처음 켤 때 자기 코드를 싣고 컴파일하느라
     * CPU를 수 초 쓰고(실측: 기록 첫 라운드 CPU 0.9초 → 5.1초), async-profiler도 처음 붙을 때 라이브러리를 싣는다.
     * 그 비용이 기록 구간에 들어가지 않게, 시간을 재지 않는 이 자리에서 미리 치른다.
     * round == warm + 1 이면 진짜 기록을 켠다.
     */
    static void round(int round, int warm) {
        if (!active()) return;
        if (round == 1) preload();
        if (on || round != warm + 1) return;
        try {
            if (MODE.equals("jfr")) {
                jfr = new Recording(Configuration.getConfiguration("profile"));
                if (Boolean.getBoolean("prof.sock0")) {
                    jfr.enable("jdk.SocketRead").withThreshold(Duration.ZERO);
                }
                if (Boolean.getBoolean("prof.mon0")) { // 5-2절: synchronized 대기를 문턱 없이
                    jfr.enable("jdk.JavaMonitorEnter").withThreshold(Duration.ZERO);
                }
                jfr.start();
            } else if (MODE.startsWith("ap-")) {
                asprof("start", "-e", MODE.substring(3));
            } else {
                throw new IllegalArgumentException("prof.rec: jfr · ap-cpu · ap-wall");
            }
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        on = true;
        System.out.printf(
                "  — %d라운드부터 기록 (%s → %s)%n", round, MODE, Path.of(OUT).getFileName());
    }

    private static void preload() {
        try {
            if (MODE.equals("jfr")) {
                try (Recording r = new Recording(Configuration.getConfiguration("profile"))) {
                    r.start();
                    Thread.sleep(200);
                    r.stop();
                }
            } else if (MODE.startsWith("ap-")) {
                asprof("status");
            }
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    /** 시나리오가 끝나면 부른다. */
    static void stop() {
        if (!on) return;
        try {
            if (jfr != null) {
                jfr.stop();
                jfr.dump(Path.of(OUT));
                jfr.close();
            } else {
                String fmt = OUT.endsWith(".collapsed") ? "collapsed" : "flamegraph";
                asprof("stop", "-o", fmt, "-f", Path.of(OUT).toAbsolutePath().toString());
            }
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        on = false;
        System.out.println("  — 기록 끝");
    }

    private static void asprof(String... args) throws IOException, InterruptedException {
        List<String> cmd = new ArrayList<>(List.of(ASPROF));
        cmd.addAll(List.of(args));
        cmd.add(String.valueOf(ProcessHandle.current().pid()));
        Path.of(OUT).toAbsolutePath().getParent().toFile().mkdirs();
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String log = new String(p.getInputStream().readAllBytes()).trim();
        if (p.waitFor() != 0) throw new IllegalStateException("asprof 실패: " + log);
    }
}
