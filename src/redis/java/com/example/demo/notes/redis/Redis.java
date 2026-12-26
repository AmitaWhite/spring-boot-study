package com.example.demo.notes.redis;

import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.async.RedisAsyncCommands;
import io.lettuce.core.api.sync.RedisCommands;
import io.lettuce.core.codec.StringCodec;
import io.lettuce.core.output.IntegerOutput;
import io.lettuce.core.output.StatusOutput;
import io.lettuce.core.protocol.CommandArgs;
import io.lettuce.core.protocol.ProtocolKeyword;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** 실험 공용 도구 — Lettuce 연결 · 날 명령 · docker · redis-cli. */
final class Redis {

    static final String HOST = "127.0.0.1";
    static final int SOLO = 18390;
    static final int MASTER = 18391;
    static final int REPLICA1 = 18392;
    static final int REPLICA2 = 18393;

    private Redis() {}

    /** 실험용 연결. 관리 명령(DEBUG SLEEP · KEYS)이 오래 걸려도 끊기지 않게 타임아웃을 길게 둔다. */
    static Conn connect(int port) {
        RedisClient client = RedisClient.create(RedisURI.builder()
                .withHost(HOST)
                .withPort(port)
                .withTimeout(Duration.ofSeconds(120))
                .build());
        return new Conn(client, client.connect());
    }

    record Conn(RedisClient client, StatefulRedisConnection<String, String> conn) implements AutoCloseable {
        RedisCommands<String, String> sync() {
            return conn.sync();
        }

        RedisAsyncCommands<String, String> async() {
            return conn.async();
        }

        @Override
        public void close() {
            conn.close();
            client.shutdown(0, 1, TimeUnit.SECONDS);
        }
    }

    static ProtocolKeyword kw(String name) {
        byte[] b = name.getBytes(StandardCharsets.US_ASCII);
        return new ProtocolKeyword() {
            @Override
            public byte[] getBytes() {
                return b;
            }

            @Override
            public String toString() {
                return name;
            }
        };
    }

    static CommandArgs<String, String> args(String... a) {
        CommandArgs<String, String> args = new CommandArgs<>(StringCodec.UTF8);
        for (String s : a) args.add(s);
        return args;
    }

    /** +OK 처럼 상태로 답하는 명령 (DEBUG SLEEP · DEBUG POPULATE). */
    static String status(RedisCommands<String, String> c, String cmd, String... a) {
        return c.dispatch(kw(cmd), new StatusOutput<>(StringCodec.UTF8), args(a));
    }

    /** 정수로 답하는 명령 (MEMORY USAGE … SAMPLES 0). */
    static Long integer(RedisCommands<String, String> c, String cmd, String... a) {
        return c.dispatch(kw(cmd), new IntegerOutput<>(StringCodec.UTF8), args(a));
    }

    /** INFO 한 줄의 값. 예: info(c, "replication", "master_repl_offset") */
    static String info(RedisCommands<String, String> c, String section, String field) {
        for (String line : c.info(section).split("\r\n")) {
            if (line.startsWith(field + ":")) return line.substring(field.length() + 1);
        }
        return null;
    }

    /** docker 명령. 표준 출력과 오류를 합쳐 돌려준다. */
    static String docker(String... a) {
        List<String> cmd = new ArrayList<>();
        cmd.add("docker");
        cmd.addAll(List.of(a));
        try {
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            p.getInputStream().transferTo(out);
            p.waitFor(120, TimeUnit.SECONDS);
            return out.toString(StandardCharsets.UTF_8).strip();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** 컨테이너 안의 redis-cli. 학습자가 직접 칠 명령과 같은 모양으로 찍는다. */
    static String cli(String container, String... a) {
        List<String> cmd = new ArrayList<>(List.of("exec", container, "redis-cli"));
        cmd.addAll(List.of(a));
        return docker(cmd.toArray(String[]::new));
    }

    static double ms(long fromNs) {
        return (System.nanoTime() - fromNs) / 1e6;
    }

    static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
