package com.example.demo.notes.resilience.lab;

import io.netty.channel.ChannelOption;
import java.net.HttpURLConnection;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.web.reactive.function.client.WebClient;

/**
 * 실험 2 — 타임아웃은 "무엇을" 재나?
 *
 *  ① 연결 타임아웃 (connect timeout) : TCP 연결이 맺어질 때까지
 *  ② 읽기 타임아웃 (read timeout)    : 소켓에서 "다음 바이트"가 올 때까지
 *  ③ 조금씩 흘리는 서버 앞에서 읽기 타임아웃은 무력하다 — 바이트가 계속 오기만 하면 안 터진다
 *  ④ 그래서 필요한 것: 요청 전체에 대한 마감 시간 (deadline)
 *
 * 모든 타임아웃은 1초로 맞춘다.
 */
public final class TimeoutLab {

    private TimeoutLab() {}

    private static final int T = 1000;

    public static void run() throws Exception {
        System.out.println("모든 타임아웃 = " + T + "ms");
        System.out.println();

        System.out.println("① 연결 단계에서 막힌 서버 (backlog 꽉 참)");
        try (RawServers.Full full = new RawServers.Full()) {
            String u = "http://127.0.0.1:" + full.port() + "/";
            print("HttpURLConnection connect=1s", Probe.watch(10, () -> {
                HttpURLConnection c = open(u);
                c.setConnectTimeout(T);
                return c.getResponseCode();
            }));
            print(
                    "JDK HttpClient connectTimeout=1s",
                    Probe.watch(
                            10,
                            () -> HttpClient.newBuilder()
                                    .connectTimeout(Duration.ofMillis(T))
                                    .build()
                                    .send(get(u).build(), HttpResponse.BodyHandlers.ofString())
                                    .statusCode()));
        }
        System.out.println();

        System.out.println("② 응답을 안 보내는 서버");
        try (ServerSocket bh = RawServers.blackHole()) {
            String u = "http://127.0.0.1:" + bh.getLocalPort() + "/";
            print("HttpURLConnection read=1s", Probe.watch(10, () -> {
                HttpURLConnection c = open(u);
                c.setReadTimeout(T);
                return c.getResponseCode();
            }));
            print(
                    "JDK HttpClient request.timeout=1s",
                    Probe.watch(
                            10,
                            () -> HttpClient.newHttpClient()
                                    .send(
                                            get(u).timeout(Duration.ofMillis(T)).build(),
                                            HttpResponse.BodyHandlers.ofString())
                                    .statusCode()));
            print(
                    "WebClient responseTimeout=1s",
                    Probe.watch(
                            10,
                            () -> webClient(T)
                                    .get()
                                    .uri(u)
                                    .retrieve()
                                    .bodyToMono(String.class)
                                    .block()));
        }
        System.out.println();

        // 본문 20바이트를 500ms 마다 1바이트씩 = 다 받는 데 약 10초
        System.out.println("③-a 헤더는 바로, 본문만 500ms마다 1바이트 (20바이트 ≈ 10초)");
        try (ServerSocket drip = RawServers.drip(false, 20, 500)) {
            dripTests("http://127.0.0.1:" + drip.getLocalPort() + "/");
        }
        System.out.println();

        // 상태줄 · 헤더(83바이트)부터 100ms 마다 1바이트 = 헤더만 8.3초, 본문 4바이트까지 8.7초
        System.out.println("③-b 상태줄·헤더부터 100ms마다 1바이트 (헤더 83바이트 ≈ 8.3초)");
        try (ServerSocket drip = RawServers.drip(true, 4, 100)) {
            dripTests("http://127.0.0.1:" + drip.getLocalPort() + "/");
        }
        System.out.println();

        System.out.println("④ 요청 전체에 마감 시간(deadline)을 건다 — ③-a 서버 상대로");
        try (ServerSocket drip = RawServers.drip(false, 20, 500)) {
            String u = "http://127.0.0.1:" + drip.getLocalPort() + "/";
            HttpClient jdk = HttpClient.newHttpClient();
            print("JDK sendAsync + get(1s) + cancel", Probe.watch(30, () -> {
                CompletableFuture<HttpResponse<String>> f =
                        jdk.sendAsync(get(u).build(), HttpResponse.BodyHandlers.ofString());
                try {
                    return f.get(T, TimeUnit.MILLISECONDS).body();
                } finally {
                    f.cancel(true); // 늦게 끝나는 요청을 끊어서 연결을 돌려받는다
                }
            }));
            print(
                    "WebClient + Mono.timeout(1s)",
                    Probe.watch(
                            30,
                            () -> WebClient.create()
                                    .get()
                                    .uri(u)
                                    .retrieve()
                                    .bodyToMono(String.class)
                                    .timeout(Duration.ofMillis(T))
                                    .block()));
        }
    }

    private static void dripTests(String u) {
        print("HttpURLConnection read=1s", Probe.watch(30, () -> {
            HttpURLConnection c = open(u);
            c.setReadTimeout(T);
            return new String(c.getInputStream().readAllBytes());
        }));
        print(
                "JDK HttpClient request.timeout=1s",
                Probe.watch(
                        30,
                        () -> HttpClient.newHttpClient()
                                .send(
                                        get(u).timeout(Duration.ofMillis(T)).build(),
                                        HttpResponse.BodyHandlers.ofString())
                                .body()));
        print(
                "WebClient responseTimeout=1s",
                Probe.watch(
                        30,
                        () -> webClient(T)
                                .get()
                                .uri(u)
                                .retrieve()
                                .bodyToMono(String.class)
                                .block()));
    }

    static WebClient webClient(int responseTimeoutMs) {
        reactor.netty.http.client.HttpClient http = reactor.netty.http.client.HttpClient.create()
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, T)
                .responseTimeout(Duration.ofMillis(responseTimeoutMs));
        return WebClient.builder()
                .clientConnector(new ReactorClientHttpConnector(http))
                .build();
    }

    static HttpURLConnection open(String u) throws Exception {
        return (HttpURLConnection) URI.create(u).toURL().openConnection();
    }

    static HttpRequest.Builder get(String u) {
        return HttpRequest.newBuilder(URI.create(u));
    }

    static void print(String label, Probe.Result r) {
        System.out.println("  " + r.line(label));
    }
}
