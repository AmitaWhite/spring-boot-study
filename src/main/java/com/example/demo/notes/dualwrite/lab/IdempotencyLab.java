package com.example.demo.notes.dualwrite.lab;

import com.example.demo.notes.dualwrite.common.Schema;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * idem — 결제 API 에 같은 요청이 두 번 오면 (더블 클릭 · 타임아웃 뒤 재시도).
 *
 * (A) 결제 200건. 건마다 거의 동시에 2번(더블 클릭) + 조금 뒤 1번(재시도) = 600 요청.
 *     키 없음 · 키를 나중에 기록 · 키를 먼저 찜(유니크) 을 비교한다.
 *     끝에 "같은 키, 다른 금액" 20건을 보낸다.
 * (B) 키를 찜한 뒤 처리 도중 서버가 죽으면 — 키가 PROCESSING 으로 남는다.
 *
 * PG(결제 대행사)는 가짜: 승인 한 번에 20ms. 승인 횟수를 센다.
 */
@Component
@Profile("dualwrite")
public class IdempotencyLab {

    private static final int PAYMENTS = 200;
    private static final int PG_MS = 20;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    public IdempotencyLab(JdbcTemplate jdbc, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.tx = tx;
    }

    /** HTTP 응답 흉내: 상태 코드 + 본문. */
    record Resp(int status, String body) {}

    /** 가짜 PG. idemAware 면 PG 도 같은 키의 두 번째 승인 요청에 처음 승인 결과를 돌려준다. */
    static final class FakePg {
        final AtomicInteger charges = new AtomicInteger();
        final Map<String, String> byKey = new ConcurrentHashMap<>();
        final boolean idemAware;

        FakePg(boolean idemAware) {
            this.idemAware = idemAware;
        }

        String charge(String key, int amount) {
            sleep(PG_MS);
            if (idemAware && key != null) {
                return byKey.computeIfAbsent(key, k -> "pg-" + charges.incrementAndGet());
            }
            return "pg-" + charges.incrementAndGet();
        }
    }

    enum Way {
        NONE("① 키 없음"),
        LOOSE("② 처리 후 키 기록"),
        CLAIM("③ 키 먼저 찜(유니크)");

        final String label;

        Way(String label) {
            this.label = label;
        }
    }

    public void run() throws Exception {
        System.out.println("\n== idem — 결제 API 에 같은 요청이 두 번 오면");
        System.out.printf("(A) 결제 %d건 × (거의 동시에 2번 + 조금 뒤 1번) = 요청 %d개 · PG 승인 %dms%n", PAYMENTS, PAYMENTS * 3, PG_MS);
        System.out.println("  방식                   PG 승인   응답 코드");
        for (Way way : Way.values()) {
            Schema.truncate(jdbc, "idempotency_key", "idem_loose", "payments");
            FakePg pg = new FakePg(false);
            Map<Integer, AtomicInteger> codes = new TreeMap<>();
            ExecutorService pool = Executors.newFixedThreadPool(16);
            List<Future<?>> fs = new ArrayList<>();
            for (int i = 1; i <= PAYMENTS; i++) {
                String key = "pay-" + i;
                fs.add(pool.submit(() -> {
                    CountDownLatch go = new CountDownLatch(1);
                    Thread a = Thread.ofVirtual().start(() -> record(codes, await(go, () -> pay(way, pg, key, 1000))));
                    Thread b = Thread.ofVirtual().start(() -> record(codes, await(go, () -> pay(way, pg, key, 1000))));
                    go.countDown();
                    a.join();
                    b.join();
                    return null;
                }));
            }
            for (Future<?> f : fs) {
                f.get();
            }
            for (int i = 1; i <= PAYMENTS; i++) { // 조금 뒤 재시도
                record(codes, pay(way, pg, "pay-" + i, 1000));
            }
            pool.shutdown();
            String extra = "";
            if (way == Way.CLAIM) {
                Map<Integer, AtomicInteger> c2 = new TreeMap<>();
                for (int i = 1; i <= 20; i++) {
                    record(c2, pay(way, pg, "pay-" + i, 2000)); // 같은 키, 다른 금액
                }
                extra = "%n     └ 같은 키 · 다른 금액 20건 → ".formatted() + format(c2);
            }
            System.out.printf("  %s %7d   %s%s%n", Text.pad(way.label, 22), pg.charges.get(), format(codes), extra);
        }

        runCrash();
        runShortLease();
    }

