package com.example.demo.notes.cache.sc;

import com.example.demo.notes.cache.app.Boot;
import com.example.demo.notes.cache.app.QueryCounter;
import com.example.demo.notes.cache.common.Box;
import com.example.demo.notes.cache.common.Lat;
import com.example.demo.notes.cache.common.OpenLoop;
import com.example.demo.notes.cache.common.Opt;
import com.example.demo.notes.cache.common.Text;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.TimeoutOptions;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.data.redis.LettuceClientConfigurationBuilderCustomizer;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.cache.interceptor.LoggingCacheErrorHandler;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * S7 "Redis 가 죽으면 우리 서비스도 죽나요?" — 캐시 장애가 요청으로 번지는 모양.
 *
 * Tomcat 앱(127.0.0.1:18080, 스레드 최대 200 = 기본)에 /products/{id}(@Cacheable, Redis)와
 * /ping(Redis 를 안 씀)을 둔다. 열린 루프로 /products 를 R 회/초, /ping 을 20회/초 보낸다.
 * 10초 정상 → 20초 장애 → 30초 관찰. 장애:
 * - CLIENT PAUSE 20000 ALL: Redis 가 살아 있지만 20초 동안 아무 명령에도 답하지 않는다(느린 · 멈춘 Redis)
 * - docker stop → 20초 뒤 docker start: 연결이 끊기고, 다시 뜬 Redis 는 비어 있다(영속화 끔)
 * DB 조회는 상품마다 SLEEP 5ms.
 */
public final class OutageLab {

    private OutageLab() {}

    public static class Svc {
        @Autowired
        com.example.demo.notes.cache.app.ProductMapper mapper;

        @org.springframework.cache.annotation.Cacheable(value = "product", key = "#id")
        public com.example.demo.notes.cache.app.Product find(long id) {
            return mapper.findSlow(id, 0.005);
        }
    }

    @RestController
    public static class Api {
        @Autowired
        Svc svc;

        @GetMapping("/products/{id}")
        public int product(@PathVariable long id) {
            return svc.find(id).getPrice();
        }

        @GetMapping("/ping")
        public String ping() {
            return "pong";
        }
    }

    /** 캐시 오류를 로그만 남기고 넘어간다(조회면 DB 로, 저장이면 건너뜀). */
    @EnableCaching
    public static class Fallback implements CachingConfigurer {
        @Override
        public CacheErrorHandler errorHandler() {
            return new LoggingCacheErrorHandler();
        }
    }

