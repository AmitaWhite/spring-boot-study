package com.example.demo.notes.redis;

import static com.example.demo.notes.redis.Redis.*;

import io.lettuce.core.RedisFuture;
import io.lettuce.core.api.sync.RedisCommands;
import io.lettuce.core.codec.StringCodec;
import io.lettuce.core.output.StatusOutput;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;

/**
 * 5 · 6 · 7절 — 마스터 하나 + 레플리카 둘.
 * 마스터에 쓰는 것은 Lettuce, 레플리카를 들여다보고 승격하는 것은 컨테이너 안의 redis-cli 다
 * (네트워크를 뗐다 붙이는 장면에서도 같은 길로 묻기 위해서).
 */
final class ReplicaLab {

    static final String NET = "redis-lab-net";
    static final String M = "redis-lab-master";
    static final String R1 = "redis-lab-replica1";
    static final String R2 = "redis-lab-replica2";

    private ReplicaLab() {}

    /** 처음 모양으로: 마스터가 떠 있고, 레플리카 둘이 붙어 있고, 데이터는 비어 있다. */
    static void reset() {
        docker("start", M);
        for (String r : List.of(R1, R2)) docker("network", "connect", NET, r); // 이미 붙어 있으면 오류 문구만 돌아온다
        cli(M, "REPLICAOF", "NO", "ONE");
        cli(M, "CONFIG", "SET", "min-replicas-to-write", "0");
        cli(M, "FLUSHALL");
        for (String r : List.of(R1, R2)) cli(r, "REPLICAOF", M, "6379");
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(90);
        long nextKick = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (System.nanoTime() < deadline) {
            if (System.nanoTime() > nextKick) {
                // 첫 실행에서 2번 중 1번 wait_bgsave 에 60초 넘게 멈췄다(원인 확인 안 함). 15초마다 다시 붙인다.
                System.out.println("   (reset: 레플리카가 아직 안 붙어 REPLICAOF 를 다시 보냄)");
                for (String r : List.of(R1, R2)) cli(r, "REPLICAOF", M, "6379");
                nextKick = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
            }
            String info = cli(M, "INFO", "replication");
            String off = field(info, "master_repl_offset");
            long online = Arrays.stream(info.split("\\R"))
                    .filter(l ->
                            l.startsWith("slave") && l.contains("state=online") && l.contains("offset=" + off + ","))
                    .count();
            if (online == 2 && "0".equals(cli(R1, "DBSIZE")) && "0".equals(cli(R2, "DBSIZE"))) return;
            sleep(200);
        }
        throw new IllegalStateException("레플리카가 붙지 않았다:\n" + cli(M, "INFO", "replication"));
    }

    static String field(String info, String name) {
        for (String l : info.split("\\R"))
            if (l.startsWith(name + ":")) return l.substring(name.length() + 1).strip();
        return null;
    }

    /** INFO replication 에서 보고 싶은 줄만. */
    static void showReplication(String who, String container, String... names) {
        String info = cli(container, "INFO", "replication");
        List<String> out = new ArrayList<>();
        for (String l : info.split("\\R")) {
            for (String n : names) if (l.startsWith(n)) out.add(l.strip());
        }
        System.out.println(who + "  " + String.join("\n" + " ".repeat(who.length() + 2), out));
    }

    /** "replica1> GET k → 값" 모양으로 찍는다. */
    static String ask(String who, String container, String... cmd) {
        String r = cli(container, prepend("--no-raw", cmd)).replace("\n", " ");
        System.out.println(who + "> " + String.join(" ", cmd) + " → " + r);
        return r;
    }

    static String[] prepend(String first, String... rest) {
        String[] a = new String[rest.length + 1];
        a[0] = first;
        System.arraycopy(rest, 0, a, 1, rest.length);
        return a;
    }

    static RedisFuture<String> debugSleep(Conn c, double seconds) {
        return c.async().dispatch(kw("DEBUG"), new StatusOutput<>(StringCodec.UTF8), args("SLEEP", "" + seconds));
    }

    // ---- 5절 비동기 복제 ----------------------------------------------------------

