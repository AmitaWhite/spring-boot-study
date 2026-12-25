package com.example.demo.notes.sched.app;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 5절 — GET_LOCK 을 JdbcTemplate 으로 잡고 놓으면. 트랜잭션 밖의 JdbcTemplate 는 문장마다 풀에서 연결을 꺼낸다.
 *
 *   --sched.getlockMode=jdbc  GET_LOCK · RELEASE_LOCK 을 jdbc.queryForObject 로 따로 부른다(흔한 모양)
 *   --sched.getlockMode=conn  ConnectionCallback 으로 연결 하나를 쥐고 그 안에서 잡고 놓는다
 *   --sched.web=N             웹 요청 흉내: 스레드 N 개가 같은 풀로 SELECT SLEEP(0.005) 를 계속 부른다
 *
 * 한 회 = 잡기 → 200ms 일 → 놓기 → 풀 밖의 연결에서 IS_USED_LOCK 으로 누가 쥐고 있나 보기. 20회.
 */
@Component
@ConditionalOnProperty(name = "sched.job", havingValue = "poollock")
class PoolLockJobs {

    final JdbcTemplate jdbc;
    final AtomicInteger round = new AtomicInteger();

    @Value("${sched.getlockMode:jdbc}")
    String mode;

    @Value("${sched.web:0}")
    int web;

    @Value("${sched.rounds:20}")
    int rounds;

    @Value("${spring.datasource.url}")
    String url;

    @Value("${spring.datasource.password}")
    String password;

    volatile boolean ready;

    PoolLockJobs(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @EventListener(ApplicationReadyEvent.class)
    void startWeb() {
        // 풀을 먼저 채운다
        jdbc.queryForObject("SELECT 1", Integer.class);
        Ev.sleep(1000);
        for (int i = 0; i < web; i++) {
            Thread t = new Thread(
                    () -> {
                        while (true) {
                            jdbc.queryForObject("SELECT SLEEP(0.005)", Integer.class);
                        }
                    },
                    "web-" + (i + 1));
            t.setDaemon(true);
            t.start();
        }
        Ev.sleep(300);
        ready = true;
    }

    @Scheduled(fixedDelay = 100)
    void tick() throws SQLException {
        if (!ready || round.get() >= rounds) {
            return;
        }
        int r = round.incrementAndGet();
        long[] g;
        long[] rl;
        if (mode.equals("conn")) {
            long[][] both = jdbc.execute((ConnectionCallback<long[][]>) c -> {
                long[] a = two(c, "GET_LOCK('pjob', 0)");
                Ev.sleep(200);
                long[] b = two(c, "RELEASE_LOCK('pjob')");
                return new long[][] {a, b};
            });
            g = both[0];
            rl = both[1];
        } else {
            g = two("GET_LOCK('pjob', 0)");
            Ev.sleep(200);
            rl = two("RELEASE_LOCK('pjob')");
        }
        long holder;
        try (Connection o = DriverManager.getConnection(url, "root", password);
                ResultSet rs = o.createStatement().executeQuery("SELECT IFNULL(IS_USED_LOCK('pjob'), 0)")) {
            rs.next();
            holder = rs.getLong(1);
        }
        Ev.ev(
                "락",
                r,
                "GET_LOCK=" + g[0] + " conn=" + g[1] + " | RELEASE_LOCK=" + rl[0] + " conn=" + rl[1] + " | 놓은 뒤 쥔 연결="
                        + holder);
        if (r == rounds) {
            Ev.ev("락", r, "끝");
        }
    }

    /** 함수 값과 그 문장이 실제로 돈 연결 번호를 한 문장으로 얻는다. NULL 은 -1. */
    long[] two(String fn) {
        return jdbc.queryForObject(
                "SELECT IFNULL(" + fn + ", -1), CONNECTION_ID()", (rs, i) -> new long[] {rs.getLong(1), rs.getLong(2)});
    }

    static long[] two(Connection c, String fn) throws SQLException {
        try (ResultSet rs = c.createStatement().executeQuery("SELECT IFNULL(" + fn + ", -1), CONNECTION_ID()")) {
            rs.next();
            return new long[] {rs.getLong(1), rs.getLong(2)};
        }
    }
}
