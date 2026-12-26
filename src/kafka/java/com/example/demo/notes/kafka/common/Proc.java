package com.example.demo.notes.kafka.common;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 실험 대상 앱(app/LabApp)을 java 자식 프로세스로 띄운다. Gradle 을 거치지 않으니 신호가 java 에 바로 간다.
 * 출력은 파일로 받는다. Process.destroy() 는 SIGTERM, destroyForcibly() 는 SIGKILL(kill -9) 이다.
 */
public final class Proc {

    /** 앱이 찍은 사건 한 줄: EV|에포크ms|스레드|무엇|파티션|오프셋|키|값|덧붙임 */
    public record Ev(
            long epoch,
            String thread,
            String kind,
            int partition,
            long offset,
            String key,
            String value,
            String extra) {}

    public final String name;
    public final Path log;
    private final Process p;

    private Proc(String name, Path log, Process p) {
        this.name = name;
        this.log = log;
        this.p = p;
    }

    public static Proc start(String name, Path log, List<String> args) {
        try {
            Files.createDirectories(log.getParent());
            List<String> cmd = new ArrayList<>();
            cmd.add(ProcessHandle.current().info().command().orElse("java"));
            cmd.add("-Xmx256m");
            cmd.add("-cp");
            cmd.add(System.getProperty("java.class.path"));
            cmd.add("com.example.demo.notes.kafka.app.LabApp");
            cmd.add("--spring.kafka.bootstrap-servers=" + Box.BOOTSTRAP);
            cmd.add("--lab.name=" + name);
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

    /** 로그 줄을 하나씩 흘려 본다(로그가 수백 MB 여도 메모리에 다 올리지 않는다). */
    public <T> T scan(java.util.function.Function<java.util.stream.Stream<String>, T> f) {
        if (!Files.exists(log)) {
            return f.apply(java.util.stream.Stream.empty());
        }
        try (var st = Files.lines(log, StandardCharsets.UTF_8)) {
            return f.apply(st);
        } catch (IOException | java.io.UncheckedIOException e) {
            throw new IllegalStateException(e);
        }
    }

    public List<String> lines() {
        return scan(st -> st.toList());
    }

    public long countLines(java.util.function.Predicate<String> p) {
        return scan(st -> st.filter(p).count());
    }

    public List<String> firstLines(java.util.function.Predicate<String> p, int n) {
        return scan(st -> st.filter(p).limit(n).toList());
    }

    public List<Ev> events() {
        return scan(st -> st.filter(l -> l.startsWith("EV|"))
                .map(l -> l.split("\\|", 9))
                .filter(f -> f.length == 9)
                .map(f -> new Ev(
                        Long.parseLong(f[1]),
                        f[2],
                        f[3],
                        Integer.parseInt(f[4]),
                        Long.parseLong(f[5]),
                        f[6],
                        f[7],
                        f[8]))
                .toList());
    }

    public long count(String kind) {
        return events().stream().filter(e -> e.kind().equals(kind)).count();
    }

    /** kind 사건이 n 개 이상 될 때까지. 맞으면 true. */
    public boolean awaitCount(String kind, long n, long timeoutMs) {
        long until = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < until) {
            if (count(kind) >= n) {
                return true;
            }
            if (!p.isAlive()) {
                return count(kind) >= n;
            }
            Box.sleep(5);
        }
        return false;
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

    public int waitExit(long timeoutMs) {
        try {
            return p.waitFor(timeoutMs, TimeUnit.MILLISECONDS) ? p.exitValue() : -1;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return -1;
        }
    }

    /** SIGTERM 으로 내리고, 20초 안에 안 내려가면 SIGKILL. */
    public void stop() {
        if (p.isAlive()) {
            p.destroy();
            if (waitExit(20_000) < 0) {
                p.destroyForcibly();
                waitExit(10_000);
            }
        }
    }
}
