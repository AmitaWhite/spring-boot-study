package com.example.demo.notes.jpa.lab;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import org.hibernate.resource.jdbc.spi.StatementInspector;

/**
 * Hibernate 가 SQL 을 준비(prepare)할 때마다 불리는 훅. 문장을 바꾸지 않고 세기만 한다.
 *
 * application-jpa.properties 의 hibernate.session_factory.statement_inspector 로 등록한다.
 * 빈이 아니라 Hibernate 가 클래스 이름으로 직접 만들기 때문에 상태를 static 으로 둔다.
 *
 * 주의: "준비 횟수"라서 실제 실행 횟수와 다를 수 있다.
 *   - JDBC 배치는 한 번 준비한 문장에 행을 여러 개 묶는다 → 행 수보다 작게 센다.
 *   - JdbcTemplate 처럼 Hibernate 를 거치지 않는 SQL 은 아예 안 보인다.
 * 그래서 숫자는 JdbcSpy(실제 JDBC 실행)를 기준으로 찍고, 이 클래스는 교차 확인용으로 쓴다.
 */
public class SqlCounter implements StatementInspector {

    private static final AtomicLong COUNT = new AtomicLong();
    private static final List<String> SQLS = new ArrayList<>();

    @Override
    public String inspect(String sql) {
        COUNT.incrementAndGet();
        synchronized (SQLS) {
            if (SQLS.size() < 1000) {
                SQLS.add(sql);
            }
        }
        return sql;
    }

    public static void reset() {
        COUNT.set(0);
        synchronized (SQLS) {
            SQLS.clear();
        }
    }

    public static long count() {
        return COUNT.get();
    }

    public static List<String> sqls() {
        synchronized (SQLS) {
            return List.copyOf(SQLS);
        }
    }
}
