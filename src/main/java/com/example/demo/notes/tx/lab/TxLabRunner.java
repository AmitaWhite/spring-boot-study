package com.example.demo.notes.tx.lab;

import com.example.demo.notes.tx.domain.AuditLogRepository;
import com.example.demo.notes.tx.domain.Stock;
import com.example.demo.notes.tx.domain.StockRepository;
import com.example.demo.notes.tx.domain.VersionedStock;
import com.example.demo.notes.tx.domain.VersionedStockRepository;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.LongPredicate;
import javax.sql.DataSource;
import org.springframework.aop.support.AopUtils;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 시나리오를 골라 실행하고 결과를 표로 찍은 뒤 앱을 끝낸다.
 *
 *   ./gradlew -q txLab -Pscenario=proxy|rollback|propagation|readonly|event|stock|pool|longtx|acquire|all
 */
@Component
@Profile("tx")
public class TxLabRunner implements CommandLineRunner {

    private final ConfigurableApplicationContext ctx;
    private final Environment env;
    private final StockRepository stocks;
    private final VersionedStockRepository versioned;
    private final AuditLogRepository logs;
    private final StockService stockService;
    private final StockFacades facades;
    private final PropagationLab propagation;
    private final RollbackLab rollback;
    private final SelfInvocationLab self;
    private final ReadOnlyLab readOnly;
    private final EventLab events;
    private final PoolLab poolLab;
    private final PoolStats pool;
    private final DataSource dataSource;

    public TxLabRunner(
            ConfigurableApplicationContext ctx,
            Environment env,
            StockRepository stocks,
            VersionedStockRepository versioned,
            AuditLogRepository logs,
            StockService stockService,
            StockFacades facades,
            PropagationLab propagation,
            RollbackLab rollback,
            SelfInvocationLab self,
            ReadOnlyLab readOnly,
            EventLab events,
            PoolLab poolLab,
            PoolStats pool,
            DataSource dataSource) {
        this.ctx = ctx;
        this.env = env;
        this.stocks = stocks;
        this.versioned = versioned;
        this.logs = logs;
        this.stockService = stockService;
        this.facades = facades;
        this.propagation = propagation;
        this.rollback = rollback;
        this.self = self;
        this.readOnly = readOnly;
        this.events = events;
        this.poolLab = poolLab;
        this.pool = pool;
        this.dataSource = dataSource;
    }

    /** H2(기본)가 아니면 어느 DB 에서 돌렸는지 맨 위에 찍는다. H2 면 아무것도 안 찍어 출력이 runbook.md 의 기록과 같은 모양이다. */
    private void printDatabase() throws Exception {
        try (Connection c = dataSource.getConnection()) {
            var meta = c.getMetaData();
            if (meta.getDatabaseProductName().equals("H2")) {
                return;
            }
            String iso = switch (c.getTransactionIsolation()) {
                case Connection.TRANSACTION_READ_COMMITTED -> "READ COMMITTED";
                case Connection.TRANSACTION_REPEATABLE_READ -> "REPEATABLE READ";
                case Connection.TRANSACTION_SERIALIZABLE -> "SERIALIZABLE";
                default -> "READ UNCOMMITTED";
            };
            System.out.printf(
                    "%nDB: %s %s, 기본 격리 수준 %s%n", meta.getDatabaseProductName(), meta.getDatabaseProductVersion(), iso);
        }
    }

    @Override
    public void run(String... args) throws Exception {
        printDatabase();
        String scenario = env.getProperty("tx.scenario", "all");
        List<String> all =
                List.of("proxy", "rollback", "propagation", "readonly", "event", "stock", "pool", "longtx", "acquire");
        for (String s : scenario.equals("all") ? all : List.of(scenario.split(","))) {
            switch (s) {
                case "proxy" -> proxy();
                case "rollback" -> rollback();
                case "propagation" -> propagation();
                case "readonly" -> readonly();
                case "event" -> event();
                case "stock" -> stock();
                case "pool" -> poolDeadlock();
                case "longtx" -> longTx();
                case "acquire" -> acquire();
                default -> System.out.println("모르는 시나리오: " + s);
            }
        }
        System.exit(SpringApplication.exit(ctx));
    }

