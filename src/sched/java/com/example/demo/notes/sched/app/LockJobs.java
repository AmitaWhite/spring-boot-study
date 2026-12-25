package com.example.demo.notes.sched.app;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import net.javacrumbs.shedlock.core.ClockProvider;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.provider.jdbctemplate.JdbcTemplateLockProvider;
import net.javacrumbs.shedlock.spring.annotation.EnableSchedulerLock;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 5 · 6절 — 같은 앱을 프로세스 둘(서버 A · B)로 띄우고 같은 cron 으로 같은 일을 한다.
 *
 * 일(--sched.work):
 *   settle  안 끝난 주문을 읽어 한 건씩 지급(payout) 행을 넣고 주문을 끝냄으로 바꾼다. 한 건에 rowMs 잠든다
 *   report  오늘 보고서 행 하나를 넣는다(금방 끝난다)
 * 막는 법(--sched.lock):
 *   none · getlock(MySQL GET_LOCK) · skiplocked(FOR UPDATE SKIP LOCKED 로 10건씩 나눠 집기) · shedlock
 */
final class LockJobs {

    private LockJobs() {}

    /** 실제 일. 락은 여기서 모른다. */
    @Component
    @ConditionalOnProperty(name = "sched.job", havingValue = "lock")
    static class Work {

        final JdbcTemplate jdbc;
        final TransactionTemplate tx;

        @Value("${sched.server:-}")
        String server;

        @Value("${sched.rowMs:20}")
        long rowMs;

        @Value("${sched.unique:false}")
        boolean unique;

        /** true 면 UPDATE 에 상태 조건(AND settled = 0)을 붙이고, 바뀐 행이 1일 때만 지급한다. */
        @Value("${sched.guard:false}")
        boolean guard;

        final java.util.concurrent.atomic.AtomicInteger passed = new java.util.concurrent.atomic.AtomicInteger();

        Work(JdbcTemplate jdbc, TransactionTemplate tx) {
            this.jdbc = jdbc;
            this.tx = tx;
        }

        /** 흔한 모양: 안 끝난 것을 한 번에 읽고, 하나씩 처리한다. */
        void settleAll(int r) {
            List<Integer> ids = jdbc.queryForList("SELECT id FROM orders WHERE settled = 0 ORDER BY id", Integer.class);
            Ev.ev("정산", r, "읽음 " + ids.size() + "건");
            int n = 0;
            for (int id : ids) {
                tx.executeWithoutResult(s -> pay(id, r));
                n++;
                if (n % 10 == 0) {
                    Ev.ev("정산", r, n + "건째");
                }
                if (Ev.sleep(rowMs)) {
                    break;
                }
            }
            Ev.ev("정산", r, "끝 " + n + "건" + (guard ? " (이미 끝난 주문 " + passed.get() + "건은 지급 안 함)" : ""));
        }

        void pay(int id, int r) {
            if (guard) {
                // 상태 조건: 그사이 다른 서버가 끝낸 주문이면 0행이 바뀐다
                if (jdbc.update("UPDATE orders SET settled = 1 WHERE id = ? AND settled = 0", id) == 0) {
                    passed.incrementAndGet();
                    return;
                }
                jdbc.update(
                        "INSERT INTO payout(order_id, server, round, at_ms) VALUES (?, ?, ?, ?)",
                        id,
                        server,
                        r,
                        System.currentTimeMillis());
                return;
            }
            jdbc.update(
                    "INSERT INTO payout(order_id, server, round, at_ms) VALUES (?, ?, ?, ?)",
                    id,
                    server,
                    r,
                    System.currentTimeMillis());
            jdbc.update("UPDATE orders SET settled = 1 WHERE id = ?", id);
        }

        /** 10건씩, 다른 서버가 잠근 행은 건너뛰고 집는다. 한 묶음 = 트랜잭션 하나. */
        void settleSkipLocked(int r) {
            int total = 0;
            while (true) {
                Integer got = tx.execute(s -> {
                    long cid = jdbc.queryForObject("SELECT CONNECTION_ID()", Long.class);
                    List<Integer> ids = jdbc.queryForList(
                            "SELECT id FROM orders WHERE settled = 0 ORDER BY id LIMIT 10 FOR UPDATE SKIP LOCKED",
                            Integer.class);
                    if (ids.isEmpty()) {
                        return 0;
                    }
                    Ev.ev(
                            "정산",
                            r,
                            "묶음 " + ids.size() + "건 잠금 (id " + ids.get(0) + "~" + ids.get(ids.size() - 1) + ") conn="
                                    + cid);
                    for (int id : ids) {
                        pay(id, r);
                        Ev.sleep(rowMs);
                    }
                    return ids.size();
                });
                if (got == null || got == 0) {
                    break;
                }
                total += got;
                Ev.ev("정산", r, total + "건째");
            }
            Ev.ev("정산", r, "끝 " + total + "건");
        }

        void report(int r) {
            int n = jdbc.update(
                    (unique ? "INSERT IGNORE" : "INSERT") + " INTO report(day, server, at_ms) "
                            + "VALUES (CURDATE(), ?, ?)",
                    server,
                    System.currentTimeMillis());
            Ev.sleep(50);
            Ev.ev("보고", r, "넣음 " + n + "행");
        }

