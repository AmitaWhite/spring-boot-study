package com.example.demo.notes.threads.reactive;

import com.example.demo.notes.threads.ThreadStats;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * 같은 "ms 만큼 기다렸다 응답" 을 세 가지 방식으로.
 *
 * <pre>
 * /reactive/delay    논블로킹 대기(Mono.delay) — 기다리는 동안 스레드를 쥐고 있지 않다      ← WebFlux 다운 방식
 * /reactive/blocking 이벤트 루프 스레드에서 Thread.sleep — 그 루프에 붙은 모든 연결이 멈춘다 ← 하면 안 되는 방식
 * /reactive/offload  sleep 을 boundedElastic 스레드 풀로 넘김 — 블로킹 라이브러리를 써야 할 때의 탈출구
 * </pre>
 */
@Profile("reactive")
@RestController
public class ReactiveThreadsController {

    private static final Logger log = LoggerFactory.getLogger(ReactiveThreadsController.class);

    @GetMapping("/reactive/delay")
    public Mono<String> delay(@RequestParam(defaultValue = "1000") long ms) {
        String accepted = ThreadStats.current();
        log.info("delay    start {}ms on {}", ms, accepted);
        return Mono.delay(Duration.ofMillis(ms))
                .map(tick -> {
                    log.info("delay    done        on {}", ThreadStats.current());
                    return "delayed " + ms + "ms (accepted on " + accepted + ", resumed on " + ThreadStats.current() + ")\n";
                });
    }

    @GetMapping("/reactive/blocking")
    public Mono<String> blocking(@RequestParam(defaultValue = "1000") long ms) throws InterruptedException {
        log.info("blocking start {}ms on {}", ms, ThreadStats.current());
        Thread.sleep(ms); // 이벤트 루프를 붙잡는다
        return Mono.just("blocked event loop " + ms + "ms on " + ThreadStats.current() + "\n");
    }

    @GetMapping("/reactive/offload")
    public Mono<String> offload(@RequestParam(defaultValue = "1000") long ms) {
        return Mono.fromCallable(() -> {
                    log.info("offload  start {}ms on {}", ms, ThreadStats.current());
                    Thread.sleep(ms);
                    return "offloaded " + ms + "ms on " + ThreadStats.current() + "\n";
                })
                .subscribeOn(Schedulers.boundedElastic());
    }

    @GetMapping("/reactive/stats")
    public String stats(@RequestParam(defaultValue = "false") boolean reset) {
        return ThreadStats.snapshot(reset);
    }
}