    // ------------------------------------------------------------------ proxy

    void proxy() {
        title("proxy — @Transactional 은 프록시가 처리한다");
        Object bean = stockService;
        System.out.println("  주입받은 객체의 클래스:");
        System.out.println("    " + bean.getClass().getName());
        System.out.println("  프록시 뒤의 진짜 클래스:");
        System.out.println("    " + AopUtils.getTargetClass(bean).getName());
        System.out.println("  AopUtils.isAopProxy  = " + AopUtils.isAopProxy(bean));
        System.out.println("  러너 안 트랜잭션 활성  = " + TransactionSynchronizationManager.isActualTransactionActive());

        System.out.println();
        System.out.println("  ① 바깥에서 프록시를 거쳐 inner() 호출");
        logs.deleteAll();
        tryRun(() -> self.inner("프록시 경유"));
        System.out.println("    남은 로그 = " + logs.messages());

        System.out.println("  ② outer() 안에서 this.inner() 호출 (자기 호출)");
        logs.deleteAll();
        tryRun(() -> self.outer("자기 호출"));
        System.out.println("    남은 로그 = " + logs.messages());
    }

    // ------------------------------------------------------------------ rollback

    void rollback() {
        title("rollback — 어떤 예외에서 롤백되나");
        System.out.println("  " + pad("메서드", 23) + pad("던진 예외", 23) + "저장한 행");
        rollbackCase("uncheckedException", rollback::uncheckedException);
        rollbackCase("checkedException", rollback::checkedException);
        rollbackCase("checked + rollbackFor", rollback::checkedExceptionWithRollbackFor);
        rollbackCase("exceptionSwallowed", rollback::exceptionSwallowed);
    }

    private void rollbackCase(String name, ThrowingRunnable r) {
        logs.deleteAll();
        String thrown = "(없음)";
        try {
            r.run();
        } catch (Exception e) {
            thrown = e.getClass().getSimpleName();
        }
        System.out.println("  " + pad(name, 23) + pad(thrown, 23) + (logs.count() == 1 ? "남음 (커밋)" : "없음 (롤백)"));
    }

    // ------------------------------------------------------------------ propagation

    void propagation() {
        title("propagation — 안쪽 트랜잭션이 실패하면");

        System.out.println("  ① REQUIRED 안쪽 실패, 바깥이 catch");
        logs.deleteAll();
        tryRun(propagation::requiredInnerFailsOuterCatches);
        System.out.println("    남은 로그 = " + logs.messages());

        System.out.println("  ② REQUIRES_NEW 안쪽 실패, 바깥이 catch");
        logs.deleteAll();
        tryRun(propagation::requiresNewInnerFailsOuterCatches);
        System.out.println("    남은 로그 = " + logs.messages());

        System.out.println("  ③ REQUIRES_NEW 로 감사 로그 커밋 → 바깥 실패");
        logs.deleteAll();
        tryRun(propagation::auditThenOuterFails);
        System.out.println("    남은 로그 = " + logs.messages());

        System.out.println("  ④ NESTED (JPA)");
        logs.deleteAll();
        tryRun(propagation::nested);
        System.out.println("    남은 로그 = " + logs.messages());
    }

    // ------------------------------------------------------------------ readonly

    void readonly() {
        title("readonly — readOnly=true 에서 엔티티를 고치면");
        stocks.deleteAllInBatch();
        stocks.save(new Stock(1L, 10));
        readOnly.modify(1L);
        System.out.println("    → DB 재고 = " + stocks.findById(1L).orElseThrow().getQuantity());
        readOnly.modifyInReadOnly(1L);
        System.out.println("    → DB 재고 = " + stocks.findById(1L).orElseThrow().getQuantity());
    }

    // ------------------------------------------------------------------ event

    void event() {
        title("event — 커밋 후에 실행되는 리스너");
        System.out.println("  ① 정상 커밋");
        tryRun(() -> events.placeAndCommit("주문-1"));
        System.out.println("  ② 예외로 롤백");
        tryRun(() -> events.placeAndFail("주문-2"));
    }