    /** 연결이 끊긴 동안 명령을 쌓지 말고 바로 거절한다. TimeoutOptions 는 Boot 와 같게 켠다. */
    public static class Reject {
        @Bean
        LettuceClientConfigurationBuilderCustomizer reject() {
            return b -> b.clientOptions(ClientOptions.builder()
                    .timeoutOptions(TimeoutOptions.enabled())
                    .disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS)
                    .build());
        }
    }

    record Cond(String name, String fault, String timeout, double rate, boolean timeline, Class<?>... extra) {}

    public static void main(String[] args) throws Exception {
        Opt o = new Opt(args);
        Box.up();
        List<Cond> conds = new ArrayList<>(List.of(
                new Cond("① 기본(타임아웃 60초 · 오류 다시 던짐)", "pause", null, 50, true),
                new Cond("② 타임아웃 300ms", "pause", "300ms", 50, false),
                new Cond("③ 300ms + 오류는 로그만(폴백)", "pause", "300ms", 50, true, Fallback.class),
                new Cond("③ 300ms + 폴백, 150회/초", "pause", "300ms", 150, false, Fallback.class),
                new Cond("③ 300ms + 폴백, 300회/초", "pause", "300ms", 300, true, Fallback.class),
                new Cond("① 기본", "stop", null, 50, true),
                new Cond("③ 300ms + 폴백", "stop", "300ms", 50, true, Fallback.class),
                new Cond("④ ③ + 끊기면 바로 거절(REJECT_COMMANDS)", "stop", "300ms", 50, true, Fallback.class, Reject.class),
                new Cond("④ ③ + REJECT_COMMANDS", "pause", "300ms", 50, false, Fallback.class, Reject.class)));
        String only = o.str("only", "");
        System.out.println("## S7 Redis 장애 — 10초 정상 → 20초 장애 → 30초 관찰, /ping 20회/초");
        System.out.println(Text.pad("장애", 7)
                + Text.pad("설정", 42)
                + Text.rpad("회/초", 6)
                + Text.rpad("장애 중 성공", 14)
                + Text.rpad("장애 중 p50", 11)
                + Text.rpad("p99", 9)
                + Text.rpad("/ping p99", 11)
                + Text.rpad("동시 최대", 10)
                + Text.rpad("회복", 8)
                + Text.rpad("DB 최대/초", 11));
        List<String> timelines = new ArrayList<>();
        for (int i = 0; i < conds.size(); i++) {
            if (!only.isEmpty() && !List.of(only.split(",")).contains(String.valueOf(i + 1))) {
                continue;
            }
            timelines.add(run(conds.get(i)));
        }
        System.out.println();
        for (String t : timelines) {
            if (t != null) {
                System.out.println(t);
            }
        }
    }

    static String run(Cond c) throws Exception {
        Box.up(); // Redis · MySQL 상태를 처음으로(stop 으로 비워진 Redis 도 다시)
        Map<String, Object> p = Boot.base();
        p.put("spring.cache.type", "redis");
        p.put("server.port", "18080");
        p.put("server.address", "127.0.0.1");
        p.put("logging.level.org.springframework.cache.interceptor.LoggingCacheErrorHandler", "OFF");
        p.put("logging.level.io.lettuce", "OFF"); // 재연결 경고 · 스택이 표를 덮는다
        if (c.timeout != null) {
            p.put("spring.data.redis.timeout", c.timeout);
        }
        List<Class<?>> cls = new ArrayList<>(List.of(Svc.class, Api.class));
        cls.addAll(List.of(c.extra));
        try (ConfigurableApplicationContext ctx = Boot.start(p, true, cls.toArray(Class<?>[]::new))) {
            QueryCounter qc = ctx.getBean(QueryCounter.class);
            HttpClient http = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(5))
                    .executor(java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor())
                    .build();
            int ids = 1000;
            for (int id = 1; id <= ids; id++) {
                get(http, "/products/" + id); // 캐시를 채운다
            }
            for (int i = 0; i < 2000; i++) {
                get(http, "/products/" + (1 + i % ids));
                if (i % 10 == 0) {
                    get(http, "/ping");
                }
            }
            long totalMs = 60_000;
            long faultAt = 10_000;
            long faultMs = 20_000;
            long[] dbPerSec = new long[60];
            AtomicLong lastDb = new AtomicLong(qc.db.get());
            OpenLoop.threads = 0; // 부하기는 가상 스레드(서버는 Tomcat 스레드 200)
            long t0 = System.nanoTime();
            Thread sampler = Thread.ofPlatform().daemon(true).start(() -> {
                for (int s = 0; s < 60; s++) {
                    try {
                        Thread.sleep(Math.max(0, t0 / 1_000_000 + (s + 1) * 1000L - System.nanoTime() / 1_000_000));
                    } catch (InterruptedException e) {
                        return;
                    }
                    long now = qc.db.get();
                    dbPerSec[s] = now - lastDb.getAndSet(now);
                }
            });
            Thread faults = Thread.ofPlatform().daemon(true).start(() -> {
                Box.sleep(faultAt);
                if (c.fault.equals("pause")) {
                    Box.redisCli("CLIENT", "PAUSE", String.valueOf(faultMs), "ALL");
                } else {
                    Box.sh(List.of("docker", "stop", "-t", "0", Box.REDIS));
                    Box.sleep(faultMs);
                    Box.sh(List.of("docker", "start", Box.REDIS));
                }
            });
            CompletableFuture<OpenLoop> ping = CompletableFuture.supplyAsync(
                    () -> OpenLoop.run(20, totalMs, 20_000, 90_000, i -> check(get(http, "/ping"))));
            OpenLoop prod =
                    OpenLoop.run(c.rate, totalMs, 20_000, 90_000, i -> check(get(http, "/products/" + (1 + i % ids))));
            OpenLoop pg = ping.get(120, TimeUnit.SECONDS);
            faults.join();
            sampler.join(5000);

            long fs = faultAt * 1_000_000L;
            long fe = (faultAt + faultMs) * 1_000_000L;
            Lat during = new Lat();
            long ok = 0;
            long n = 0;
            for (OpenLoop.Sample s : prod.samples) {
                if (s.intendedNanos() >= fs && s.intendedNanos() < fe) {
                    n++;
                    if (s.ok()) {
                        ok++;
                    }
                    during.add(s.latencyNanos());
                }
            }
            Lat pingDuring = new Lat();
            for (OpenLoop.Sample s : pg.samples) {
                if (s.intendedNanos() >= fs && s.intendedNanos() < fe) {
                    pingDuring.add(s.latencyNanos());
                }
            }
            // 회복: 장애가 끝난 뒤, 1초 창의 성공률 100% · p99 < 100ms 가 처음 나온 때
            String rec = "-";
            for (int sec = (int) ((faultAt + faultMs) / 1000); sec < 60; sec++) {
                long a = sec * 1_000_000_000L;
                long b = a + 1_000_000_000L;
                Lat w = new Lat();
                boolean allOk = true;
                int cnt = 0;
                for (OpenLoop.Sample s : prod.samples) {
                    if (s.intendedNanos() >= a && s.intendedNanos() < b) {
                        cnt++;
                        allOk &= s.ok();
                        w.add(s.latencyNanos());
                    }
                }
                if (cnt > 0 && allOk && w.pct(99) < 100_000_000L) {
                    rec = (sec - (faultAt + faultMs) / 1000) + "초";
                    break;
                }
            }
            long dbMax = 0;
            for (long v : dbPerSec) {
                dbMax = Math.max(dbMax, v);
            }
            System.out.println(Text.pad(c.fault.equals("pause") ? "PAUSE" : "stop", 7) + Text.pad(c.name, 42)
                    + Text.rpad(String.valueOf((int) c.rate), 6)
                    + Text.rpad(String.format("%.0f%%", 100.0 * ok / Math.max(1, n)), 14)
                    + Text.rpad(Lat.ms(during.pct(50)), 11) + Text.rpad(Lat.ms(during.pct(99)), 9)
                    + Text.rpad(Lat.ms(pingDuring.pct(99)), 11)
                    + Text.rpad(String.valueOf(prod.maxInFlightSeen.get()), 10)
                    + Text.rpad(rec, 8) + Text.rpad(String.valueOf(dbMax), 11) + "  " + prod.sendCheck(c.rate)
                    + (prod.incomplete > 0 ? " · 미완료 " + prod.incomplete : ""));
            if (!c.timeline) {
                return null;
            }
            StringBuilder t = new StringBuilder("시간선 — " + (c.fault.equals("pause") ? "PAUSE" : "stop") + " · " + c.name
                    + " · " + (int) c.rate + "회/초 (2초 창: 성공% / p99 / ping p99 / DB 조회)\n");
            for (int sec = 0; sec < 60; sec += 2) {
                long a = sec * 1_000_000_000L;
                long b = a + 2_000_000_000L;
                Lat w = new Lat();
                Lat pw = new Lat();
                int cnt = 0;
                int good = 0;
                for (OpenLoop.Sample s : prod.samples) {
                    if (s.intendedNanos() >= a && s.intendedNanos() < b) {
                        cnt++;
                        good += s.ok() ? 1 : 0;
                        w.add(s.latencyNanos());
                    }
                }
                for (OpenLoop.Sample s : pg.samples) {
                    if (s.intendedNanos() >= a && s.intendedNanos() < b) {
                        pw.add(s.latencyNanos());
                    }
                }
                String mark = sec >= faultAt / 1000 && sec < (faultAt + faultMs) / 1000 ? " ■" : "  ";
                t.append(String.format(
                        "  %2d~%2d초%s %5.0f%% %9s %9s %5d%n",
                        sec,
                        sec + 2,
                        mark,
                        100.0 * good / Math.max(1, cnt),
                        Lat.ms(w.pct(99)),
                        Lat.ms(pw.pct(99)),
                        dbPerSec[sec] + (sec + 1 < 60 ? dbPerSec[sec + 1] : 0)));
            }
            return t.toString();
        } finally {
            Box.sh(List.of("docker", "start", Box.REDIS), true);
        }
    }

    static int get(HttpClient http, String path) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:18080" + path))
                .timeout(Duration.ofSeconds(80))
                .build();
        return http.send(req, HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    static void check(int status) {
        if (status != 200) {
            throw new IllegalStateException("HTTP " + status);
        }
    }
}
