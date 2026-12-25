package com.example.demo.notes.dualwrite.lab;

import com.example.demo.notes.dualwrite.common.BrokerClient;
import com.example.demo.notes.dualwrite.common.Relay;
import com.example.demo.notes.dualwrite.common.Schema;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * deadlock — FOR UPDATE 릴레이 워커끼리의 데드락이 어디서 오는지 조건을 하나씩 바꿔 본다 (concept 4-4절).
 *
 * 오류마다 DB 오류 코드(MySQL 1213 = 데드락, 1205 = 잠금 대기 시간 초과)와
 * 실패한 단계("집다가" / "보낸 뒤")를 센다. 보낸 뒤 실패한 묶음만 다시 보내지므로
 * 중복 = 10 × (보낸 뒤 실패) 여야 한다.
 *
 *   base    RelayLab 과 같다. 처음에 2000행을 넣고, 회차마다 같은 행을 NEW 로 되돌려 쓴다
 *   fresh   회차마다 표를 비우고 2000행을 새로 넣는다 (지운 표시가 남은 인덱스 항목이 없다)
 *   rc      base 와 같고 격리 수준만 READ COMMITTED
 *   noindex base 와 같고 (status, id) 인덱스를 뺀다
 *
 * 설정: --dw.deadlock.variants=base,fresh,rc,noindex  --dw.deadlock.workers=4,8  --dw.deadlock.reps=3
 */
@Component
@Profile("dualwrite")
public class DeadlockLab {

    private static final int ROWS = 2000;
    private static final int BATCH = 10;

    private final JdbcTemplate jdbc;
    private final PlatformTransactionManager tm;
    private final Environment env;

    public DeadlockLab(JdbcTemplate jdbc, PlatformTransactionManager tm, Environment env) {
        this.jdbc = jdbc;
        this.tm = tm;
        this.env = env;
    }

    record Run(long ms, long dup, int deadlock, int timeout, int other, int failedAfterSend) {}

    public void run(FakeBroker broker) throws Exception {
        broker.setDelayMs(1);
        BrokerClient client = new BrokerClient(broker.port());
        List<String> variants = list("dw.deadlock.variants", "base,fresh,rc,noindex");
        List<Integer> workers = list("dw.deadlock.workers", "4,8").stream()
                .map(Integer::parseInt)
                .toList();
        int reps = Integer.parseInt(env.getProperty("dw.deadlock.reps", "3"));

        System.out.println("\n== deadlock — FOR UPDATE 릴레이의 데드락은 어디서 오나");
        System.out.printf("   outbox %d건 · %d건씩 집기 · 칸마다 %d회 · 시간은 중앙값, 나머지는 합계%n", ROWS, BATCH, reps);
        System.out.println("   데드락 = 오류 코드 1213, 대기 초과 = 1205, 보낸 뒤 = 브로커로 보낸 다음 실패");
        System.out.println("  " + Text.pad("조건", 24) + "워커  걸린 시간   중복  데드락  대기 초과  보낸 뒤");

        fill(); // 첫 측정이 준비 비용을 떠안지 않게 한 번 돌려 둔다
        once(client, broker, txFor("base"), 4);

        for (String v : variants) {
            fill();
            if (v.equals("noindex")) {
                dropIndex();
            }
            try {
                for (int w : workers) {
                    List<Run> runs = new ArrayList<>();
                    for (int r = 0; r < reps; r++) {
                        if (v.equals("fresh")) {
                            fill();
                        } else {
                            jdbc.update("UPDATE outbox SET status = 'NEW'");
                        }
                        runs.add(once(client, broker, txFor(v), w));
                    }
                    long[] ms = runs.stream().mapToLong(Run::ms).sorted().toArray();
                    long dup = runs.stream().mapToLong(Run::dup).sum();
                    int dl = runs.stream().mapToInt(Run::deadlock).sum();
                    int to = runs.stream().mapToInt(Run::timeout).sum();
                    int other = runs.stream().mapToInt(Run::other).sum();
                    int after = runs.stream().mapToInt(Run::failedAfterSend).sum();
                    System.out.printf(
                            "  %s%4d %8dms %6d %7d %10d %8d%s%n",
                            Text.pad(label(v), 24),
                            w,
                            ms[ms.length / 2],
                            dup,
                            dl,
                            to,
                            after,
                            other > 0 ? "  기타 " + other : "");
                }
            } finally {
                if (v.equals("noindex")) {
                    jdbc.execute("CREATE INDEX outbox_status_id ON outbox (status, id)");
                }
            }
        }
    }

