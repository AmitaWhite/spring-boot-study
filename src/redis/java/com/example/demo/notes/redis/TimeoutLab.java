package com.example.demo.notes.redis;

import static com.example.demo.notes.redis.Redis.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.data.redis.RedisProperties;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * 4절 — Spring Boot 가 만든 StringRedisTemplate 으로 잰다(웹 서버 없음).
 *   (1) 아무 설정 없을 때의 명령 타임아웃 · 커넥션 공유
 *   (2) Redis 가 2초 멈춘 동안 GET — 예외 이름 그대로
 *   (3) 타임아웃 난 SET 은 Redis 에 들어갔나
 *   (4) 같은 커넥션의 큰 응답 뒤에 선 작은 GET
 */
final class TimeoutLab {

    @SpringBootApplication
    static class App {}

    static ConfigurableApplicationContext boot(String... props) {
        List<String> all = new ArrayList<>(List.of(
                "spring.data.redis.host=" + HOST,
                "spring.data.redis.port=" + SOLO,
                "spring.main.banner-mode=off",
                "logging.level.root=warn"));
        all.addAll(Arrays.asList(props));
        return new SpringApplicationBuilder(App.class)
                .web(WebApplicationType.NONE)
                .properties(all.toArray(String[]::new))
                .run();
    }

    static void run(int n) throws Exception {
        try (Conn admin = connect(SOLO)) {
            admin.sync().flushall();
            admin.sync().set("k", "old");

            System.out.println("## (1) spring.data.redis.timeout 을 안 적었을 때");
            try (ConfigurableApplicationContext ctx = boot()) {
                RedisProperties p = ctx.getBean(RedisProperties.class);
                LettuceConnectionFactory f = ctx.getBean(LettuceConnectionFactory.class);
                System.out.println("RedisProperties.getTimeout()           = " + p.getTimeout());
                System.out.println("LettuceClientConfiguration 명령 타임아웃 = "
                        + f.getClientConfiguration().getCommandTimeout());
                System.out.println("LettuceConnectionFactory 커넥션 공유     = " + f.getShareNativeConnection());
            }

            try (ConfigurableApplicationContext ctx = boot("spring.data.redis.timeout=500ms")) {
                StringRedisTemplate t = ctx.getBean(StringRedisTemplate.class);
                t.opsForValue().get("k"); // 연결을 미리 연다
                System.out.println("## (2) timeout=500ms · 다른 연결이 DEBUG SLEEP 2 를 보낸 직후 GET k");
                io.lettuce.core.RedisFuture<String> sleeping = admin.async()
                        .dispatch(
                                kw("DEBUG"),
                                new io.lettuce.core.output.StatusOutput<>(io.lettuce.core.codec.StringCodec.UTF8),
                                args("SLEEP", "2"));
                sleep(50);
                long s = System.nanoTime();
                try {
                    System.out.println("값 = " + t.opsForValue().get("k"));
                } catch (RuntimeException e) {
                    System.out.printf("%.0fms 뒤 예외%n", ms(s));
                    chain(e);
                }
                sleeping.get();

                System.out.println("## (3) 같은 장면에서 SET k new — 예외가 난 쓰기는 들어갔나");
                sleeping = admin.async()
                        .dispatch(
                                kw("DEBUG"),
                                new io.lettuce.core.output.StatusOutput<>(io.lettuce.core.codec.StringCodec.UTF8),
                                args("SLEEP", "2"));
                sleep(50);
                s = System.nanoTime();
                try {
                    t.opsForValue().set("k", "new");
                    System.out.println("SET 성공");
                } catch (RuntimeException e) {
                    System.out.printf("SET: %.0fms 뒤 %s%n", ms(s), e.getClass().getSimpleName());
                }
                sleeping.get();
                System.out.println("Redis 가 깨어난 뒤 GET k = " + t.opsForValue().get("k"));
            }

            System.out.printf("## (4) 큰 응답 뒤의 작은 GET — 해시 필드 %,d개를 HGETALL 하는 동안%n", n);
            RedisLab.buildHash(admin.async(), "big:hash", n);
            admin.sync().set("probe", "v");
            System.out.println("   (timeout=10s. 옆 스레드는 GET probe 를 하나씩 — 앞 GET 이 끝나고 2ms 쉰 뒤 다음)");
            try (ConfigurableApplicationContext ctx = boot("spring.data.redis.timeout=10s");
                    ConfigurableApplicationContext other = boot("spring.data.redis.timeout=10s")) {
                StringRedisTemplate shared = ctx.getBean(StringRedisTemplate.class);
                StringRedisTemplate separate = other.getBean(StringRedisTemplate.class);
                shared.opsForValue().get("probe");
                separate.opsForValue().get("probe");
                for (String mode : List.of("같은 커넥션", "다른 커넥션")) {
                    StringRedisTemplate small = mode.equals("같은 커넥션") ? shared : separate;
                    bigAndSmall(
                            mode, () -> shared.opsForHash().entries("big:hash").size(), small, 300);
                }
                System.out.println("   (비교: 큰 응답 대신 Redis 가 0.3초 멈추면 — DEBUG SLEEP 0.3 은 또 다른 연결에서)");
                for (String mode : List.of("같은 커넥션", "다른 커넥션")) {
                    StringRedisTemplate small = mode.equals("같은 커넥션") ? shared : separate;
                    bigAndSmall(
                            mode,
                            () -> {
                                status(admin.sync(), "DEBUG", "SLEEP", "0.3");
                                return 0;
                            },
                            small,
                            300);
                }
            }
            System.out.println("## (5) timeout=500ms 에서 같은 HGETALL — 큰 쪽이 타임아웃 난 뒤 작은 GET 은 (같은 · 다른 커넥션)");
            try (ConfigurableApplicationContext ctx = boot("spring.data.redis.timeout=500ms");
                    ConfigurableApplicationContext other = boot("spring.data.redis.timeout=500ms")) {
                StringRedisTemplate shared = ctx.getBean(StringRedisTemplate.class);
                StringRedisTemplate separate = other.getBean(StringRedisTemplate.class);
                shared.opsForValue().get("probe");
                separate.opsForValue().get("probe");
                for (String mode : List.of("같은 커넥션", "다른 커넥션")) {
                    StringRedisTemplate small = mode.equals("같은 커넥션") ? shared : separate;
                    bigAndSmall(
                            mode, () -> shared.opsForHash().entries("big:hash").size(), small, 8000);
                }
            }
            admin.sync().unlink("big:hash");
        }
    }

