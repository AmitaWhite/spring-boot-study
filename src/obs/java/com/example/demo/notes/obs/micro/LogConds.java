package com.example.demo.notes.obs.micro;

import ch.qos.logback.classic.AsyncAppender;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.Appender;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.slf4j.Logger;

/**
 * 로그 한 줄의 비용 (E1) 과 예외 로그의 비용 (E3).
 *
 * <p>모든 조건은 같은 "기본 일"(주문 배열에서 하나 꺼내 값 섞기)을 하고, 그 위에 로그 호출만 더한다.
 */
final class LogConds {

    private LogConds() {}

    /**
     * toString 이 공짜가 아닌 인자. Lombok @ToString 이 만드는 모양을 손으로 쓴다.
     * (레코드의 기본 toString 은 MethodHandle 로 만들어져 이 맥에서 한 번에 약 1.8µs 로 유난히 비쌌다 — 스모크 실행.
     * 그 값은 "로그" 비용이 아니라 "고른 toString" 비용이라 쓰지 않는다.)
     */
    record Order(long id, String user, int qty, long cents) {
        @Override
        public String toString() {
            return "Order(id=" + id + ", user=" + user + ", qty=" + qty + ", cents=" + cents + ")";
        }
    }

    static final Order[] ORDERS = new Order[1024];

    static {
        for (int k = 0; k < ORDERS.length; k++) {
            ORDERS[k] = new Order(100_000L + k, "user-" + (k * 7919 % 5000), 1 + k % 9, 1_000L * (k % 97));
        }
    }

    /** 로그 호출 횟수 (스레드 1개일 때만 정확하다; 비동기 조건에서 "보낸 줄 수"로 쓴다). */
    static long calls;

    static long base(long i) {
        Order o = ORDERS[(int) (i & 1023)];
        return o.id() ^ i;
    }

    static Child.Cond make(String cond, String file) {
        LoggerContext ctx = Logs.reset();
        String pat = Logs.bootFilePattern();
        Logger log = ctx.getLogger("com.example.shop.order.OrderService");
        AsyncAppender[] asyncRef = new AsyncAppender[1];
        Appender<ILoggingEvent> a = switch (cond) {
            case "none", "off-param", "off-concat" -> Logs.file(ctx, file, pat, true);
            case "file-sync" -> Logs.file(ctx, file, pat, true);
            case "file-buf" -> Logs.file(ctx, file, pat, false);
            case "caller" -> Logs.file(ctx, file, pat.replace("%m%n", "%m %C{1}.%M:%L%n"), true);
            case "file-async" -> asyncRef[0] = Logs.async(ctx, Logs.file(ctx, file, pat, true), 256, 0, false);
            case "file-async-dflt" -> asyncRef[0] = Logs.async(ctx, Logs.file(ctx, file, pat, true), 256, -1, false);
            case "caller-async" ->
                asyncRef[0] = Logs.async(
                        ctx, Logs.file(ctx, file, pat.replace("%m%n", "%m %C{1}.%M:%L%n"), true), 256, 0, false);
            case "stdout-pipe" -> Logs.console(ctx, pat);
            default -> throw new IllegalArgumentException(cond);
        };
        Logs.root(ctx, a, Level.INFO);
        AsyncAppender async = asyncRef[0];
        Child.Cond c = switch (cond) {
            case "none" -> LogConds::base;
            case "off-param" ->
                i -> {
                    Order o = ORDERS[(int) (i & 1023)];
                    log.debug("order {} by {}", o, o.user());
                    return base(i);
                };
            case "off-concat" ->
                i -> {
                    Order o = ORDERS[(int) (i & 1023)];
                    log.debug("order " + o + " by " + o.user());
                    return base(i);
                };
            default ->
                i -> {
                    Order o = ORDERS[(int) (i & 1023)];
                    calls++;
                    log.info("order {} paid, qty={} cents={}", o.id(), o.qty(), o.cents());
                    return base(i);
                };
        };
        return new Child.Cond() {
            @Override
            public long run(long i) {
                return c.run(i);
            }

            @Override
            public void settle() {
                waitDrained(async);
            }

            @Override
            public void after(Map<String, String> kv) {
                if (async != null) {
                    // 측정이 끝난 뒤의 남은 큐를 비우고(정상 종료) 파일 줄 수를 센다
                    waitDrained(async);
                    ctx.stop();
                }
                if (file != null && !cond.startsWith("off") && !cond.equals("none") && !cond.equals("stdout-pipe")) {
                    long lines = countLines(Path.of(file));
                    kv.put("sent", String.valueOf(calls));
                    kv.put("written", String.valueOf(lines));
                    try {
                        kv.put("bytesPerLine", Child.f(Files.size(Path.of(file)) / (double) Math.max(1, lines)));
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                }
            }
        };
    }

    /** 큐가 빌 때까지 기다리고, 일꾼이 마지막 한 줄을 쓰도록 조금 더 기다린다. */
    static void waitDrained(AsyncAppender a) {
        if (a == null) {
            return;
        }
        long deadline = System.nanoTime() + 10_000_000_000L;
        while (a.getNumberOfElementsInQueue() > 0 && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        try {
            Thread.sleep(50);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    static long countLines(Path p) {
        long n = 0;
        byte[] buf = new byte[1 << 20];
        try (InputStream in = Files.newInputStream(p)) {
            int r;
            while ((r = in.read(buf)) > 0) {
                for (int k = 0; k < r; k++) {
                    if (buf[k] == '\n') {
                        n++;
                    }
                }
            }
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        return n;
    }

    // ---------------------------------------------------------------- E3 예외 로그

    /** depth 단계 깊이에서 새 예외를 만든다 (op 마다 새로: 같은 예외를 다시 쓰면 스택 배열이 캐시된다). */
    static RuntimeException deep(int depth, long id) {
        if (depth == 0) {
            return new IllegalStateException("payment declined");
        }
        return deep(depth - 1, id);
    }

    static Child.Cond makeErr(String cond, String file) {
        LoggerContext ctx = Logs.reset();
        Logs.root(ctx, Logs.file(ctx, file, Logs.bootFilePattern(), true), Level.INFO);
        Logger log = ctx.getLogger("com.example.shop.order.OrderService");
        int depth = 100;
        return switch (cond) {
            case "none" -> LogConds::base;
            case "ex-new" -> i -> deep(depth, i).hashCode() ^ base(i);
            case "ex-msg" ->
                i -> {
                    RuntimeException e = deep(depth, i);
                    log.error("order {} failed: {}", ORDERS[(int) (i & 1023)].id(), e.getMessage());
                    return e.hashCode() ^ base(i);
                };
            case "ex-stack" ->
                i -> {
                    RuntimeException e = deep(depth, i);
                    log.error("order {} failed", ORDERS[(int) (i & 1023)].id(), e);
                    return e.hashCode() ^ base(i);
                };
            default -> throw new IllegalArgumentException(cond);
        };
    }
}
