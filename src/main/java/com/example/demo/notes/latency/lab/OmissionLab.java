package com.example.demo.notes.latency.lab;

import com.sun.net.httpserver.HttpServer;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 3. 조정된 누락(coordinated omission) — 부하 생성기가 서버 사정을 봐주면 꼬리가 사라진다.
 *
 * 서버: 일꾼 스레드 1개, 요청 하나에 1ms. 측정 15초째에 한 번 1.5초 동안 멈춘다
 *       (GC 멈춤 · 디스크 지연 같은 "세상이 멈춘" 순간 흉내).
 * 목표 부하: 초당 100건(10ms마다 1건)을 30초 = 3,000건.
 *
 *  닫힌 루프: 연결 하나로 보내고, 응답이 와야 다음을 보낸다(늦으면 따라잡지 않음).
 *            지연 = 응답 시각 - "실제로 보낸" 시각.
 *  열린 루프: 10ms마다 무조건 보낸다(앞 요청을 기다리지 않음).
 *            지연 = 응답 시각 - "보냈어야 할" 시각.
 *  닫힌 루프 + 보정: HdrHistogram 의 recordValueWithExpectedInterval 방식.
 *            간격(10ms)보다 긴 표본 L 이 나오면 L-10ms, L-20ms … 를 빠진 표본으로 채운다.
 */
public final class OmissionLab {

    static final long SERVICE = 1_000_000;          // 1ms
    static final long INTERVAL = 10_000_000;        // 10ms = 초당 100건
    static final int SECONDS = 30;
    static final long STALL_AT = 15_000_000_000L;   // 시작 후 15초
    static final long STALL = 1_500_000_000L;       // 1.5초

    static volatile long stallStart = Long.MAX_VALUE;   // 서버가 멈출 절대 시각(nanoTime)
    static final AtomicLong stalled = new AtomicLong();

    public static void run() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 1024);
        ExecutorService worker = Executors.newSingleThreadExecutor();
        server.setExecutor(worker);
        server.createContext("/", ex -> {
            long now = System.nanoTime();
            if (now >= stallStart && stalled.compareAndSet(0, 1)) {
                Lat.sleep(STALL);                    // 딱 한 번, 서버 전체가 멈춘다
            }
            Lat.spin(SERVICE);
            byte[] body = "ok".getBytes();
            ex.sendResponseHeaders(200, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        server.start();
        URI uri = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/");
        HttpRequest req = HttpRequest.newBuilder(uri).build();
        try (HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
            for (int i = 0; i < 500; i++) {                         // 데우기
                client.send(req, HttpResponse.BodyHandlers.discarding());
            }
            System.out.printf("서버: 일꾼 1개 · 요청당 1ms · 15초째 1.5초 멈춤%n");
            System.out.printf("목표: 10ms마다 1건(초당 100건) × %d초 = %,d건%n%n",
                    SECONDS, SECONDS * 1_000_000_000L / INTERVAL);

            Lat closed = new Lat();
            Lat corrected = new Lat();
            int sent = closedLoop(client, req, closed, corrected);
            Lat open = new Lat();
            openLoop(client, req, open);

            System.out.println(Lat.header());
            System.out.println(closed.row("닫힌 루프"));
            System.out.println(corrected.row("닫힌+보정"));
            System.out.println(open.row("열린 루프"));
            System.out.printf("%n닫힌 루프가 실제로 보낸 요청: %,d건 (목표 %,d건)%n",
                    sent, SECONDS * 1_000_000_000L / INTERVAL);
            System.out.printf("1초 이상 걸린 요청: 닫힌 %d건 · 보정 %d건 · 열린 %d건%n",
                    Math.round(closed.fractionAtLeast(1_000_000_000L) * closed.count()),
                    Math.round(corrected.fractionAtLeast(1_000_000_000L) * corrected.count()),
                    Math.round(open.fractionAtLeast(1_000_000_000L) * open.count()));
        } finally {
            server.stop(0);
            worker.shutdownNow();
        }
    }

    static void arm(long start) {
        stalled.set(0);
        stallStart = start + STALL_AT;
    }

    static int closedLoop(HttpClient client, HttpRequest req, Lat lat, Lat corrected) throws Exception {
        long start = System.nanoTime();
        long end = start + SECONDS * 1_000_000_000L;
        arm(start);
        int sent = 0;
        long next = start;
        while (true) {
            long now = System.nanoTime();
            if (now >= end) {
                break;
            }
            if (now < next) {
                Lat.until(next);                     // 이르면 기다린다
            }
            long t0 = System.nanoTime();
            client.send(req, HttpResponse.BodyHandlers.discarding());
            long l = System.nanoTime() - t0;
            lat.add(l);
            corrected.add(l);
            for (long miss = l - INTERVAL; miss > 0; miss -= INTERVAL) {
                corrected.add(miss);                 // 보내지 못한 요청들이 겪었을 지연
            }
            sent++;
            next += INTERVAL;
            if (next < System.nanoTime()) {
                next = System.nanoTime();            // 늦었으면 따라잡지 않는다(wrk 방식)
            }
        }
        stallStart = Long.MAX_VALUE;
        return sent;
    }

    static void openLoop(HttpClient client, HttpRequest req, Lat lat) throws Exception {
        int total = (int) (SECONDS * 1_000_000_000L / INTERVAL);
        CountDownLatch done = new CountDownLatch(total);
        long start = System.nanoTime();
        arm(start);
        for (int i = 0; i < total; i++) {
            long intended = start + i * INTERVAL;
            Lat.until(intended);
            client.sendAsync(req, HttpResponse.BodyHandlers.discarding())
                    .whenComplete((r, e) -> {
                        lat.add(System.nanoTime() - intended);
                        done.countDown();
                    });
        }
        done.await();
        stallStart = Long.MAX_VALUE;
    }

    private OmissionLab() {
    }
}
