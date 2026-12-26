package com.example.demo.notes.redis;

import io.lettuce.core.api.async.RedisAsyncCommands;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;

/**
 * 옆 연결에서 정해진 간격마다 GET 을 보내는 탐침(열린 루프).
 * 앞 GET 이 늦어져도 다음 GET 을 미루지 않고, 지연은 "보냈어야 할 시각"부터 잰다.
 */
final class Probe implements AutoCloseable {

    private final RedisAsyncCommands<String, String> cmd;
    private final long periodNs;
    private final long[] sent = new long[400_000];
    private final long[] done = new long[400_000];
    private final AtomicInteger n = new AtomicInteger();
    private volatile boolean stop;
    private final Thread thread;

    Probe(RedisAsyncCommands<String, String> cmd, long periodMicros) {
        this.cmd = cmd;
        this.periodNs = periodMicros * 1_000;
        this.thread = new Thread(this::run, "probe");
        thread.setDaemon(true);
        thread.start();
    }

    private void run() {
        long next = System.nanoTime();
        while (!stop) {
            long wait = next - System.nanoTime();
            if (wait > 0) LockSupport.parkNanos(wait);
            int i = n.getAndIncrement();
            if (i >= sent.length) return;
            sent[i] = next;
            cmd.get("probe").whenComplete((v, e) -> done[i] = System.nanoTime());
            next += periodNs;
        }
    }

    /** 보내기를 멈추고 이미 보낸 GET 의 답을 모두 기다린다. */
    @Override
    public void close() throws InterruptedException {
        stop = true;
        thread.join();
        int count = Math.min(n.get(), sent.length);
        long deadline = System.nanoTime() + 120_000_000_000L;
        for (int i = 0; i < count; i++) {
            while (done[i] == 0 && System.nanoTime() < deadline) Thread.sleep(1);
        }
    }

    /** [from, to) 사이에 보내기로 한 GET 들의 지연. */
    Stats window(long from, long to) {
        int count = Math.min(n.get(), sent.length);
        double[] lat = new double[count];
        int k = 0;
        for (int i = 0; i < count; i++) {
            if (sent[i] >= from && sent[i] < to && done[i] != 0) lat[k++] = (done[i] - sent[i]) / 1e6;
        }
        return new Stats(Arrays.copyOf(lat, k));
    }

    record Stats(double[] ms) {
        Stats {
            Arrays.sort(ms);
        }

        int count() {
            return ms.length;
        }

        double p(double q) {
            if (ms.length == 0) return Double.NaN;
            return ms[Math.min(ms.length - 1, (int) Math.ceil(q * ms.length) - 1)];
        }

        double max() {
            return ms.length == 0 ? Double.NaN : ms[ms.length - 1];
        }

        String line() {
            return String.format("GET %,5d개  p50 %8.2fms  max %8.2fms", count(), p(0.5), max());
        }
    }
}
