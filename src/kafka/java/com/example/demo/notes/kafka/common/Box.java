package com.example.demo.notes.kafka.common;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;

/**
 * 실험용 Kafka 묶음 kafka-lab (docs/notes/kafka/docker-compose.yml).
 *
 * - 받아 둔 이미지 confluentinc/cp-kafka:7.4.0 만 쓴다(pull_policy: never).
 * - 컨테이너 이름은 kafka-lab-controller · kafka-lab-1 ~ 3. 이 랩이 만든 이름만 죽이고 · 멈추고 · 지운다.
 * - 맥에서는 127.0.0.1:18371 ~ 18373 으로 붙는다.
 */
public final class Box {

    public static final String PROJECT = "kafka-lab";
    public static final String BOOTSTRAP = "127.0.0.1:18371,127.0.0.1:18372,127.0.0.1:18373";

    private Box() {}

    public static String compose() {
        return System.getProperty("kafka.compose", "docs/notes/kafka/docker-compose.yml");
    }

    public static String name(int broker) {
        return "kafka-lab-" + broker;
    }

    /** 멈춘 브로커는 풀고, 꺼진 것은 켜고, 없으면 compose up. 브로커 셋이 보일 때까지 기다린다. */
    public static void up() {
        boolean missing = false;
        for (String n : List.of("kafka-lab-controller", name(1), name(2), name(3))) {
            String st = sh(List.of("docker", "inspect", "-f", "{{.State.Status}}", n), true)
                    .trim();
            if (st.equals("paused")) {
                sh(List.of("docker", "unpause", n), false);
            } else if (st.equals("exited") || st.equals("created")) {
                sh(List.of("docker", "start", n), false);
            } else if (!st.equals("running")) {
                missing = true;
            }
        }
        if (missing) {
            sh(List.of("docker", "compose", "-f", compose(), "-p", PROJECT, "up", "-d"), false);
        }
        waitBrokers(3, 120_000);
    }

    public static void down() {
        System.out.println(sh(List.of("docker", "compose", "-f", compose(), "-p", PROJECT, "down", "-v"), true)
                .trim());
    }

    public static Admin admin() {
        Properties p = new Properties();
        p.put(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, BOOTSTRAP);
        p.put(AdminClientConfig.REQUEST_TIMEOUT_MS_CONFIG, 5000);
        p.put(AdminClientConfig.DEFAULT_API_TIMEOUT_MS_CONFIG, 10000);
        return Admin.create(p);
    }

    /** 살아 있는 브로커가 n 개 보일 때까지. */
    public static void waitBrokers(int n, long timeoutMs) {
        long until = System.currentTimeMillis() + timeoutMs;
        while (true) {
            try (Admin a = admin()) {
                if (a.describeCluster().nodes().get().size() >= n) {
                    return;
                }
            } catch (Exception e) {
                // 아직 안 떴다
            }
            if (System.currentTimeMillis() > until) {
                throw new IllegalStateException("브로커 " + n + "개가 " + timeoutMs / 1000 + "초 안에 보이지 않았다");
            }
            sleep(1000);
        }
    }

    public static void kill(int broker) {
        sh(List.of("docker", "kill", name(broker)), false);
    }

    public static void start(int broker) {
        sh(List.of("docker", "start", name(broker)), false);
    }

    public static void pause(int broker) {
        sh(List.of("docker", "pause", name(broker)), false);
    }

    public static void unpause(int broker) {
        sh(List.of("docker", "unpause", name(broker)), false);
    }

    /** 브로커 1 안에서 Kafka 명령(kafka-topics 등)을 돌려 출력을 돌려준다. */
    public static String cli(String... args) {
        List<String> cmd = new ArrayList<>(List.of("docker", "exec", name(1)));
        cmd.addAll(List.of(args));
        return sh(cmd, true);
    }

    /** 표준 입력을 주고 브로커 1 안에서 명령을 돌린다. */
    public static String cliIn(String input, String... args) {
        List<String> cmd = new ArrayList<>(List.of("docker", "exec", "-i", name(1)));
        cmd.addAll(List.of(args));
        return sh(cmd, true, input);
    }

    public static String sh(List<String> cmd, boolean quiet) {
        return sh(cmd, quiet, null);
    }

    public static String sh(List<String> cmd, boolean quiet, String input) {
        try {
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            if (input != null) {
                p.getOutputStream().write(input.getBytes(StandardCharsets.UTF_8));
            }
            p.getOutputStream().close();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            int code = p.waitFor();
            if (code != 0 && !quiet) {
                throw new IllegalStateException(String.join(" ", cmd) + " 실패(" + code + "):\n" + out);
            }
            return out;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    public static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
