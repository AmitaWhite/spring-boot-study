package com.example.demo.notes.shard.sc;

import com.example.demo.notes.shard.common.Db;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 7절 — Redis Cluster 로 보는 실제 샤딩. Redis 세 대(shard-lab-redis1 ~ 3)는 컨테이너 네트워크 안에서만 돌고,
 * 명령은 docker exec 로 그 안의 redis-cli 에 보낸다.
 */
public final class RedisLab {

    static final String[] NODES = {"shard-lab-redis1", "shard-lab-redis2", "shard-lab-redis3"};

    private RedisLab() {}

    public static void run() {
        Map<String, String> ipToName = new LinkedHashMap<>();
        for (String n : NODES) {
            String ip = Db.sh(List.of(
                            "docker", "inspect", "-f", "{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}", n))
                    .trim();
            if (ip.isEmpty() || ip.contains("No such")) {
                throw new IllegalStateException(
                        n + " 가 없다. docs/notes/sharding 에서" + " docker compose --profile redis up -d 를 했나?");
            }
            ipToName.put(ip, n.substring("shard-lab-".length()));
        }
        System.out.println("# " + cli("--version").trim() + " · 마스터 3대, 복제본 없음");
        System.out.println();
        if (!cli("CLUSTER", "INFO").contains("cluster_state:ok")) {
            List<String> cmd = new ArrayList<>(List.of("--cluster", "create"));
            for (String ip : ipToName.keySet()) {
                cmd.add(ip + ":6379");
            }
            cmd.addAll(List.of("--cluster-replicas", "0", "--cluster-yes"));
            cli(cmd.toArray(String[]::new));
            for (int i = 0; i < 50 && !cli("CLUSTER", "INFO").contains("cluster_state:ok"); i++) {
                Db.sleep(200);
            }
        }
        // 슬롯 배치
        System.out.println("## 7-1 슬롯 16384개를 세 대가 나눠 맡는다 (CLUSTER NODES)");
        Map<String, int[]> range = new LinkedHashMap<>();
        for (String line : cli("CLUSTER", "NODES").split("\n")) {
            String[] f = line.trim().split(" ");
            if (f.length < 9) {
                continue;
            }
            String ip = f[1].substring(0, f[1].indexOf(':'));
            String[] r = f[8].split("-");
            range.put(ipToName.get(ip), new int[] {Integer.parseInt(r[0]), Integer.parseInt(r[1])});
        }
        Map<String, int[]> sorted = new LinkedHashMap<>();
        range.entrySet().stream()
                .sorted((x, y) -> Integer.compare(x.getValue()[0], y.getValue()[0]))
                .forEach(e -> sorted.put(e.getKey(), e.getValue()));
        range = sorted;
        for (Map.Entry<String, int[]> e : range.entrySet()) {
            System.out.printf("  %s: 슬롯 %d - %d%n", e.getKey(), e.getValue()[0], e.getValue()[1]);
        }
        System.out.println();

        System.out.println("## 7-2 키 → 슬롯 (CLUSTER KEYSLOT) · 자바로 계산한 CRC16 % 16384");
        String[] keys = {"user:1", "user:2", "user:3", "{user:1}:cart", "{user:1}:orders"};
        for (String k : keys) {
            int slot = Integer.parseInt(cli("CLUSTER", "KEYSLOT", k).trim());
            System.out.printf("  %-16s 슬롯 %5d (자바 %5d) → %s%n", k, slot, slot(k), owner(range, slot));
        }
        System.out.println();

        String user1 = owner(range, slot("user:1"));
        String other = null;
        for (int i = 2; other == null; i++) {
            String o = owner(range, slot("user:" + i));
            if (!o.equals("redis1") && !o.equals(user1)) {
                other = "user:" + i;
            }
        }
        System.out.println("## 7-3 redis1 에 붙은 클러스터 모드 아닌 클라이언트 (redis-cli, -c 없이)");
        System.out.println("  > SET " + other + " hello");
        System.out.println("  " + cli("SET", other, "hello").trim());
        System.out.println("## 7-3 같은 명령을 -c(클러스터 모드)로");
        System.out.println("  > SET " + other + " hello");
        System.out.println("  " + cliC("SET", other, "hello").trim().replace("\n", "\n  "));
        cliC("SET", "user:1", "a");
        System.out.println();

        System.out.println("## 7-4 여러 키를 한 명령에 (-c)");
        System.out.println("  > MGET user:1 " + other + "     (" + user1 + " · " + owner(range, slot(other)) + ")");
        System.out.println("  " + cliC("MGET", "user:1", other).trim());
        // 같은 서버에 있지만 슬롯이 다른 두 키
        String a = null;
        String b = null;
        for (int i = 1; b == null; i++) {
            String k = "item:" + i;
            if (owner(range, slot(k)).equals("redis1")) {
                if (a == null) {
                    a = k;
                } else if (slot(k) != slot(a)) {
                    b = k;
                }
            }
        }
        cliC("SET", a, "1");
        cliC("SET", b, "2");
        System.out.printf("  > MGET %s %s     (둘 다 redis1, 슬롯 %d · %d)%n", a, b, slot(a), slot(b));
        System.out.println("  " + cliC("MGET", a, b).trim());
        System.out.println("  > MSET {user:1}:cart c1 {user:1}:orders o1");
        System.out.println("  "
                + cliC("MSET", "{user:1}:cart", "c1", "{user:1}:orders", "o1").trim());
        System.out.println("  > MGET {user:1}:cart {user:1}:orders");
        System.out.println(
                "  " + cliC("MGET", "{user:1}:cart", "{user:1}:orders").trim().replace("\n", " · "));
        System.out.println();

        System.out.println("## 7-5 키 100,000개가 어디로 가나 (자바 CRC16 으로 계산)");
        for (String pattern : new String[] {"user:%d", "{shop:1}:item:%d"}) {
            Map<String, Integer> per = new LinkedHashMap<>();
            for (String n : range.keySet()) {
                per.put(n, 0);
            }
            java.util.Set<Integer> slots = new java.util.HashSet<>();
            for (int i = 0; i < 100_000; i++) {
                int s = slot(String.format(pattern, i));
                slots.add(s);
                per.merge(owner(range, s), 1, Integer::sum);
            }
            System.out.printf("  %-18s 쓰인 슬롯 %,6d%n      %s%n", pattern, slots.size(), per);
        }
        System.out.println();
    }