    static void lag() throws Exception {
        reset();
        try (Conn m = connect(MASTER);
                Conn r1 = connect(REPLICA1);
                Conn r2 = connect(REPLICA2)) {
            RedisCommands<String, String> master = m.sync();
            RedisCommands<String, String> replica = r1.sync();
            System.out.println("## (1) INFO replication");
            showReplication("master  ", M, "role", "connected_slaves", "slave0", "slave1", "master_repl_offset");
            showReplication("replica1", R1, "role", "master_link_status", "slave_read_only", "slave_repl_offset");
            System.out.println("## (2) 마스터에 SET → OK 를 받자마자 replica1 에서 GET (1,000번)");
            int stale = 0;
            for (int i = 0; i < 1000; i++) {
                master.set("lag:" + i, "v" + i);
                if (!("v" + i).equals(replica.get("lag:" + i))) stale++;
            }
            System.out.printf("옛 값(없음)을 읽은 횟수 %d / 1000%n", stale);
            stale = 0;
            for (int i = 0; i < 1000; i++) {
                m.async().set("race:" + i, "v" + i); // OK 를 기다리지 않는다 — 다른 서버가 바로 읽는 셈
                if (!("v" + i).equals(replica.get("race:" + i))) stale++;
            }
            System.out.printf("OK 를 기다리지 않고 바로 replica1 에서 GET: 옛 값 %d / 1000%n", stale);

            System.out.println("## (3) replica1 을 3초 멈추고(DEBUG SLEEP 3) 그동안 마스터에 SET 100번");
            long t0 = System.nanoTime();
            RedisFuture<String> sleeping = debugSleep(r1, 3);
            sleep(100);
            for (int i = 0; i < 100; i++) master.set("slow:" + i, "v" + i);
            System.out.printf("+%.2fs 마스터 SET 100번 — 모두 OK%n", ms(t0) / 1000);
            sleep(1500);
            infoLines(
                    String.format("+%.2fs master  ", ms(t0) / 1000), master, "slave0", "slave1", "master_repl_offset");
            System.out.printf(
                    "+%.2fs replica2> GET slow:99 → %s%n",
                    ms(t0) / 1000, r2.sync().get("slow:99"));
            RedisFuture<String> late = r1.async().get("slow:99"); // 같은 연결이라 DEBUG SLEEP 뒤에 선다
            System.out.printf("+%.2fs replica1> GET slow:99 를 보냄%n", ms(t0) / 1000);
            String v = late.get();
            System.out.printf("+%.2fs replica1 의 답 → %s%n", ms(t0) / 1000, v);
            sleeping.get();
            sleep(100);
            infoLines(
                    String.format("+%.2fs master  ", ms(t0) / 1000), master, "slave0", "slave1", "master_repl_offset");
        }
    }

    /** Lettuce 로 INFO replication 을 물어 보고 싶은 줄만 찍는다 (docker exec 보다 빠르다). */
    static void infoLines(String who, RedisCommands<String, String> c, String... names) {
        List<String> out = new ArrayList<>();
        for (String l : c.info("replication").split("\\R")) {
            for (String n : names) if (l.startsWith(n)) out.add(l.strip());
        }
        System.out.println(who + String.join("\n" + " ".repeat(who.length()), out));
    }

    // ---- 6절 장애 조치에서 잃는 쓰기 --------------------------------------------------

