package com.example.demo.notes.sched.common;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

/**
 * 실험 대상 앱(SchedApp)을 java 자식 프로세스로 띄운다. Gradle 을 거치지 않으니 신호가 java 에 바로 간다.
 * 출력은 파일로 받는다(파이프를 안 비우면 버퍼가 차서 앱의 로그 스레드가 멈춘다).
 *
 * Process.destroy() 는 SIGTERM, destroyForcibly() 는 SIGKILL 이다(유닉스).
 */
public final class Proc {

    /** 앱이 찍은 사건 한 줄. ms 는 앱이 정한 기준(t0)부터. */
    public record Ev(long epoch, long ms, String thread, String server, String job, int round, String what) {}

    public final String name;
    public final Path log;
    private final Process p;

    private Proc(String name, Path log, Process p) {
        this.name = name;
        this.log = log;
        this.p = p;
    }

    public static Proc start(String name, Path log, List<String> args) {
        return start(name, log, List.of(), args);
    }

    /** jvmArgs 는 java 와 -cp 사이에 들어간다(예: -Duser.timezone=UTC). */
    public static Proc start(String name, Path log, List<String> jvmArgs, List<String> args) {
        try {
            Files.createDirectories(log.getParent());
            List<String> cmd = new ArrayList<>();
            cmd.add(ProcessHandle.current().info().command().orElse("java"));
            cmd.addAll(jvmArgs);
            cmd.add("-cp");
            cmd.add(System.getProperty("java.class.path"));
            cmd.add("com.example.demo.notes.sched.app.SchedApp");
            cmd.add("--spring.main.keep-alive=true");
            cmd.addAll(args);
            Process p = new ProcessBuilder(cmd)
                    .redirectErrorStream(true)
                    .redirectOutput(log.toFile())
                    .start();
            return new Proc(name, log, p);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public String raw() {
        try {
            return Files.exists(log) ? Files.readString(log, StandardCharsets.UTF_8) : "";
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public List<Ev> events() {
        List<Ev> out = new ArrayList<>();
        for (String l : raw().split("\n")) {
            if (l.startsWith("EV|")) {
                String[] f = l.split("\\|", 8);
                if (f.length == 8) {
                    out.add(new Ev(
                            Long.parseLong(f[1]),
                            Long.parseLong(f[2]),
                            f[3],
                            f[4],
                            f[5],
                            Integer.parseInt(f[6]),
                            f[7]));
                }
            }
        }
        return out;
    }

    public List<String> infos() {
        List<String> out = new ArrayList<>();
        for (String l : raw().split("\n")) {
            if (l.startsWith("INFO|")) {
                out.add(l.substring(5));
            }
        }
        return out;
    }

    /** 조건이 맞을 때까지 10ms 마다 본다. 맞으면 true. */
    public boolean await(Predicate<List<Ev>> cond, long timeoutMs) {
        long until = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < until) {
            if (cond.test(events())) {
                return true;
            }
            if (!p.isAlive()) {
                return cond.test(events());
            }
            Box.sleep(10);
        }
        return false;
    }

    public boolean has(String job, String whatPrefix) {
        return events().stream().anyMatch(e -> e.job().equals(job) && e.what().startsWith(whatPrefix));
    }

    public long pid() {
        return p.pid();
    }

    public boolean alive() {
        return p.isAlive();
    }

    public void term() {
        p.destroy();
    }

    public void kill() {
        p.destroyForcibly();
    }

    /** 끝날 때까지 기다려 종료 코드. 시간 안에 안 끝나면 -1. */
    public int waitExit(long timeoutMs) {
        try {
            return p.waitFor(timeoutMs, TimeUnit.MILLISECONDS) ? p.exitValue() : -1;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return -1;
        }
    }

    /** 실험이 끝난 뒤 남은 프로세스를 정리한다. */
    public void ensureDead() {
        if (p.isAlive()) {
            p.destroyForcibly();
            waitExit(10_000);
        }
    }
}