    static String owner(Map<String, int[]> range, int slot) {
        for (Map.Entry<String, int[]> e : range.entrySet()) {
            if (slot >= e.getValue()[0] && slot <= e.getValue()[1]) {
                return e.getKey();
            }
        }
        return "?";
    }

    static String cli(String... args) {
        List<String> cmd = new ArrayList<>(List.of("docker", "exec", NODES[0], "redis-cli"));
        cmd.addAll(List.of(args));
        return Db.sh(cmd);
    }

    static String cliC(String... args) {
        List<String> cmd = new ArrayList<>(List.of("docker", "exec", NODES[0], "redis-cli", "-c"));
        cmd.addAll(List.of(args));
        return Db.sh(cmd);
    }

    /** Redis Cluster 의 키 슬롯: 해시 태그 {…} 가 있으면 그 안만, CRC16(XMODEM) % 16384. */
    static int slot(String key) {
        int s = key.indexOf('{');
        if (s >= 0) {
            int e = key.indexOf('}', s + 1);
            if (e > s + 1) {
                key = key.substring(s + 1, e);
            }
        }
        return crc16(key.getBytes(StandardCharsets.UTF_8)) & 16383;
    }

    static int crc16(byte[] bytes) {
        int crc = 0;
        for (byte b : bytes) {
            crc ^= (b & 0xFF) << 8;
            for (int i = 0; i < 8; i++) {
                crc = (crc & 0x8000) != 0 ? (crc << 1) ^ 0x1021 : crc << 1;
            }
        }
        return crc & 0xFFFF;
    }
}
