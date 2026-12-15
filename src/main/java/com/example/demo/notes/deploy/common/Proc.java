package com.example.demo.notes.deploy.common;

import java.io.IOException;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 실험 대상 앱을 java 자식 프로세스로 띄운다.
 *
 * Gradle(bootRun)로 띄우지 않는다: 신호가 Gradle 을 거치면 SIGTERM 이 java 에 늦게 닿거나 안 닿는다.
 * 출력은 파일로 보낸다: 파이프를 안 비우면 버퍼가 차는 순간 앱의 로그 스레드가 멈춘다.
 */
public final class Proc {

    public final Process p;
    public final Path log;
    /** spawn 직전 시각 (nanoTime / epoch ms). */
    public final long spawnNanos;
    public final long spawnMillis;

    private Proc(Process p, Path log, long n, long m) {
        this.p = p;
        this.log = log;
        this.spawnNanos = n;
        this.spawnMillis = m;
    }

    public static String java() {
        return ProcessHandle.current().info().command().orElse("java");
    }

    public static Proc start(List<String> cmd, Path log) {
        try {
            Files.createDirectories(log.getParent());
            ProcessBuilder pb = new ProcessBuilder(cmd).redirectErrorStream(true)
                    .redirectOutput(log.toFile());
            long m = System.currentTimeMillis();
            long n = System.nanoTime();
            return new Proc(pb.start(), log, n, m);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public long pid() {
        return p.pid();
    }

    public String text() {
        try {
            return Files.readString(log, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }

    public List<String> lines() {
        return List.of(text().split("\n"));
    }

    public int count(String needle) {
        int n = 0;
        for (String l : lines()) {
            if (l.contains(needle)) {
                n++;
            }
        }
        return n;
    }

    /** 로그에 needle 이 n 번 찍힐 때까지 기다린다. 프로세스가 죽거나 시간이 지나면 false. */
    public boolean waitCount(String needle, int n, long timeoutMs) {
        long end = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < end) {
            if (count(needle) >= n) {
                return true;
            }
            if (!p.isAlive()) {
                return count(needle) >= n;
            }
            sleep(20);
        }
        return false;
    }

    public boolean waitLog(String needle, long timeoutMs) {
        return waitCount(needle, 1, timeoutMs);
    }

    /** SIGTERM (Process.destroy 는 유닉스에서 SIGTERM). */
    public void term() {
        p.destroy();
    }

    /** SIGKILL. */
    public void kill() {
        p.destroyForcibly();
    }

    /** 종료를 기다려 종료 코드를 돌려준다. 시간 안에 안 끝나면 -1. */
    public int waitExit(long timeoutMs) {
        try {
            return p.waitFor(timeoutMs, TimeUnit.MILLISECONDS) ? p.exitValue() : -1;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return -1;
        }
    }

    /** 앱이 찍은 "EV <epoch ms> 이름 ..." 줄. */
    public record Ev(long ms, String name, String rest) {
    }

    public List<Ev> events() {
        List<Ev> out = new ArrayList<>();
        for (String l : lines()) {
            int i = l.indexOf("EV ");
            if (i < 0) {
                continue;
            }
            String[] f = l.substring(i + 3).split(" ", 3);
            if (f.length >= 2 && f[0].chars().allMatch(Character::isDigit)) {
                out.add(new Ev(Long.parseLong(f[0]), f[1], f.length > 2 ? f[2] : ""));
            }
        }
        return out;
    }

    public static int freePort() {
        try (ServerSocket s = new ServerSocket(0)) {
            int port = s.getLocalPort();
            if (port == 8080) {
                return freePort();
            }
            return port;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** ps 로 RSS(KB). macOS · 리눅스 공통. */
    public long rssKb() {
        try {
            Process ps = new ProcessBuilder("ps", "-o", "rss=", "-p", String.valueOf(pid())).start();
            String s = new String(ps.getInputStream().readAllBytes(), StandardCharsets.US_ASCII).trim();
            ps.waitFor();
            return s.isEmpty() ? -1 : Long.parseLong(s);
        } catch (IOException | InterruptedException | NumberFormatException e) {
            return -1;
        }
    }
}
