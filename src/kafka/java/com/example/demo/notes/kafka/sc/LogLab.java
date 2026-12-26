package com.example.demo.notes.kafka.sc;

import com.example.demo.notes.kafka.common.Box;
import com.example.demo.notes.kafka.common.Kit;
import java.util.ArrayList;
import java.util.List;

/**
 * log: Kafka 에 딸려 오는 명령(kafka-console-producer · -consumer · kafka-consumer-groups)만으로
 * 토픽 · 파티션 · 오프셋 · 컨슈머 그룹 · LAG · 다시 읽기 · auto.offset.reset=latest 를 본다.
 * 명령은 브로커 1 컨테이너 안에서 돈다(docker exec). 긴 칸은 줄여서 찍는다.
 */
public final class LogLab {

    static final String BS = "kafka-lab-1:19092";

    private LogLab() {}

    public static void run(Lab lab) {
        String t = Kit.fresh("orders");
        String id = t.substring(t.indexOf('-') + 1); // 그룹 이름도 실행마다 새로(앞 실행의 그룹과 섞이지 않게)
        String g1 = "g1-" + id;
        String g2 = "g2-" + id;
        String g3 = "g3-" + id;
        show(
                "kafka-topics --create --topic " + t + " --partitions 3 --replication-factor 3",
                Box.cli(
                        "kafka-topics",
                        "--bootstrap-server",
                        BS,
                        "--create",
                        "--topic",
                        t,
                        "--partitions",
                        "3",
                        "--replication-factor",
                        "3"));
        show(
                "kafka-topics --describe --topic " + t,
                compactDescribe(Box.cli("kafka-topics", "--bootstrap-server", BS, "--describe", "--topic", t)));

        String six =
                "order-1:created\norder-2:created\norder-3:created\norder-1:paid\norder-2:paid\norder-1:cancelled\n";
        produce(t, six);
        System.out.println("(키:값 여섯 줄을 보냈다 — order-1 셋 · order-2 둘 · order-3 하나)");
        System.out.println();
        show("kafka-console-consumer --group " + g1 + " --from-beginning --max-messages 6", consume(t, g1, true, 6));
        show("kafka-consumer-groups --describe --group " + g1, groups(g1));

        produce(t, "order-3:paid\norder-2:cancelled\norder-3:cancelled\n");
        System.out.println("(세 줄을 더 보냈다. " + g1 + " 은 아직 안 읽었다)");
        System.out.println();
        show("kafka-consumer-groups --describe --group " + g1, groups(g1));
        show("kafka-console-consumer --group " + g2 + " --from-beginning --max-messages 9", consume(t, g2, true, 9));
        show(
                "kafka-consumer-groups --reset-offsets --group " + g1 + " --topic " + t + " --to-earliest --execute",
                compact(Box.cli(
                        "kafka-consumer-groups",
                        "--bootstrap-server",
                        BS,
                        "--group",
                        g1,
                        "--topic",
                        t,
                        "--reset-offsets",
                        "--to-earliest",
                        "--execute")));
        show("kafka-console-consumer --group " + g1 + " --max-messages 9 (되감은 뒤)", consume(t, g1, false, 9));
        show(
                "kafka-console-consumer --group " + g3 + " --timeout-ms 8000 (--from-beginning 없음)",
                consume(t, g3, false, 0));
    }

    static void produce(String t, String lines) {
        Box.cliIn(
                lines,
                "kafka-console-producer",
                "--bootstrap-server",
                BS,
                "--topic",
                t,
                "--property",
                "parse.key=true",
                "--property",
                "key.separator=:");
    }

    static String consume(String t, String group, boolean fromBeginning, int max) {
        List<String> cmd = new ArrayList<>(List.of(
                "kafka-console-consumer",
                "--bootstrap-server",
                BS,
                "--topic",
                t,
                "--group",
                group,
                "--property",
                "print.partition=true",
                "--property",
                "print.offset=true",
                "--property",
                "print.key=true"));
        if (fromBeginning) {
            cmd.add("--from-beginning");
        }
        if (max > 0) {
            cmd.addAll(List.of("--max-messages", String.valueOf(max), "--timeout-ms", "30000"));
        } else {
            cmd.addAll(List.of("--timeout-ms", "8000"));
        }
        String out = Box.cli(cmd.toArray(String[]::new));
        StringBuilder b = new StringBuilder();
        for (String l : out.split("\n")) {
            if (l.startsWith("[") || l.contains("TimeoutException") || l.startsWith("\tat ") || l.isBlank()) {
                continue; // 타임아웃으로 끝날 때의 스택은 뺀다
            }
            b.append(l.replace("\t", "  ")).append('\n');
        }
        return b.toString();
    }

    static String groups(String g) {
        return compactGroups(Box.cli("kafka-consumer-groups", "--bootstrap-server", BS, "--describe", "--group", g));
    }

    /** GROUP TOPIC PARTITION CURRENT-OFFSET LOG-END-OFFSET LAG CONSUMER-ID HOST CLIENT-ID 에서 넷만. */
    static String compactGroups(String out) {
        StringBuilder b = new StringBuilder();
        for (String l : out.split("\n")) {
            String[] f = l.trim().split("\\s+");
            if (f.length >= 6 && (f[0].equals("GROUP") || f.length >= 9)) {
                b.append(String.format("%-9s %-14s %-14s %-4s %s%n", f[2], f[3], f[4], f[5], shortId(f[6])));
            } else if (!l.isBlank()) {
                b.append(l).append('\n');
            }
        }
        return b.toString();
    }

    static String shortId(String id) {
        return id.length() > 24 ? id.substring(0, 24) + "…" : id;
    }

    static String compactDescribe(String out) {
        StringBuilder b = new StringBuilder();
        for (String l : out.split("\n")) {
            if (l.trim().startsWith("Topic:") && l.contains("Partition:")) {
                b.append(l.trim().replaceFirst("Topic: \\S+\\s+", "").replace("\t", "  "))
                        .append('\n');
            } else if (!l.isBlank()) {
                b.append(l.replaceAll("TopicId: \\S+\\s+", "").replace("\t", "  "))
                        .append('\n');
            }
        }
        return b.toString();
    }

    static String compact(String out) {
        StringBuilder b = new StringBuilder();
        for (String l : out.split("\n")) {
            String[] f = l.trim().split("\\s+");
            if (f.length == 4) {
                b.append(String.format("%-9s %-10s %s%n", f[2], f[3], ""));
            } else if (!l.isBlank()) {
                b.append(l).append('\n');
            }
        }
        return b.toString();
    }

    static void show(String cmd, String out) {
        System.out.println("$ " + cmd);
        System.out.print(out.endsWith("\n") ? out : out + "\n");
        System.out.println();
    }
}