    private Run once(BrokerClient client, FakeBroker broker, TransactionTemplate tx, int workers) throws Exception {
        broker.clear();
        Relay relay = new Relay(jdbc, tx, client, Relay.Mode.FORUPDATE, BATCH);
        AtomicInteger deadlock = new AtomicInteger();
        AtomicInteger timeout = new AtomicInteger();
        AtomicInteger other = new AtomicInteger();
        AtomicInteger after = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(workers);
        long t0 = System.nanoTime();
        List<Future<?>> fs = new ArrayList<>();
        for (int i = 0; i < workers; i++) {
            fs.add(pool.submit(() -> {
                int errors = 0;
                while (errors < 1000) {
                    try {
                        if (relay.pollOnce() > 0) {
                            continue;
                        }
                        if (relay.pending() == 0) {
                            return null;
                        }
                        Thread.sleep(1);
                    } catch (RuntimeException e) {
                        errors++;
                        if ("sent".equals(Relay.PHASE.get())) {
                            after.incrementAndGet();
                        }
                        switch (vendorCode(e)) {
                            case 1213 -> deadlock.incrementAndGet();
                            case 1205 -> timeout.incrementAndGet();
                            default -> other.incrementAndGet();
                        }
                    }
                }
                return null;
            }));
        }
        for (Future<?> f : fs) {
            f.get();
        }
        long ms = (System.nanoTime() - t0) / 1_000_000;
        pool.shutdown();
        Map<String, Integer> got = broker.received();
        long sent = got.values().stream().mapToLong(Integer::longValue).sum();
        return new Run(ms, sent - got.size(), deadlock.get(), timeout.get(), other.get(), after.get());
    }

    private TransactionTemplate txFor(String variant) {
        TransactionTemplate t = new TransactionTemplate(tm);
        if (variant.equals("rc")) {
            t.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        }
        return t;
    }

    private void fill() {
        Schema.truncate(jdbc, "outbox");
        List<Object[]> rows = new ArrayList<>();
        for (int i = 1; i <= ROWS; i++) {
            rows.add(new Object[] {(long) i, String.valueOf(i)});
        }
        jdbc.batchUpdate("INSERT INTO outbox (aggregate_id, payload, status) VALUES (?, ?, 'NEW')", rows);
    }

    private void dropIndex() {
        try {
            jdbc.execute("DROP INDEX outbox_status_id ON outbox"); // MySQL
        } catch (RuntimeException notMySql) {
            jdbc.execute("DROP INDEX outbox_status_id"); // H2
        }
    }

    /** 예외 사슬에서 SQLException 의 DB 오류 코드를 찾는다. 없으면 0. */
    static int vendorCode(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof SQLException sql && sql.getErrorCode() != 0) {
                return sql.getErrorCode();
            }
        }
        return 0;
    }

    private List<String> list(String key, String def) {
        return Arrays.stream(env.getProperty(key, def).split(","))
                .map(String::strip)
                .toList();
    }

    private static String label(String v) {
        return switch (v) {
            case "base" -> "기본 (행 재사용)";
            case "fresh" -> "회차마다 새 행";
            case "rc" -> "READ COMMITTED";
            case "noindex" -> "(status,id) 인덱스 없음";
            default -> v;
        };
    }
}