    // ---------------------------------------------------------------- 결제 API

    Resp pay(Way way, FakePg pg, String key, int amount) {
        return switch (way) {
            case NONE -> {
                String pgId = pg.charge(null, amount);
                jdbc.update("INSERT INTO payments (idem_key, amount) VALUES (NULL, ?)", amount);
                yield new Resp(201, pgId);
            }
            case LOOSE -> {
                List<String> saved =
                        jdbc.queryForList("SELECT response FROM idem_loose WHERE idem_key = ?", String.class, key);
                if (!saved.isEmpty()) {
                    yield new Resp(200, saved.get(0)); // 저장된 응답 재사용
                }
                String pgId = pg.charge(key, amount);
                tx.executeWithoutResult(s -> {
                    jdbc.update("INSERT INTO payments (idem_key, amount) VALUES (?, ?)", key, amount);
                    jdbc.update("INSERT INTO idem_loose (idem_key, response) VALUES (?, ?)", key, pgId);
                });
                yield new Resp(201, pgId);
            }
            case CLAIM -> claimAndPay(pg, key, amount, false, 0);
        };
    }

    /**
     * ③ 키를 먼저 찜한다: INSERT (키, 요청 지문, PROCESSING) — 유니크라 한 요청만 성공.
     * 실패한 쪽은 저장된 행을 보고: 지문이 다르면 422, 끝났으면 저장된 응답(200), 처리 중이면 409.
     *
     * crashAfterCharge: PG 승인 뒤 서버가 죽은 것처럼 예외를 던지고 끝낸다 (키는 PROCESSING 으로 남는다).
     * leaseMs > 0: PROCESSING 이 이만큼 오래됐으면 "주인이 죽었다"고 보고 넘겨받는다.
     */
    Resp claimAndPay(FakePg pg, String key, int amount, boolean crashAfterCharge, long leaseMs) {
        String hash = String.valueOf(amount); // 실제로는 요청 본문의 해시
        try {
            jdbc.update(
                    "INSERT INTO idempotency_key (idem_key, request_hash, status, locked_at) "
                            + "VALUES (?, ?, 'PROCESSING', ?)",
                    key,
                    hash,
                    now());
        } catch (DataIntegrityViolationException taken) {
            Map<String, Object> row = jdbc.queryForMap(
                    "SELECT request_hash, status, response, locked_at FROM idempotency_key WHERE idem_key = ?", key);
            if (!hash.equals(row.get("request_hash"))) {
                return new Resp(422, "같은 키, 다른 요청");
            }
            if ("COMPLETED".equals(row.get("status"))) {
                return new Resp(200, (String) row.get("response"));
            }
            long age = System.currentTimeMillis() - ((Timestamp) row.get("locked_at")).getTime();
            if (leaseMs <= 0 || age < leaseMs) {
                return new Resp(409, "처리 중");
            }
            // 오래된 PROCESSING 넘겨받기: 조건부 UPDATE 라 동시에 여럿이 와도 한 명만 성공
            int took = jdbc.update(
                    "UPDATE idempotency_key SET locked_at = ? WHERE idem_key = ? "
                            + "AND status = 'PROCESSING' AND locked_at = ?",
                    now(),
                    key,
                    row.get("locked_at"));
            if (took == 0) {
                return new Resp(409, "처리 중");
            }
        }
        String pgId = pg.charge(key, amount); // PG 에도 같은 키를 넘긴다 (PG 가 무시할 수도 있다)
        if (crashAfterCharge) {
            throw new IllegalStateException("서버가 죽음 (흉내)");
        }
        tx.executeWithoutResult(s -> {
            jdbc.update("INSERT INTO payments (idem_key, amount) VALUES (?, ?)", key, amount);
            jdbc.update("UPDATE idempotency_key SET status = 'COMPLETED', response = ? WHERE idem_key = ?", pgId, key);
        });
        return new Resp(201, pgId);
    }

    // ---------------------------------------------------------------- (B) 처리 중에 죽으면

