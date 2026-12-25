package com.example.demo.notes.resilience.lab;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.SSLContext;

/**
 * 가짜 "외부 API" — 우리 서비스가 호출하는 다른 서버 역할.
 *
 * JDK 에 들어 있는 com.sun.net.httpserver 로 만든다 (의존성 추가 없음).
 * 실험 도중에 성격을 바꿀 수 있다: 느려지기 · 죽기(503) · 멈추기(응답 안 함) · 처리 용량 제한.
 *
 * 연결 수는 "요청을 보낸 쪽의 포트 번호가 몇 가지였나"로 센다.
 * TCP 연결 하나 = (내 IP, 내 포트, 상대 IP, 상대 포트) 이므로, 짧은 실험에서는
 * 서로 다른 클라이언트 포트 수 ≈ 새로 맺은 연결 수다.
 * (OS가 실험 도중 같은 포트를 다시 내주면 조금 적게 셀 수 있다.)
 */
public final class Downstream implements AutoCloseable {

    public enum Mode {
        OK,
        FAIL,
        HANG
    }

    private final HttpServer server;

    /** 요청 하나를 처리하는 데 걸리는 시간 (ms) */
    public volatile int delayMs = 0;
    /** OK: 정상 / FAIL: 바로 503 / HANG: 응답하지 않고 붙잡고 있기 */
    public volatile Mode mode = Mode.OK;
    /** null 이 아니면 동시에 이만큼만 처리하고, 자리를 못 잡으면 503 (과부하 흉내) */
    public volatile Semaphore capacity = null;
    /** capacity 자리를 기다려 주는 최대 시간 (ms) */
    public volatile int queueWaitMs = 0;

    public final AtomicInteger requests = new AtomicInteger();
    public final AtomicInteger served = new AtomicInteger();
    public final AtomicInteger rejected = new AtomicInteger();
    public final AtomicInteger inFlight = new AtomicInteger();
    public final AtomicInteger peakInFlight = new AtomicInteger();
    /** POST /orders 로 실제 "주문이 만들어진" 횟수 */
    public final AtomicInteger orders = new AtomicInteger();

    private final Set<String> idempotencyKeys = ConcurrentHashMap.newKeySet();
    private final Set<Integer> clientPorts = ConcurrentHashMap.newKeySet();

    public Downstream() throws IOException {
        this(null);
    }

    /** ssl 이 있으면 HTTPS 서버로 뜬다 (KeepAliveLab 에서 TLS 비용을 잴 때) */
    public Downstream(SSLContext ssl) throws IOException {
        // backlog 1000: 연결 대기열에서 막히는 일이 없게 넉넉히
        InetSocketAddress addr = new InetSocketAddress("127.0.0.1", 0);
        if (ssl == null) {
            server = HttpServer.create(addr, 1000);
        } else {
            HttpsServer https = HttpsServer.create(addr, 1000);
            https.setHttpsConfigurator(new HttpsConfigurator(ssl));
            server = https;
        }
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", this::handle);
        server.start();
    }

    public int port() {
        return server.getAddress().getPort();
    }

    public String url(String path) {
        return "http://127.0.0.1:" + port() + path;
    }

    public int connections() {
        return clientPorts.size();
    }

    public void resetCounters() {
        requests.set(0);
        served.set(0);
        rejected.set(0);
        // inFlight 는 0 으로 만들지 않는다 — 앞 실험에서 아직 처리 중인 요청이 끝나면서 빼 가기 때문
        peakInFlight.set(inFlight.get());
        orders.set(0);
        idempotencyKeys.clear();
        clientPorts.clear();
    }

    private void handle(HttpExchange ex) throws IOException {
        requests.incrementAndGet();
        clientPorts.add(ex.getRemoteAddress().getPort());
        ex.getRequestBody().readAllBytes();
        int now = inFlight.incrementAndGet();
        peakInFlight.accumulateAndGet(now, Math::max);
        try {
            Mode m = mode;
            if (m == Mode.FAIL) {
                rejected.incrementAndGet();
                send(ex, 503, "down");
                return;
            }
            if (m == Mode.HANG) {
                // 아무 말도 안 하고 붙잡고 있는다. 클라이언트가 끊으면 쓰기에서 에러가 난다.
                sleep(60_000);
                send(ex, 504, "hang");
                return;
            }
            Semaphore cap = capacity;
            if (cap != null && !cap.tryAcquire(queueWaitMs, TimeUnit.MILLISECONDS)) {
                rejected.incrementAndGet();
                send(ex, 503, "busy");
                return;
            }
            try {
                sleep(delayMs);
                if ("POST".equals(ex.getRequestMethod())
                        && ex.getRequestURI().getPath().startsWith("/orders")) {
                    String key = ex.getRequestHeaders().getFirst("Idempotency-Key");
                    // 키가 없으면 매번 새 주문, 키가 있으면 처음 본 키일 때만 새 주문
                    if (key == null || idempotencyKeys.add(key)) {
                        orders.incrementAndGet();
                    }
                }
                served.incrementAndGet();
                send(ex, 200, "ok");
            } finally {
                if (cap != null) {
                    cap.release();
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            inFlight.decrementAndGet();
            ex.close();
        }
    }

    private static void send(HttpExchange ex, int status, String body) {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        try {
            ex.sendResponseHeaders(status, b.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(b);
            }
        } catch (IOException ignored) {
            // 클라이언트가 먼저 끊고 간 경우 (타임아웃) — 실험에서는 정상
        }
    }

    private static void sleep(int ms) throws InterruptedException {
        if (ms > 0) {
            Thread.sleep(ms);
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
