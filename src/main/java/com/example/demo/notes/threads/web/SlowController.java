package com.example.demo.notes.threads.web;

import com.example.demo.notes.threads.ThreadStats;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 일부러 느린 엔드포인트들. Tomcat 스레드가 "요청 하나 = 스레드 하나"로 묶여 있는 걸 눈으로 보려는 용도.
 *
 * <pre>
 * ./gradlew bootRun --args='--spring.profiles.active=threads'          # 8081, Tomcat 스레드 2개
 * curl 'localhost:8081/threads/slow?ms=2000'
 * </pre>
 *
 * threads 프로필에서만 등록된다 — 평소 bootRun(8080)에는 없다.
 */
@Profile("threads")
@RestController
public class SlowController {

    private static final Logger log = LoggerFactory.getLogger(SlowController.class);

    /** DB 조회 · 외부 API 호출 같은 블로킹 I/O 대기를 sleep 으로 흉내 낸다. */
    @GetMapping("/threads/slow")
    public String slow(@RequestParam(defaultValue = "2000") long ms) throws InterruptedException {
        String who = ThreadStats.current();
        log.info("slow   start  {}ms  on {}", ms, who);
        Thread.sleep(ms);
        log.info("slow   end          on {}", ThreadStats.current());
        return "slept " + ms + "ms on " + who + "\n";
    }

    /**
     * synchronized 블록 안에서 블로킹 — JDK 21 가상 스레드는 이때 캐리어(OS 스레드)에 고정(pinning)된다.
     * 요청마다 락 객체가 달라서 서로 기다릴 이유는 없다. 그런데도 줄을 선다면 원인은 pinning 이다.
     */
    @GetMapping("/threads/pinned")
    public String pinned(@RequestParam(defaultValue = "1000") long ms) throws InterruptedException {
        Object lock = new Object();
        synchronized (lock) {
            log.info("pinned start  {}ms  on {}", ms, ThreadStats.current());
            Thread.sleep(ms);
        }
        return "pinned " + ms + "ms\n";
    }

    /** 같은 일을 ReentrantLock 으로 — 가상 스레드가 잠든 동안 캐리어를 놓아 준다. */
    @GetMapping("/threads/locked")
    public String locked(@RequestParam(defaultValue = "1000") long ms) throws InterruptedException {
        ReentrantLock lock = new ReentrantLock();
        lock.lock();
        try {
            log.info("locked start  {}ms  on {}", ms, ThreadStats.current());
            Thread.sleep(ms);
        } finally {
            lock.unlock();
        }
        return "locked " + ms + "ms\n";
    }

    /** 요청 본문을 끝까지 읽는다. 본문을 느리게 보내는 클라이언트가 있으면 그동안 이 스레드가 묶인다. */
    @PostMapping("/threads/upload")
    public String upload(HttpServletRequest request) throws IOException {
        long start = System.nanoTime();
        log.info("upload start (본문 읽는 중) on {}", ThreadStats.current());
        int bytes = request.getInputStream().readAllBytes().length;
        long tookMs = (System.nanoTime() - start) / 1_000_000;
        log.info("upload end   {} bytes, 본문 읽기에 {}ms 묶여 있었음", bytes, tookMs);
        return "read " + bytes + " bytes in " + tookMs + "ms\n";
    }

    /** 지금 JVM 의 OS 스레드 수(이름별). ?reset=true 면 peak 를 현재 값으로 되돌린다. */
    @GetMapping("/threads/stats")
    public String stats(@RequestParam(defaultValue = "false") boolean reset) {
        return ThreadStats.snapshot(reset);
    }
}
