package com.example.demo.notes.dualwrite.lab;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpServer;

/**
 * 가짜 메시지 브로커. POST /publish 로 받은 메시지 ID 를 센다.
 *
 * 받는 즉시 기록하고, delayMs 만큼 쉰 뒤 200 을 돌려준다(네트워크 왕복 + 브로커 저장 시간 흉내).
 * 그래서 "브로커는 받았는데 보낸 쪽은 답을 못 받고 죽는" 틈이 생긴다 — 실제 브로커도 그렇다.
 */
public final class FakeBroker implements AutoCloseable {

    private final HttpServer server;
    private final Map<String, AtomicInteger> counts = new ConcurrentHashMap<>();
    private final List<String> arrival = new ArrayList<>();
    private volatile int delayMs;

    public FakeBroker(int delayMs) throws IOException {
        this.delayMs = delayMs;
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 200);
        server.createContext("/publish", ex -> {
            String id;
            try (InputStream in = ex.getRequestBody()) {
                id = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            counts.computeIfAbsent(id, k -> new AtomicInteger()).incrementAndGet();
            synchronized (arrival) {
                arrival.add(id);
            }
            sleep(this.delayMs);
            ex.sendResponseHeaders(200, -1);
            ex.close();
        });
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.start();
    }

    public int port() {
        return server.getAddress().getPort();
    }

    public void setDelayMs(int delayMs) {
        this.delayMs = delayMs;
    }

    public void clear() {
        counts.clear();
        synchronized (arrival) {
            arrival.clear();
        }
    }

    /** 메시지 ID → 받은 횟수. */
    public Map<String, Integer> received() {
        Map<String, Integer> m = new ConcurrentHashMap<>();
        counts.forEach((k, v) -> m.put(k, v.get()));
        return m;
    }

    /** 받은 순서대로의 메시지 ID (중복 포함). */
    public List<String> arrival() {
        synchronized (arrival) {
            return List.copyOf(arrival);
        }
    }

    private static void sleep(int ms) {
        if (ms <= 0) {
            return;
        }
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
