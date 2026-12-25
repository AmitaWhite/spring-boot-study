package com.example.demo.notes.dualwrite.lab;

import com.example.demo.notes.dualwrite.common.Schema;
import com.example.demo.notes.dualwrite.crash.CrashChild;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * crash — 주문(DB)과 메시지(브로커), 두 번 쓰기 사이에서 프로세스가 죽으면.
 *
 * (A) 결제 실패 10% 를 섞어 주문 200건 — 롤백이 메시지까지 되돌리나?
 * (B) 주문을 계속 만드는 자식 JVM 을 아무 때나 kill -9 (Process.destroyForcibly = SIGKILL).
 *     아웃박스는 죽은 뒤 "재시작"(drain 자식)까지 돌리고 센다.
 * 센 것: DB 에 커밋된 주문 vs 브로커가 받은 메시지
 *   유실 = 주문은 있는데 메시지 없음 · 유령 = 메시지는 있는데 주문 없음 · 중복 = 같은 메시지 2번 이상
 */
@Component
@Profile("dualwrite")
public class CrashLab {

    private static final List<String> STRATEGIES = List.of("inside", "aftercommit", "outbox");

    private final JdbcTemplate jdbc;
    private final Environment env;

    public CrashLab(JdbcTemplate jdbc, Environment env) {
        this.jdbc = jdbc;
        this.env = env;
    }

    record Tally(
            long orders, long lost, long ghost, long dup, int trialsWithLoss, int trialsWithGhost, int trialsWithDup) {
        Tally plus(Tally o) {
            return new Tally(
                    orders + o.orders,
                    lost + o.lost,
                    ghost + o.ghost,
                    dup + o.dup,
                    trialsWithLoss + o.trialsWithLoss,
                    trialsWithGhost + o.trialsWithGhost,
                    trialsWithDup + o.trialsWithDup);
        }
    }

    public void run(FakeBroker broker) throws Exception {
        broker.setDelayMs(2);
        int trials = env.getProperty("dw.trials", Integer.class, 20);
        System.out.println("\n== crash — 주문 저장과 메시지 발송 사이에서 실패하면");
        System.out.println("   한 주문 = DB 에 주문 INSERT + 나머지 일 5ms + 브로커 발송(왕복 2ms)");

        System.out.println("\n(A) 결제 실패 10% 를 섞어 주문 200건 (죽이지 않음)");
        header();
        for (String s : STRATEGIES) {
            reset(broker);
            Process p =
                    start(broker, "--dw.role=produce", "--dw.strategy=" + s, "--dw.count=200", "--dw.fail-rate=0.1");
            waitFor(p, "DONE");
            print(s, count(broker, false), 1);
        }

        System.out.printf("%n(B) 주문을 계속 만들다가 0.4~1.2초 사이 아무 때나 kill -9 — 전략마다 %d번%n", trials);
        header();
        Random rnd = new Random(29);
        for (String s : STRATEGIES) {
            Tally sum = new Tally(0, 0, 0, 0, 0, 0, 0);
            for (int t = 0; t < trials; t++) {
                reset(broker);
                Process p = start(broker, "--dw.role=produce", "--dw.strategy=" + s);
                waitFor(p, "READY");
                Thread.sleep(400 + rnd.nextInt(800));
                p.destroyForcibly(); // SIGKILL: finally · 셧다운 훅 · 커밋 아무것도 못 한다
                p.waitFor();
                if (s.equals("outbox")) {
                    // 재시작한 서버의 릴레이가 남은 outbox 를 마저 보낸다
                    waitFor(start(broker, "--dw.role=drain"), "DONE");
                }
                sum = sum.plus(count(broker, true));
            }
            print(s, sum, trials);
        }
    }

    private void header() {
        System.out.println("  " + Text.pad("전략", 24) + " 커밋된 주문   유실   유령   중복");
    }

    private void print(String s, Tally t, int trials) {
        String name = switch (s) {
            case "inside" -> "① 트랜잭션 안에서 발송";
            case "aftercommit" -> "② AFTER_COMMIT 발송";
            default -> "③ 아웃박스 + 릴레이";
        };
        System.out.printf("  %s %11d %6d %6d %6d%n", Text.pad(name, 24), t.orders, t.lost, t.ghost, t.dup);
        if (trials > 1) {
            System.out.printf(
                    "     └ 문제가 난 회차 (%d번 중): 유실 %d · 유령 %d · 중복 %d%n",
                    trials, t.trialsWithLoss, t.trialsWithGhost, t.trialsWithDup);
        }
    }

    private void reset(FakeBroker broker) {
        Schema.truncate(jdbc, "orders", "outbox");
        broker.clear();
    }

    private Tally count(FakeBroker broker, boolean perTrial) {
        Set<String> orders = new HashSet<>(jdbc.queryForList("SELECT id FROM orders", Long.class).stream()
                .map(String::valueOf)
                .toList());
        Map<String, Integer> got = broker.received();
        long lost = orders.stream().filter(id -> !got.containsKey(id)).count();
        long ghost = got.keySet().stream().filter(id -> !orders.contains(id)).count();
        long dup = got.values().stream().mapToLong(c -> Math.max(0, c - 1)).sum();
        int one = perTrial ? 1 : 0;
        return new Tally(orders.size(), lost, ghost, dup, lost > 0 ? one : 0, ghost > 0 ? one : 0, dup > 0 ? one : 0);
    }

    // ---------------------------------------------------------------- 자식 JVM

    private Process start(FakeBroker broker, String... extra) throws Exception {
        String java = ProcessHandle.current().info().command().orElse("java");
        List<String> cmd = new ArrayList<>(List.of(
                java,
                "-XX:TieredStopAtLevel=1",
                "-cp",
                System.getProperty("java.class.path"),
                CrashChild.class.getName(),
                "--dw.broker-port=" + broker.port(),
                "--spring.datasource.url=" + env.getProperty("spring.datasource.url"),
                "--spring.datasource.username=" + env.getProperty("spring.datasource.username"),
                "--spring.datasource.password=" + env.getProperty("spring.datasource.password", "")));
        cmd.addAll(List.of(extra));
        return new ProcessBuilder(cmd).redirectErrorStream(true).start();
    }

    /** 자식 출력에서 marker 줄이 나올 때까지 기다린다. 그 뒤의 출력도 계속 비워 준다(파이프가 막히지 않게). */
    private static void waitFor(Process p, String marker) throws Exception {
        CompletableFuture<Void> seen = new CompletableFuture<>();
        List<String> tail = new ArrayList<>();
        Thread reader = new Thread(() -> {
            try (BufferedReader r =
                    new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    if (line.strip().equals(marker)) {
                        seen.complete(null);
                    } else {
                        synchronized (tail) {
                            tail.add(line);
                            if (tail.size() > 30) {
                                tail.remove(0);
                            }
                        }
                    }
                }
            } catch (Exception ignored) {
                // 프로세스가 죽으면 끝
            }
            seen.completeExceptionally(new IllegalStateException("자식이 " + marker + " 전에 끝났다"));
        });
        reader.setDaemon(true);
        reader.start();
        try {
            seen.get(120, TimeUnit.SECONDS);
        } catch (Exception e) {
            synchronized (tail) {
                tail.forEach(l -> System.out.println("    | " + l));
            }
            throw e;
        }
        if (marker.equals("DONE")) {
            p.waitFor();
        }
    }
}
