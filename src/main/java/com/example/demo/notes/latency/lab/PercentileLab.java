package com.example.demo.notes.latency.lab;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 1. 평균은 꼬리를 숨긴다 · 2. 꼬리는 팬아웃에서 커진다.
 *
 * 가짜 백엔드: 요청의 98%는 약 1ms, 2%는 50ms 걸린다(GC · 디스크 · 잠금 같은 드문 지연 흉내).
 *  (A) 이 백엔드를 HTTP로 5,000번 차례로 불러 평균과 백분위수를 비교한다.
 *  (B) 페이지 하나가 백엔드를 N번 "동시에" 부르고 전부 기다린다(팬아웃).
 *      N이 커지면 페이지가 느린 호출 하나를 만날 확률 1 - 0.98^N 이 커진다.
 */
public final class PercentileLab {

    static final long FAST = 1_000_000; // 1ms
    static final long SLOW = 50_000_000; // 50ms
    static final double SLOW_RATE = 0.02; // 2%

    static long draw() {
        return ThreadLocalRandom.current().nextDouble() < SLOW_RATE ? SLOW : FAST;
    }

    public static void run() throws Exception {
        partA();
        partB();
    }

    static void partA() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 128);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/", ex -> {
            Lat.sleep(draw());
            byte[] body = "ok".getBytes();
            ex.sendResponseHeaders(200, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        server.start();
        try (HttpClient client =
                HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
            URI uri = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/");
            HttpRequest req = HttpRequest.newBuilder(uri).build();
            for (int i = 0; i < 300; i++) { // 데우기(JIT · 연결)
                client.send(req, HttpResponse.BodyHandlers.ofString());
            }
            Lat lat = new Lat(5000);
            for (int i = 0; i < 5000; i++) {
                long t0 = System.nanoTime();
                client.send(req, HttpResponse.BodyHandlers.ofString());
                lat.add(System.nanoTime() - t0);
            }
            System.out.println("(A) HTTP 5,000번 차례로 — 백엔드는 98% 1ms · 2% 50ms");
            System.out.println(Lat.header());
            System.out.println(lat.row("HTTP"));
            double mean = lat.mean();
            System.out.printf("    50ms 이상 걸린 비율: %.2f%%%n", lat.fractionAtLeast(SLOW) * 100);
            System.out.printf(
                    "    평균 ±1ms(%.2f~%.2fms)에 끝난 비율: %.2f%%%n",
                    (mean - 1e6) / 1e6,
                    (mean + 1e6) / 1e6,
                    lat.fractionBetween((long) mean - 1_000_000, (long) mean + 1_000_000) * 100);
            System.out.printf("    4ms~50ms 사이에 끝난 비율: %.2f%%%n", lat.fractionBetween(4_000_000, SLOW) * 100);
        } finally {
            server.stop(0);
        }
    }

    static void partB() throws Exception {
        System.out.println();
        System.out.println("(B) 팬아웃 — 페이지 300개, 각각 백엔드를 N번 동시에 부르고 전부 기다림");
        System.out.println(Lat.pad("N", 6)
                + Lat.lpad("p50", 8)
                + Lat.lpad("p90", 9)
                + Lat.lpad("p99", 9)
                + Lat.lpad("50ms+ 페이지", 14)
                + Lat.lpad("1-0.98^N", 10));
        try (var vt = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int warm = 0; warm < 50; warm++) {
                page(vt, 20);
            }
            for (int fan : new int[] {1, 5, 20, 100}) {
                int pages = 300;
                Lat lat = new Lat(pages);
                for (int p = 0; p < pages; p++) {
                    lat.add(page(vt, fan));
                }
                System.out.printf(
                        "%-6d%8s %8s %8s %13.1f%% %9.1f%%%n",
                        fan,
                        Lat.ms(lat.pct(50)),
                        Lat.ms(lat.pct(90)),
                        Lat.ms(lat.pct(99)),
                        lat.fractionAtLeast(SLOW) * 100,
                        (1 - Math.pow(1 - SLOW_RATE, fan)) * 100);
            }
        }
    }

    /** 백엔드를 fan 번 동시에 부르고, 마지막 응답까지 걸린 시간. */
    static long page(java.util.concurrent.ExecutorService vt, int fan) throws Exception {
        long t0 = System.nanoTime();
        List<java.util.concurrent.Future<?>> fs = new ArrayList<>(fan);
        for (int i = 0; i < fan; i++) {
            fs.add(vt.submit(() -> Lat.sleep(draw())));
        }
        for (var f : fs) {
            f.get();
        }
        return System.nanoTime() - t0;
    }

    private PercentileLab() {}
}
