package com.example.demo.notes.resilience.lab;

import java.net.HttpURLConnection;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.function.Function;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.reactive.function.client.WebClient;

/**
 * 실험 1 — 아무 설정 없이 만든 HTTP 클라이언트는 얼마나 기다리나?
 *
 * 두 종류의 고장 난 서버를 부른다.
 *  (가) 연결 단계에서 막힘: backlog 가 꽉 차서 SYN 이 무시된다
 *  (나) 응답 단계에서 막힘: 연결 · 요청까지는 되는데 응답이 안 온다
 *
 * 클라이언트마다 기본 설정 그대로 호출하고, waitSec 초 동안 끝나는지 지켜본다.
 */
public final class DefaultsLab {

    private DefaultsLab() {}

    public static void run(int waitSec) throws Exception {
        ClientHttpRequestFactory bootDefault =
                ClientHttpRequestFactoryBuilder.detect().build();
        System.out.println(
                "Spring Boot 가 이 클래스패스에서 고르는 요청 팩토리: " + bootDefault.getClass().getSimpleName());
        System.out.println("RestClient.create() 가 쓰는 요청 팩토리:        " + factoryOf(RestClient.create()));
        System.out.println();

        Map<String, Function<String, Callable<?>>> clients = new LinkedHashMap<>();
        clients.put("HttpURLConnection", u -> () -> {
            HttpURLConnection c = (HttpURLConnection) URI.create(u).toURL().openConnection();
            return c.getResponseCode();
        });
        HttpClient jdk = HttpClient.newHttpClient();
        clients.put(
                "JDK HttpClient",
                u -> () -> jdk.send(HttpRequest.newBuilder(URI.create(u)).build(), HttpResponse.BodyHandlers.ofString())
                        .statusCode());
        RestClient rc = RestClient.create();
        clients.put("RestClient.create()", u -> () -> rc.get().uri(u).retrieve().body(String.class));
        RestTemplate rt = new RestTemplate();
        clients.put("new RestTemplate()", u -> () -> rt.getForObject(u, String.class));
        RestClient boot = RestClient.builder().requestFactory(bootDefault).build();
        clients.put(
                "RestClient + Boot 기본 팩토리",
                u -> () -> boot.get().uri(u).retrieve().body(String.class));
        WebClient wc = WebClient.create();
        clients.put(
                "WebClient.create()",
                u -> () -> wc.get().uri(u).retrieve().bodyToMono(String.class).block());

        System.out.println("(가) 연결 단계에서 막힌 서버 — backlog 꽉 참, " + waitSec + "초 관찰");
        try (RawServers.Full full = new RawServers.Full()) {
            System.out.println("    (backlog 를 채운 연결 " + full.fillers.size() + "개)");
            String u = "http://127.0.0.1:" + full.port() + "/";
            runAll(clients, u, waitSec);
        }
        System.out.println();
        System.out.println("(나) 응답 단계에서 막힌 서버 — 응답을 안 보냄, " + waitSec + "초 관찰");
        try (ServerSocket bh = RawServers.blackHole()) {
            String u = "http://127.0.0.1:" + bh.getLocalPort() + "/";
            runAll(clients, u, waitSec);
        }
    }

    private static void runAll(Map<String, Function<String, Callable<?>>> clients, String url, int waitSec)
            throws InterruptedException {
        // 전부 동시에 출발시켜야 실험 시간이 waitSec 하나로 끝난다
        Map<String, java.util.concurrent.CompletableFuture<Probe.Result>> fs = new LinkedHashMap<>();
        clients.forEach((name, mk) -> fs.put(
                name,
                java.util.concurrent.CompletableFuture.supplyAsync(
                        () -> Probe.watch(waitSec, mk.apply(url)),
                        r -> Thread.ofVirtual().start(r))));
        fs.forEach((name, f) -> System.out.println("  " + f.join().line(name)));
    }

    static String factoryOf(RestClient client) {
        try {
            var f = client.getClass().getDeclaredField("clientRequestFactory");
            f.setAccessible(true);
            return f.get(client).getClass().getSimpleName();
        } catch (ReflectiveOperationException e) {
            return "(알 수 없음)";
        }
    }
}