    // ------------------------------------------------------------------ stock

    void stock() throws Exception {
        int threads = env.getProperty("tx.threads", Integer.class, 32);
        int orders = 100;
        for (int initial : new int[] {100, 50}) {
            title("stock — 재고 " + initial + "개에 주문 " + orders + "건, 스레드 " + threads + "개");
            System.out.println("  " + pad("전략", 26) + lpad("판매", 6) + lpad("남음", 6) + lpad("실패", 6) + lpad("ms", 7));
            stockCase("① 잠금 없음", initial, orders, threads, false, stockService::naive);
            stockCase("② synchronized (tx 안)", initial, orders, threads, false, stockService::synchronizedInsideTx);
            stockCase("③ synchronized (tx 밖)", initial, orders, threads, false, facades::synchronizedOutsideTx);
            stockCase("④ 비관적 FOR UPDATE", initial, orders, threads, false, stockService::pessimistic);
            facades.optimisticRetries.set(0);
            stockCase("⑤ 낙관적 @Version+재시도", initial, orders, threads, true, facades::optimisticWithRetry);
            System.out.println("  " + pad("", 26) + "(재시도 " + facades.optimisticRetries.get() + "번)");
            stockCase("⑥ 원자적 UPDATE", initial, orders, threads, false, stockService::atomicUpdate);
        }
    }

    private void stockCase(String name, int initial, int orders, int threads, boolean useVersioned, LongPredicate order)
            throws Exception {
        stocks.deleteAllInBatch();
        versioned.deleteAllInBatch();
        stocks.save(new Stock(1L, initial));
        versioned.save(new VersionedStock(1L, initial));

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        for (int i = 0; i < orders; i++) {
            results.add(pool.submit(() -> {
                start.await();
                return order.test(1L);
            }));
        }
        long t0 = System.nanoTime();
        start.countDown();
        int sold = 0;
        int failed = 0;
        String firstError = null;
        for (Future<Boolean> f : results) {
            try {
                if (f.get()) {
                    sold++;
                }
            } catch (Exception e) {
                failed++;
                if (firstError == null) {
                    firstError = rootCause(e);
                }
            }
        }
        long ms = (System.nanoTime() - t0) / 1_000_000;
        pool.shutdown();
        int left = useVersioned
                ? versioned.findById(1L).orElseThrow().getQuantity()
                : stocks.findById(1L).orElseThrow().getQuantity();
        String mark = (sold + left == initial) ? "" : "  ← 안 맞음";
        System.out.println("  " + pad(name, 26) + lpad(sold, 6) + lpad(left, 6) + lpad(failed, 6) + lpad(ms, 7) + mark);
        if (firstError != null) {
            System.out.println("      첫 실패:");
            wrap(firstError);
        }
    }

    // ------------------------------------------------------------------ pool deadlock

    void poolDeadlock() throws Exception {
        title("pool — 커넥션을 쥔 채 REQUIRES_NEW (풀 " + pool.maxPool() + "개)");
        System.out.println("  " + pad("동시 요청", 10) + lpad("성공", 6) + lpad("실패", 6) + lpad("ms", 8));
        for (int n : new int[] {5, 9, 10, 12}) {
            concurrent(n, n, () -> poolLab.outerThenRequiresNew(300), null);
        }
    }

    // ------------------------------------------------------------------ long tx

    void longTx() throws Exception {
        int n = env.getProperty("tx.threads", Integer.class, 60);
        title("longtx — 0.5초 외부 호출, 동시 요청 " + n + "개 (풀 " + pool.maxPool() + "개)");
        System.out.println("  " + pad("외부 호출 위치", 14) + lpad("성공", 6) + lpad("실패", 6) + lpad("ms", 7)
                + lpad("최대 사용", 11) + lpad("최대 대기", 11));
        concurrent(n, n, () -> poolLab.slowCallInsideTx(500), "트랜잭션 안");
        concurrent(n, n, () -> poolLab.slowCallOutsideTx(500), "트랜잭션 밖");
    }