    static void failover() throws Exception {
        System.out.println("## (1) 쓰기 10,000번(OK 를 다 받음) 직후 마스터를 죽이고(docker kill) replica1 을 승격");
        reset();
        try (Conn m = connect(MASTER)) {
            List<RedisFuture<String>> fs = new ArrayList<>();
            for (int i = 0; i < 10_000; i++) fs.add(m.async().set("fo:" + i, "v"));
            for (RedisFuture<String> f : fs) f.get();
            long s = System.nanoTime();
            docker("kill", M);
            System.out.printf("OK 10,000개 받음 → docker kill (%.0fms)%n", ms(s));
        }
        sleep(500);
        ask("replica1", R1, "DBSIZE");
        ask("replica2", R2, "DBSIZE");
        ask("replica1", R1, "REPLICAOF", "NO", "ONE");
        System.out.println("   아무도 replica2 를 새 마스터에 붙이지 않은 채 옛 마스터가 다시 뜨면 (영속화 꺼짐):");
        docker("start", M);
        long st = System.nanoTime();
        ask("master  ", M, "DBSIZE");
        String last = "";
        while (System.nanoTime() - st < TimeUnit.SECONDS.toNanos(30)) {
            String now = cli(R2, "DBSIZE");
            if (!now.equals(last)) {
                System.out.printf("   +%4.1fs replica2> DBSIZE → %s%n", ms(st) / 1000, now);
                last = now;
            }
            if (now.equals("0")) break;
            sleep(500);
        }
        showReplication("replica2", R2, "master_host", "master_link_status");

        System.out.println("## (1b) 쓰기 10,000번을 보내고 같은 연결로 곧바로 DEBUG SEGFAULT (마스터가 스스로 죽는다)");
        reset();
        try (Conn m = connect(MASTER)) {
            List<RedisFuture<String>> fs = new ArrayList<>();
            for (int i = 0; i < 10_000; i++) fs.add(m.async().set("fo:" + i, "v"));
            m.async().dispatch(kw("DEBUG"), new StatusOutput<>(StringCodec.UTF8), args("SEGFAULT"));
            int ok = 0, okMax = -1;
            for (int i = 0; i < fs.size(); i++) {
                try {
                    if ("OK".equals(fs.get(i).get(5, TimeUnit.SECONDS))) {
                        ok++;
                        okMax = i;
                    }
                } catch (Exception e) {
                    // 답을 못 받은 쓰기
                }
            }
            System.out.printf("OK 를 받은 쓰기 %,d개 (마지막 OK: fo:%d)%n", ok, okMax);
            sleep(1000);
            String inR1 = cli(R1, "DBSIZE");
            System.out.println("replica1> DBSIZE → " + inR1);
            int lost = 0;
            try (Conn r1 = connect(REPLICA1)) {
                for (int i = 0; i <= okMax; i++) {
                    if ("OK".equals(fs.get(i).toCompletableFuture().getNow(null))
                            && r1.sync().exists("fo:" + i) == 0) lost++;
                }
            }
            System.out.printf("OK 를 받았는데 replica1 에 없는 쓰기 %d개%n", lost);
        }
        System.out.println("master 컨테이너: " + docker("inspect", "-f", "{{.State.Status}} exit={{.State.ExitCode}}", M));

        System.out.println("## (2) 레플리카 둘의 네트워크를 뗀 뒤 쓰기 → 마스터를 죽이고 replica1 을 승격");
        reset();
        try (Conn m = connect(MASTER)) {
            for (String r : List.of(R1, R2)) docker("network", "disconnect", NET, r);
            sleep(200);
            System.out.println("master> SET order:1 paid → " + m.sync().set("order:1", "paid"));
            System.out.println("master> GET order:1 → " + m.sync().get("order:1"));
            showReplication("master  ", M, "connected_slaves", "master_repl_offset");
            docker("kill", M);
            for (String r : List.of(R1, R2)) docker("network", "connect", NET, r);
        }
        sleep(500);
        showReplication("replica1", R1, "master_link_status", "slave_repl_offset");
        ask("replica1", R1, "REPLICAOF", "NO", "ONE");
        ask("replica1", R1, "GET", "order:1");

        System.out.println("## (3) 레플리카 둘을 멈춘(DEBUG SLEEP 3) 동안 쓰기 → 마스터를 죽이고, 깨어난 replica1 을 승격");
        reset();
        try (Conn m = connect(MASTER);
                Conn r1 = connect(REPLICA1);
                Conn r2 = connect(REPLICA2)) {
            RedisFuture<String> a = debugSleep(r1, 3), b = debugSleep(r2, 3);
            sleep(100);
            System.out.println("master> SET order:2 paid → " + m.sync().set("order:2", "paid"));
            docker("kill", M);
            a.get();
            b.get();
        }
        sleep(500);
        ask("replica1", R1, "REPLICAOF", "NO", "ONE");
        ask("replica1", R1, "GET", "order:2");
        reset();
    }

    // ---- 7절 WAIT -----------------------------------------------------------------

