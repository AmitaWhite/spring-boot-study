package com.example.demo.notes.deploy.common;

import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;

/**
 * JDK 21 HttpClient (기본 설정 그대로).
 *
 * 이 클라이언트는 실패를 한 번 몰래 다시 보낸다 (jdk.internal.net.http.MultiExchange).
 * - 연결이 거절되면(ConnectException) 메서드와 상관없이 — POST 도 — 한 번 더
 *   (jdk.httpclient.disableRetryConnect 로 끈다).
 * - 풀에서 꺼낸 연결이 이미 끊겨 있었으면 GET · HEAD 만 한 번 더.
 * 바로 다시 보내므로 듣는 소켓이 닫힌 구간은 못 넘는다. 재시도 횟수는 세지 않는다.
 * 원시 소켓(Raw)과 나란히 돌려 "재시도가 무엇을 감추나"를 본다.
 */
public final class Hc {

    private final HttpClient c = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(2))
            .build();

    public Raw.Reply send(int port, String method, String path, int timeoutMs) {
        long t0 = System.nanoTime();
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofMillis(timeoutMs))
                .method(method, HttpRequest.BodyPublishers.noBody())
                .build();
        try {
            HttpResponse<String> r = c.send(req, HttpResponse.BodyHandlers.ofString());
            int s = r.statusCode();
            Res res = s / 100 == 2 ? Res.OK : s == 503 ? Res.S503 : s / 100 == 5 ? Res.S5XX : Res.ERROR;
            return new Raw.Reply(res, s, r.body(), System.nanoTime() - t0, "");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Raw.Reply(Res.ERROR, 0, "", System.nanoTime() - t0, "interrupted");
        } catch (IOException e) {
            long dt = System.nanoTime() - t0;
            Throwable root = e;
            while (root.getCause() != null && root.getCause() != root) {
                root = root.getCause();
            }
            String m = e.getClass().getSimpleName() + ": " + e.getMessage()
                    + (root != e ? " / " + root.getClass().getSimpleName() + ": " + root.getMessage() : "");
            Res r;
            if (e instanceof ConnectException || root instanceof ConnectException) {
                r = Res.REFUSED;
            } else if (e instanceof HttpTimeoutException) {
                r = Res.TIMEOUT;
            } else if (m.contains("reset") || m.contains("Broken pipe")) {
                r = Res.RESET;
            } else if (m.contains("EOF") || m.contains("no bytes") || m.contains("closed")) {
                r = Res.EOF;
            } else {
                r = Res.ERROR;
            }
            return new Raw.Reply(r, 0, "", dt, m);
        }
    }
}