    private void concurrent(int requests, int threads, ThrowingRunnable task, String label) throws Exception {
        ExecutorService ex = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> fs = new ArrayList<>();
        for (int i = 0; i < requests; i++) {
            fs.add(ex.submit(() -> {
                start.await();
                task.run();
                return null;
            }));
        }
        int ok = 0;
        int fail = 0;
        String firstError = null;
        long t0;
        try (PoolStats.Sampler s = pool.sample()) {
            t0 = System.nanoTime();
            start.countDown();
            for (Future<?> f : fs) {
                try {
                    f.get();
                    ok++;
                } catch (Exception e) {
                    fail++;
                    if (firstError == null) {
                        firstError = rootCause(e);
                    }
                }
            }
            long ms = (System.nanoTime() - t0) / 1_000_000;
            if (label == null) {
                System.out.println(
                        "  " + pad(String.valueOf(requests), 10) + lpad(ok, 6) + lpad(fail, 6) + lpad(ms, 8));
            } else {
                System.out.println("  " + pad(label, 14) + lpad(ok, 6) + lpad(fail, 6) + lpad(ms, 7)
                        + lpad(s.maxActive.get(), 11) + lpad(s.maxWaiting.get(), 11));
            }
        }
        ex.shutdown();
        if (firstError != null) {
            System.out.println("      첫 실패:");
            wrap(firstError);
        }
    }

    // ------------------------------------------------------------------ acquire

    void acquire() {
        title("acquire — DB 를 안 써도 커넥션을 잡나");
        System.out.println("  트랜잭션 밖: 사용 중 커넥션 = " + pool.active());
        System.out.println("  @Transactional 안, DB 안 쓰고 대기: 사용 중 커넥션 = " + poolLab.idleInsideTx(200));
    }

    // ------------------------------------------------------------------ helpers

    @FunctionalInterface
    interface ThrowingRunnable {
        void run() throws Exception;
    }

    private static void tryRun(ThrowingRunnable r) {
        try {
            r.run();
            System.out.println("    호출자: 정상 반환");
        } catch (Exception e) {
            System.out.println("    호출자가 받은 예외: " + e.getClass().getSimpleName());
            wrap(firstLine(e.getMessage()));
        }
    }

    private static String rootCause(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null && t.getCause() != t) {
            t = t.getCause();
        }
        return t.getClass().getSimpleName() + ": " + firstLine(t.getMessage());
    }

    private static String firstLine(String s) {
        if (s == null) {
            return "";
        }
        String line = s.lines().findFirst().orElse("");
        return line.length() > 130 ? line.substring(0, 130) + "…" : line;
    }

    /** 메시지를 64자 단위로 끊어 들여 쓴다 (문서 코드 블록 폭 80칸에 맞추려고). */
    private static void wrap(String text) {
        String rest = text;
        while (!rest.isEmpty()) {
            int cut = Math.min(64, rest.length());
            if (cut < rest.length()) {
                int space = rest.lastIndexOf(' ', cut);
                if (space > 20) {
                    cut = space;
                }
            }
            System.out.println("        " + rest.substring(0, cut).strip());
            rest = rest.substring(cut).strip();
        }
    }

    /** 한글은 터미널에서 두 칸을 차지하므로 printf("%-20s") 로는 줄이 안 맞는다. 그래서 화면 폭을 직접 센다. */
    static int width(String s) {
        int w = 0;
        for (char c : s.toCharArray()) {
            w += (c >= 0x1100 && c <= 0x115F) || (c >= 0xAC00 && c <= 0xD7A3) || (c >= 0x3130 && c <= 0x318F) ? 2 : 1;
        }
        return w;
    }

    static String pad(String s, int n) {
        return s + " ".repeat(Math.max(1, n - width(s)));
    }

    static String lpad(Object o, int n) {
        String s = String.valueOf(o);
        return " ".repeat(Math.max(1, n - width(s))) + s;
    }

    private static void title(String t) {
        System.out.println();
        System.out.println("== " + t);
    }
}
