package com.example.demo.notes.dualwrite.common;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/** 가짜 브로커로 메시지 한 건을 보낸다. 브로커가 "받았다"고 답할 때까지 기다린다. */
public final class BrokerClient {

    private final HttpClient http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(2))
            .build();
    private final URI uri;

    public BrokerClient(int port) {
        this.uri = URI.create("http://127.0.0.1:" + port + "/publish");
    }

    public void publish(String messageId) {
        HttpRequest req = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(5))
                .POST(HttpRequest.BodyPublishers.ofString(messageId))
                .build();
        try {
            HttpResponse<Void> res = http.send(req, HttpResponse.BodyHandlers.discarding());
            if (res.statusCode() != 200) {
                throw new IllegalStateException("브로커 응답 " + res.statusCode());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (java.io.IOException e) {
            throw new IllegalStateException("브로커 전송 실패", e);
        }
    }
}
