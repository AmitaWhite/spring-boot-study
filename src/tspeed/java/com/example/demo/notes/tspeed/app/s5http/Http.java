package com.example.demo.notes.tspeed.app.s5http;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

/** 실제 HTTP 로 가입 요청을 보낸다(RANDOM_PORT 로 뜬 Tomcat 에). */
final class Http {

    private static final HttpClient client = HttpClient.newHttpClient();

    private Http() {}

    static int join(int port, String email) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/members"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"email\":\"" + email + "\",\"name\":\"n\"}"))
                .build();
        return client.send(req, HttpResponse.BodyHandlers.ofString()).statusCode();
    }

    static String count(int port) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/members/count"))
                .GET()
                .build();
        return client.send(req, HttpResponse.BodyHandlers.ofString()).body();
    }
}
