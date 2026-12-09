package com.example.demo.notes.resilience.cascade;

import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 엔드포인트 두 개.
 *
 *  GET /dep   : 외부 서버를 부르는 API (느려질 수 있다)
 *  GET /local : 외부 서버와 아무 상관 없는 API (항상 즉시 응답해야 정상)
 *
 * /dep 가 느려졌을 때 /local 까지 느려지면 = 장애가 번진 것이다.
 */
@Profile("net")
@RestController
public class CascadeController {

    /** 실험 중에 바꾸는 설정 (CascadeLab 이 바꾼다) */
    static final class Settings {
        volatile String downstreamUrl;
        volatile int timeoutMs;          // 0 이면 타임아웃 없음
        volatile Semaphore bulkhead;     // null 이면 벌크헤드 없음
    }

    static final Settings SETTINGS = new Settings();
    static final AtomicInteger IN_FLIGHT = new AtomicInteger();
    static final AtomicInteger PEAK_IN_FLIGHT = new AtomicInteger();

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(1)).build();
    private static final AtomicReference<RestClient> CLIENT = new AtomicReference<>();
    private static volatile int clientTimeout = -1;

    @GetMapping("/local")
    public String local() {
        return "ok";
    }

    @GetMapping("/dep")
    public ResponseEntity<String> dep() {
        Semaphore bh = SETTINGS.bulkhead;
        // 벌크헤드: 외부 호출에 쓸 수 있는 자리를 제한한다. 자리가 없으면 기다리지 않고 바로 503
        if (bh != null && !bh.tryAcquire()) {
            return ResponseEntity.status(503).body("bulkhead full");
        }
        int now = IN_FLIGHT.incrementAndGet();
        PEAK_IN_FLIGHT.accumulateAndGet(now, Math::max);
        try {
            String body = client().get().uri(SETTINGS.downstreamUrl).retrieve().body(String.class);
            return ResponseEntity.ok(body);
        } catch (Exception e) {
            return ResponseEntity.status(504).body("downstream: " + e.getClass().getSimpleName());
        } finally {
            IN_FLIGHT.decrementAndGet();
            if (bh != null) {
                bh.release();
            }
        }
    }

    /** 타임아웃 설정이 바뀌면 RestClient 를 새로 만든다 */
    private static RestClient client() {
        int t = SETTINGS.timeoutMs;
        if (t != clientTimeout || CLIENT.get() == null) {
            JdkClientHttpRequestFactory f = new JdkClientHttpRequestFactory(HTTP);
            if (t > 0) {
                // Spring 의 JDK 팩토리는 이 값을 "응답 본문까지 포함한 전체 시간"으로 쓴다
                f.setReadTimeout(Duration.ofMillis(t));
            }
            CLIENT.set(RestClient.builder().requestFactory(f).build());
            clientTimeout = t;
        }
        return CLIENT.get();
    }
}
