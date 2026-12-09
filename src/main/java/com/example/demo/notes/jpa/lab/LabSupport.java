package com.example.demo.notes.jpa.lab;

import java.sql.Connection;
import java.util.function.Supplier;

import javax.sql.DataSource;

import org.hibernate.Session;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

/**
 * 시나리오들이 같이 쓰는 도구: 트랜잭션 경계, EntityManager, 측정.
 *
 * 경계를 눈으로 보이게 하려고 @Transactional 메서드 대신 TransactionTemplate 람다를 쓴다.
 * 람다 하나 = 트랜잭션 하나 = 영속성 컨텍스트 하나.
 */
@Component
@Profile("jpa")
public class LabSupport {

    /** 공유 EntityManager: 트랜잭션 안에서 부르면 그 트랜잭션의 영속성 컨텍스트로 연결된다. */
    @PersistenceContext
    EntityManager em;

    final TransactionTemplate tx;
    final JdbcTemplate jdbc;
    private final boolean mysql;

    public LabSupport(PlatformTransactionManager tm, JdbcTemplate jdbc, DataSource ds) throws Exception {
        this.tx = new TransactionTemplate(tm);
        this.jdbc = jdbc;
        try (Connection c = ds.getConnection()) {
            this.mysql = c.getMetaData().getDatabaseProductName().equals("MySQL");
        }
    }

    boolean isMySql() {
        return mysql;
    }

    /** 트랜잭션 안에서만 의미가 있다: Hibernate Session(배치 크기 · fetch profile 을 세션 단위로 바꿀 때). */
    Session session() {
        return em.unwrap(Session.class);
    }

    /** 측정 결과: 값, JDBC 숫자, StatementInspector 숫자, 걸린 시간. */
    record Result<T>(T value, JdbcSpy.Snapshot jdbc, long inspected, double ms) {
        long sql() {
            return jdbc.statements();
        }
    }

    <T> Result<T> measure(Supplier<T> work) {
        JdbcSpy.reset();
        SqlCounter.reset();
        long t0 = System.nanoTime();
        T value = work.get();
        double ms = (System.nanoTime() - t0) / 1e6;
        return new Result<>(value, JdbcSpy.snapshot(), SqlCounter.count(), ms);
    }

    /** 한 번 예열하고 runs 번 재서, 마지막 실행의 숫자에 중앙값 시간을 붙여 돌려준다. */
    <T> Result<T> measureMedian(int runs, Supplier<T> work) {
        work.get();
        double[] ms = new double[runs];
        Result<T> last = null;
        for (int i = 0; i < runs; i++) {
            last = measure(work);
            ms[i] = last.ms();
        }
        java.util.Arrays.sort(ms);
        double median = runs % 2 == 1 ? ms[runs / 2] : (ms[runs / 2 - 1] + ms[runs / 2]) / 2;
        return new Result<>(last.value(), last.jdbc(), last.inspected(), median);
    }

    void run(Runnable r) {
        tx.executeWithoutResult(s -> r.run());
    }

    <T> T call(Supplier<T> s) {
        return tx.execute(status -> s.get());
    }
}
