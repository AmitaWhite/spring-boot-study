package com.example.demo.notes.sec;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.security.concurrent.DelegatingSecurityContextExecutorService;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 실험용 앱 — 레포 앱(DemoApplication)과 따로 뜬다. 컨트롤러는 아주 작다.
 *   GET  /hello          로그인한 사람
 *   GET  /admin          ADMIN 만
 *   GET  /public         누구나
 *   POST /orders         로그인한 사람 (CSRF 실험)
 *   GET  /csrf           지금 세션의 CSRF 토큰
 *   GET  /me/async       요청 스레드와 다른 스레드에서 본 "지금 사용자"
 */
@SpringBootApplication
public class SecApp {

    @RestController
    static class Api {

        // 스레드 실험용 풀. 스레드 1개 — 처음 일이 들어올 때 만들어진다.
        private final ExecutorService pool = Executors.newFixedThreadPool(1, r -> new Thread(r, "work-1"));
        private final ExecutorService wrapped = new DelegatingSecurityContextExecutorService(
                Executors.newFixedThreadPool(1, r -> new Thread(r, "work-wrapped")));

        @GetMapping("/hello")
        String hello() {
            return "hello " + who();
        }

        @GetMapping("/admin/users")
        String adminUsers() {
            return "admin users for " + who();
        }

        @GetMapping("/admin")
        String admin() {
            return "admin page for " + who();
        }

        @GetMapping("/cached")
        org.springframework.http.ResponseEntity<String> cached() {
            return org.springframework.http.ResponseEntity.ok()
                    .cacheControl(org.springframework.http.CacheControl.maxAge(java.time.Duration.ofSeconds(60)))
                    .body("cached for " + who());
        }

        @GetMapping("/public")
        String pub() {
            return "public (" + who() + ")";
        }

        @PostMapping("/orders")
        String order() {
            return "order saved by " + who();
        }

        @GetMapping("/csrf")
        String csrf(CsrfToken token) {
            return token.getHeaderName() + "=" + token.getToken();
        }

        @GetMapping("/me/async")
        String async(@RequestParam(defaultValue = "plain") String mode) throws Exception {
            String onRequest = Thread.currentThread().getName() + "=" + who();
            String onOther = switch (mode) {
                case "common" -> CompletableFuture.supplyAsync(SecApp::here).get();
                case "pool" -> pool.submit(SecApp::here).get();
                case "wrapped" -> wrapped.submit(SecApp::here).get();
                default -> throw new IllegalArgumentException(mode);
            };
            return "요청 " + onRequest + " · 다른 스레드 " + onOther;
        }
    }

    static String here() {
        return Thread.currentThread().getName().replaceAll("ForkJoinPool.commonPool-", "") + "=" + who();
    }

    static String who() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        return a == null ? "(없음)" : a.getName();
    }
}