        void run(String work, int r) {
            switch (work) {
                case "settle" -> settleAll(r);
                case "report" -> report(r);
                default -> throw new IllegalArgumentException(work);
            }
        }
    }

    /** cron 으로 깨어나 정해진 락을 거쳐 일을 한다. */
    @Component
    @ConditionalOnProperty(name = "sched.job", havingValue = "lock")
    static class Tick {

        final Work work;
        final DataSource ds;
        final org.springframework.beans.factory.ObjectProvider<ShedGate> shed;
        final AtomicInteger round = new AtomicInteger();

        @Value("${sched.lock:none}")
        String lock;

        @Value("${sched.work:settle}")
        String what;

        @Value("${sched.skewMs:0}")
        long skewMs;

        Tick(Work work, DataSource ds, org.springframework.beans.factory.ObjectProvider<ShedGate> shed) {
            this.work = work;
            this.ds = ds;
            this.shed = shed;
        }

        @Scheduled(cron = "${sched.cron}")
        void tick() throws SQLException {
            int r = round.incrementAndGet();
            if (skewMs > 0) {
                // 이 서버는 깨어나는 시각이 조금 늦다(GC 멈춤 · 시계 차이를 흉내)
                Ev.sleep(skewMs);
            }
            Ev.ev("tick", r, "깨어남 lock=" + lock);
            switch (lock) {
                case "none" -> work.run(what, r);
                case "getlock" -> withGetLock(r);
                case "skiplocked" -> work.settleSkipLocked(r);
                case "shedlock" -> {
                    ShedGate gate = shed.getObject();
                    ShedGate.ENTERED.set(false);
                    gate.run(() -> work.run(what, r), r);
                    if (!ShedGate.ENTERED.get()) {
                        Ev.ev("tick", r, "건너뜀 (ShedLock 이 잠겨 있음)");
                    }
                }
                default -> throw new IllegalArgumentException(lock);
            }
        }

        /** MySQL GET_LOCK 은 연결(세션)에 붙는다. 같은 연결로 잡고 같은 연결로 놓는다. */
        void withGetLock(int r) throws SQLException {
            try (Connection c = ds.getConnection();
                    Statement st = c.createStatement()) {
                long cid = one(st, "SELECT CONNECTION_ID()");
                long got = one(st, "SELECT GET_LOCK('job', 0)");
                if (got != 1) {
                    Ev.ev("tick", r, "건너뜀 (GET_LOCK=0, conn=" + cid + ")");
                    return;
                }
                Ev.ev("tick", r, "락 잡음 (GET_LOCK, conn=" + cid + ")");
                try {
                    work.run(what, r);
                } finally {
                    one(st, "SELECT RELEASE_LOCK('job')");
                    Ev.ev("tick", r, "락 놓음");
                }
            }
        }

        static long one(Statement st, String sql) throws SQLException {
            try (ResultSet rs = st.executeQuery(sql)) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    /** ShedLock 이 감싸는 메서드. 락을 못 잡으면 몸통이 아예 불리지 않는다. */
    static class ShedGate {

        // 프록시 객체의 필드가 아니라 스레드에 둔다(CGLIB 프록시는 필드를 대상 객체와 따로 가진다)
        static final ThreadLocal<Boolean> ENTERED = ThreadLocal.withInitial(() -> false);

        @SchedulerLock(name = "job", lockAtMostFor = "${sched.atMost:30s}", lockAtLeastFor = "${sched.atLeast:0s}")
        public void run(Runnable body, int r) {
            ENTERED.set(true);
            Ev.ev("tick", r, "락 잡음 (ShedLock)");
            body.run();
        }
    }

    @Configuration
    @EnableSchedulerLock(defaultLockAtMostFor = "30s")
    @ConditionalOnProperty(name = "sched.lock", havingValue = "shedlock")
    static class ShedConfig {

        @Bean
        ShedGate shedGate() {
            return new ShedGate();
        }

        /**
         * 락 표 shedlock. dbTime=true(기본)면 "지금"을 DB 의 UTC_TIMESTAMP(3) 로 잰다.
         * false 면 이 앱의 시계(ClockProvider)로 잰다. clockSkewMs 로 그 시계를 앞당겨 시계 차이를 흉내 낸다.
         */
        @Bean
        LockProvider lockProvider(
                DataSource ds,
                @Value("${sched.dbTime:true}") boolean dbTime,
                @Value("${sched.clockSkewMs:0}") long skewMs) {
            if (skewMs != 0) {
                ClockProvider.setClock(Clock.offset(Clock.systemUTC(), Duration.ofMillis(skewMs)));
                Ev.info("ShedLock 시계를 " + skewMs + "ms 옮김");
            }
            var b = JdbcTemplateLockProvider.Configuration.builder().withJdbcTemplate(new JdbcTemplate(ds));
            if (dbTime) {
                b = b.usingDbTime();
            }
            Ev.info("ShedLock dbTime=" + dbTime);
            return new JdbcTemplateLockProvider(b.build());
        }
    }
}