    interface Work {
        int run();
    }

    record Shot(double at, double ms, String error) {}

    /** big 을 돌리는 동안, small 로 GET 을 하나씩(앞 GET 이 끝나고 2ms 쉬고) 보낸다. big 이 끝난 뒤 afterMs 더 본다. */
    static void bigAndSmall(String mode, Work big, StringRedisTemplate small, long afterMs) throws Exception {
        AtomicBoolean stop = new AtomicBoolean();
        List<Shot> shots = new ArrayList<>();
        long[] origin = {0};
        Thread th = new Thread(() -> {
            while (!stop.get()) {
                long s = System.nanoTime();
                String err = null;
                try {
                    small.opsForValue().get("probe");
                } catch (RuntimeException e) {
                    err = e.getClass().getSimpleName();
                }
                long e = System.nanoTime();
                if (origin[0] != 0) shots.add(new Shot((e - origin[0]) / 1e6, (e - s) / 1e6, err));
                sleep(2);
            }
        });
        th.start();
        sleep(200);
        long s = System.nanoTime();
        origin[0] = s;
        String result;
        try {
            int size = big.run();
            result = size > 0 ? String.format("필드 %,d개", size) : "끝";
        } catch (RuntimeException e) {
            result = e.getClass().getSimpleName();
        }
        double took = ms(s);
        sleep(afterMs);
        stop.set(true);
        th.join();
        double max = shots.stream().mapToDouble(Shot::ms).max().orElse(Double.NaN);
        List<Shot> fails = shots.stream().filter(x -> x.error() != null).toList();
        System.out.printf(
                "%s: 큰 쪽 %.0fms (%s) · 작은 GET %d번 max %.0fms · 실패 %d%s%n",
                mode,
                took,
                result,
                shots.size(),
                max,
                fails.size(),
                fails.isEmpty() ? "" : " " + fails.get(0).error());
        if (!fails.isEmpty()) {
            System.out.printf(
                    "   실패는 +%.0fms ~ +%.0fms 에 끝났다 (큰 쪽을 보낸 때부터)%n",
                    fails.get(0).at(), fails.get(fails.size() - 1).at());
        }
    }

    static void chain(Throwable e) {
        String indent = "  ";
        for (Throwable x = e; x != null; x = x.getCause()) {
            System.out.println(indent + x.getClass().getName() + ": " + x.getMessage());
            indent += "  ";
        }
    }
}
