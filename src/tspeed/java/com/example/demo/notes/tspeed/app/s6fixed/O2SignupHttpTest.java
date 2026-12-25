package com.example.demo.notes.tspeed.app.s6fixed;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demo.notes.tspeed.app.member.MemberRepository;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;

/** 실제 HTTP 로 가입한다. 테스트의 @Transactional 을 빼고, 커밋된 행은 직접 지운다. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class O2SignupHttpTest {

    @LocalServerPort
    int port;

    @Autowired
    MemberRepository members;

    @AfterEach
    void cleanUp() {
        members.deleteAll(); // 서버 쪽에서 커밋된 행은 테스트가 직접 지운다
    }

    @Test
    void signup() throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/members"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"email\":\"bob@x\",\"name\":\"n\"}"))
                .build();
        int status = HttpClient.newHttpClient()
                .send(req, HttpResponse.BodyHandlers.ofString())
                .statusCode();
        assertThat(status).isEqualTo(201);
    }
}
