package com.example.demo.notes.dualwrite.lab;

import com.example.demo.notes.dualwrite.common.BrokerClient;
import com.example.demo.notes.dualwrite.common.Relay;
import com.example.demo.notes.dualwrite.common.Schema;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * relay — 릴레이 워커를 여러 개 띄우면 같은 행을 두 번 집지 않나, 빨라지나.
 *
 * outbox 에 2000건을 쌓아 두고, 워커 1 · 4 · 8개가 10건씩 집어 보낸다(브로커 왕복 1ms).
 * 집는 방식: 잠금 없음 · FOR UPDATE · FOR UPDATE SKIP LOCKED.
 */
@Component
@Profile("dualwrite")
public class RelayLab {

    private static final int ROWS = 2000;
    private static final int BATCH = 10;

    /** 마지막 실행에서 난 오류 종류. */
    private final java.util.Set<String> errorKinds = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    public RelayLab(JdbcTemplate jdbc, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.tx = tx;
    }

    public void run(FakeBroker broker) throws Exception {
        broker.setDelayMs(1);
        BrokerClient client = new BrokerClient(broker.port());
        System.out.println("\n== relay — 릴레이 워커 여러 개가 outbox 하나를 나눠 보내기");
        System.out.printf("   outbox %d건 · 한 번에 %d건씩 집기 · 브로커 왕복 1ms%n", ROWS, BATCH);
        Schema.truncate(jdbc, "outbox");
        List<Object[]> rows = new ArrayList<>();
        for (int i = 1; i <= ROWS; i++) {
            rows.add(new Object[] {(long) i, String.valueOf(i)});
        }
        jdbc.batchUpdate("INSERT INTO outbox (aggregate_id, payload, status) VALUES (?, ?, 'NEW')", rows);

        // 첫 측정이 JIT · 커넥션 준비 비용을 떠안지 않게 한 번 돌려 둔다
        runOnce(broker, client, Relay.Mode.SKIPLOCKED, 4);

        System.out.println("  집는 방식          워커  걸린 시간  보낸 횟수   중복  순서 뒤바뀜  빈손  오류");
        java.util.Set<String> kinds = new java.util.TreeSet<>();
        for (Relay.Mode mode : Relay.Mode.values()) {
            for (int workers : List.of(1, 4, 8)) {
                Result r = runOnce(broker, client, mode, workers);
                System.out.printf(
                        "  %s %4d %8dms %10d %6d %12d %5d %5d%n",
                        Text.pad(label(mode), 18), workers, r.ms, r.sent, r.dup, r.inversions, r.empty, r.errors);
                kinds.addAll(errorKinds);
            }
        }
        if (!kinds.isEmpty()) {
            System.out.println("   오류 종류: " + String.join(", ", kinds));
        }
    }

    record Result(long ms, long sent, long dup, long inversions, long empty, long errors) {}

    private Result runOnce(FakeBroker broker, BrokerClient client, Relay.Mode mode, int workers) throws Exception {
        jdbc.update("UPDATE outbox SET status = 'NEW'");
        broker.clear();
        Relay relay = new Relay(jdbc, tx, client, mode, BATCH);
        errorKinds.clear();
        ExecutorService pool = Executors.newFixedThreadPool(workers);
        long t0 = System.nanoTime();
        List<Future<int[]>> fs = new ArrayList<>();
        for (int w = 0; w < workers; w++) {
            fs.add(pool.submit(() -> {
                int errors = 0;
                int empty = 0;
                while (true) {
                    try {
                        if (relay.pollOnce() > 0) {
                            continue;
                        }
                        // 빈손: 정말 다 보냈나, 아니면 남이 잠근 행만 남았나
                        if (relay.pending() == 0) {
                            return new int[] {errors, empty};
                        }
                        empty++;
                        Thread.sleep(1);
                    } catch (RuntimeException e) {
                        errorKinds.add(e.getClass().getSimpleName());
                        errors++; // 잠금 대기 시간 초과 · 데드락 등. 다시 시도
                        if (errors > 1000) {
                            return new int[] {errors, empty};
                        }
                    }
                }
            }));
        }
        long errors = 0;
        long empty = 0;
        for (Future<int[]> f : fs) {
            int[] r = f.get();
            errors += r[0];
            empty += r[1];
        }
        long ms = (System.nanoTime() - t0) / 1_000_000;
        pool.shutdown();
        Map<String, Integer> got = broker.received();
        long sent = got.values().stream().mapToLong(Integer::longValue).sum();
        long dup = sent - got.size();
        return new Result(ms, sent, dup, inversions(broker.arrival()), empty, errors);
    }

    /** 앞에 더 큰 번호가 이미 도착해 있었던 메시지 수 = 만든 순서와 다르게 도착한 메시지. */
    static long inversions(List<String> arrival) {
        long max = 0;
        long n = 0;
        for (String s : arrival) {
            long id = Long.parseLong(s);
            if (id < max) {
                n++;
            }
            max = Math.max(max, id);
        }
        return n;
    }

    private static String label(Relay.Mode m) {
        return switch (m) {
            case NOLOCK -> "잠금 없음";
            case FORUPDATE -> "FOR UPDATE";
            case SKIPLOCKED -> "SKIP LOCKED";
        };
    }
}
