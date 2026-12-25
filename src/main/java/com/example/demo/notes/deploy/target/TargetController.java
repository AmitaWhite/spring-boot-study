package com.example.demo.notes.deploy.target;

import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.context.annotation.Profile;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * /hello  바로 응답 (부하용)
 * /slow   ms 동안 잠든 뒤 응답 (처리 중 요청)
 * /tx     트랜잭션 안에서 INSERT → ms 잠듦 → 커밋 (처리 중 트랜잭션)
 * /work   @Async 작업 n개를 등록하고 202 (뒤에서 도는 일)
 */
@Profile("deploy")
@RestController
class TargetController {

    private final TxWork tx;
    private final TargetJobs jobs;
    private final AtomicLong seq = new AtomicLong();

    TargetController(TxWork tx, TargetJobs jobs) {
        this.tx = tx;
        this.jobs = jobs;
    }

    @RequestMapping(
            value = "/hello",
            method = {RequestMethod.GET, RequestMethod.POST})
    String hello() {
        return "hi";
    }

    @RequestMapping(
            value = "/slow",
            method = {RequestMethod.GET, RequestMethod.POST})
    String slow(@RequestParam long ms, @RequestParam(defaultValue = "-") String id) {
        DeployTargetApp.ev("handler-start slow " + id);
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            DeployTargetApp.ev("handler-interrupted slow " + id);
            Thread.currentThread().interrupt();
            return "interrupted";
        }
        DeployTargetApp.ev("handler-done slow " + id);
        return "ok";
    }

    @PostMapping("/tx")
    String tx(@RequestParam long ms, @RequestParam String id) {
        DeployTargetApp.ev("handler-start tx " + id);
        try {
            tx.run(id, ms);
        } catch (RuntimeException e) {
            DeployTargetApp.ev("handler-failed tx " + id + " " + e.getClass().getSimpleName() + ": "
                    + String.valueOf(e.getMessage()).lines().findFirst().orElse(""));
            throw e;
        }
        DeployTargetApp.ev("handler-done tx " + id);
        return "ok";
    }

    @PostMapping("/work")
    ResponseEntity<String> work(
            @RequestParam int n, @RequestParam long ms, @RequestParam(defaultValue = "0") long jitter) {
        int accepted = 0;
        int rejected = 0;
        for (int i = 0; i < n; i++) {
            long d = jitter > 0 ? ms + ThreadLocalRandom.current().nextLong(-jitter, jitter + 1) : ms;
            try {
                jobs.run(seq.incrementAndGet(), d);
                accepted++;
            } catch (TaskRejectedException e) {
                rejected++;
            }
        }
        DeployTargetApp.ev("work accepted=" + accepted + " rejected=" + rejected);
        String body = "accepted=" + accepted + " rejected=" + rejected;
        return accepted == 0 && rejected > 0
                ? ResponseEntity.status(503).body(body)
                : ResponseEntity.accepted().body(body);
    }
}