    private void runCrash() throws Exception {
        int n = 20;
        System.out.printf("%n(B) 키를 찜하고 PG 승인까지 한 뒤 서버가 죽음 %d건 → 0.3초 뒤 재시도%n", n);
        System.out.println("  재시도를 받는 쪽                       재시도 응답   PG 승인   결제 기록");
        record Case(String label, long leaseMs, boolean pgIdem) {}
        for (Case c : List.of(
                new Case("임대 시간 없음", 0, false),
                new Case("임대 시간 0.2초", 200, false),
                new Case("임대 시간 0.2초 + PG 에도 같은 키", 200, true))) {
            Schema.truncate(jdbc, "idempotency_key", "payments");
            FakePg pg = new FakePg(c.pgIdem);
            for (int i = 1; i <= n; i++) {
                try {
                    claimAndPay(pg, "crash-" + i, 1000, true, c.leaseMs);
                } catch (IllegalStateException died) {
                    // 응답을 못 받은 클라이언트
                }
            }
            sleep(300);
            Map<Integer, AtomicInteger> codes = new TreeMap<>();
            for (int i = 1; i <= n; i++) {
                record(codes, claimAndPay(pg, "crash-" + i, 1000, false, c.leaseMs));
            }
            Integer rows = jdbc.queryForObject("SELECT COUNT(*) FROM payments", Integer.class);
            System.out.printf(
                    "  %s %s %7d %10d%n", Text.pad(c.label, 38), Text.pad(format(codes), 12), pg.charges.get(), rows);
        }
    }

    // ---------------------------------------------------------------- (C) 임대가 처리 시간보다 짧으면

    /**
     * 주인이 살아서 PG 승인(20ms)을 기다리는 중인데, 15ms 뒤 온 재시도가 임대(10ms)가 지났다고 보고 넘겨받는다.
     * 넘겨받기 자체는 조건부 UPDATE 라 한 명만 성공하지만, 원래 주인은 자기가 밀려난 줄 모르고 계속 진행한다.
     */
    private void runShortLease() throws Exception {
        int n = 20;
        System.out.printf("%n(C) 처리 중인 요청이 살아 있는데 15ms 뒤 재시도 %d건 (PG 승인 %dms)%n", n, PG_MS);
        System.out.println("  재시도를 받는 쪽                   응답 (두 요청 합)        PG 승인 결제 기록");
        record Case(String label, long leaseMs, boolean pgIdem) {}
        for (Case c : List.of(
                new Case("임대 시간 1초", 1000, false),
                new Case("임대 시간 10ms", 10, false),
                new Case("임대 시간 10ms + PG 에도 같은 키", 10, true))) {
            Schema.truncate(jdbc, "idempotency_key", "payments");
            FakePg pg = new FakePg(c.pgIdem);
            Map<Integer, AtomicInteger> codes = new TreeMap<>();
            for (int i = 1; i <= n; i++) {
                String key = "slow-" + i;
                Thread first =
                        Thread.ofVirtual().start(() -> record(codes, claimAndPay(pg, key, 1000, false, c.leaseMs)));
                sleep(15);
                record(codes, claimAndPay(pg, key, 1000, false, c.leaseMs));
                first.join();
            }
            Integer rows = jdbc.queryForObject("SELECT COUNT(*) FROM payments", Integer.class);
            System.out.printf(
                    "  %s %s %5d %8d%n", Text.pad(c.label, 34), Text.pad(format(codes), 24), pg.charges.get(), rows);
        }
    }

    // ---------------------------------------------------------------- 도우미

    private static Timestamp now() {
        return new Timestamp(System.currentTimeMillis());
    }

    private static void record(Map<Integer, AtomicInteger> codes, Resp r) {
        if (r == null) {
            return;
        }
        synchronized (codes) {
            codes.computeIfAbsent(r.status, k -> new AtomicInteger()).incrementAndGet();
        }
    }

    private static String format(Map<Integer, AtomicInteger> codes) {
        StringBuilder sb = new StringBuilder();
        synchronized (codes) {
            codes.forEach((k, v) ->
                    sb.append(sb.isEmpty() ? "" : " · ").append(k).append("×").append(v.get()));
        }
        return sb.toString();
    }

    private static Resp await(CountDownLatch go, java.util.function.Supplier<Resp> s) {
        try {
            go.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
        return s.get();
    }

    static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