    static void waitScenario() throws Exception {
        reset();
        try (Conn mc = connect(MASTER);
                Conn other = connect(MASTER);
                Conn r1 = connect(REPLICA1);
                Conn r2 = connect(REPLICA2)) {
            RedisCommands<String, String> m = mc.sync();
            System.out.println("## (1) 평소 — SET 뒤 WAIT 2 1000 을 100번");
            TreeMap<Long, Integer> got = new TreeMap<>();
            double[] t = new double[100];
            for (int i = 0; i < 100; i++) {
                m.set("w:" + i, "v");
                long s = System.nanoTime();
                got.merge(m.waitForReplication(2, 1000), 1, Integer::sum);
                t[i] = ms(s);
            }
            Arrays.sort(t);
            System.out.printf("WAIT 이 돌려준 수 %s · 걸린 시간 p50 %.2fms · max %.2fms%n", got, t[49], t[99]);

            System.out.println("## (2) replica1 만 멈춤(DEBUG SLEEP 3)");
            RedisFuture<String> a = debugSleep(r1, 3);
            sleep(100);
            m.set("w:a", "v");
            timedWait(m, 2, 1000);
            timedWait(m, 1, 1000);
            a.get();

            System.out.println("## (3) 둘 다 멈춤 — WAIT 1 1000 을 기다리는 동안 다른 클라이언트가 마스터에서 GET");
            a = debugSleep(r1, 3);
            RedisFuture<String> b = debugSleep(r2, 3);
            sleep(100);
            System.out.println("master> SET w:b paid → " + m.set("w:b", "paid"));
            RedisFuture<String> peek = other.async().get("w:b");
            Thread peeker = new Thread(() -> {
                sleep(200);
                try {
                    System.out.println("   (WAIT 중, +200ms) 다른 클라이언트 master> GET w:b → "
                            + other.async().get("w:b").get());
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            });
            peek.get();
            peeker.start();
            timedWait(m, 1, 1000);
            peeker.join();
            System.out.println("master> GET w:b → " + m.get("w:b") + "   (WAIT 이 0 이어도 지워지지 않았다)");
            a.get();
            b.get();
            sleep(200);
            System.out.println("레플리카가 깨어난 뒤 replica1> GET w:b → " + r1.sync().get("w:b"));
        }

        System.out.println("## (4) WAIT 1 이 1 을 돌려준 쓰기 — 받은 쪽이 아닌 레플리카를 승격하면");
        reset();
        try (Conn m = connect(MASTER)) {
            docker("network", "disconnect", NET, R2);
            sleep(200);
            System.out.println("master> SET w:c paid → " + m.sync().set("w:c", "paid"));
            timedWait(m.sync(), 1, 1000);
            docker("kill", M);
            docker("network", "connect", NET, R2);
        }
        sleep(500);
        ask("replica2", R2, "REPLICAOF", "NO", "ONE");
        ask("replica2", R2, "GET", "w:c");
        ask("replica1", R1, "GET", "w:c");

        System.out.println("## (5) min-replicas-to-write 1 · min-replicas-max-lag 10 — 레플리카 둘의 네트워크를 떼고 1초마다 SET");
        reset();
        cli(M, "CONFIG", "SET", "min-replicas-to-write", "1");
        cli(M, "CONFIG", "SET", "min-replicas-max-lag", "10");
        try (Conn m = connect(MASTER)) {
            for (String r : List.of(R1, R2)) docker("network", "disconnect", NET, r);
            long s = System.nanoTime();
            int ok = 0;
            for (int i = 0; i < 20; i++) {
                String r;
                try {
                    r = m.sync().set("mr:" + i, "v");
                    ok++;
                } catch (RuntimeException e) {
                    r = e.getMessage();
                }
                if (i == 0 || !r.equals("OK") || i % 5 == 0) {
                    System.out.printf("+%5.1fs SET mr:%d → %s%n", ms(s) / 1000, i, r);
                }
                if (!r.equals("OK")) break;
                sleep(1000);
            }
            System.out.printf("거절되기 전까지 OK 를 받은 쓰기 %d개 (레플리카에는 없다)%n", ok);
            showReplication("master  ", M, "connected_slaves", "slave0", "slave1");
        }
        cli(M, "CONFIG", "SET", "min-replicas-to-write", "0");
        reset();
    }

    static void timedWait(RedisCommands<String, String> m, int n, long timeout) {
        long s = System.nanoTime();
        Long r = m.waitForReplication(n, timeout);
        System.out.printf("master> WAIT %d %d → %d  (%.0fms)%n", n, timeout, r, ms(s));
    }
}
