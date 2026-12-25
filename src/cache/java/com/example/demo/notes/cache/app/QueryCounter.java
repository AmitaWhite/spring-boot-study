package com.example.demo.notes.cache.app;

import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.apache.ibatis.cache.CacheKey;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.session.ResultHandler;
import org.apache.ibatis.session.RowBounds;

/**
 * MyBatis 가 DB 로 보내는 조회를 센다(Executor.query 를 가로챔).
 *
 * 주의: Executor.query 는 MyBatis 1차 캐시(세션 캐시)보다 바깥이라, 1차 캐시에 적중한 조회도 여기서는 세어진다.
 * 그래서 "실제로 DB 에 간 수"는 {@link #db} 로 따로 센다: 1차 캐시를 지나 JDBC 로 내려간 경우만
 * (StatementHandler.query 를 가로챔).
 */
@Intercepts({
    @Signature(
            type = Executor.class,
            method = "query",
            args = {MappedStatement.class, Object.class, RowBounds.class, ResultHandler.class}),
    @Signature(
            type = Executor.class,
            method = "query",
            args = {
                MappedStatement.class,
                Object.class,
                RowBounds.class,
                ResultHandler.class,
                CacheKey.class,
                BoundSql.class
            }),
    @Signature(
            type = org.apache.ibatis.executor.statement.StatementHandler.class,
            method = "query",
            args = {java.sql.Statement.class, ResultHandler.class})
})
public class QueryCounter implements Interceptor {

    /** 매퍼 호출 수(1차 캐시 적중 포함). */
    public final AtomicLong calls = new AtomicLong();
    /** JDBC 로 실제로 보낸 조회 수. */
    public final AtomicLong db = new AtomicLong();
    /** 지금 DB 에서 실행 중인 조회 수와 그 최대값. */
    public final AtomicLong inDb = new AtomicLong();

    public final AtomicLong maxInDb = new AtomicLong();
    public final Map<String, AtomicLong> byStatement = new ConcurrentHashMap<>();

    @Override
    public Object intercept(Invocation inv) throws Throwable {
        if (inv.getTarget() instanceof Executor) {
            calls.incrementAndGet();
            MappedStatement ms = (MappedStatement) inv.getArgs()[0];
            byStatement
                    .computeIfAbsent(ms.getId().substring(ms.getId().lastIndexOf('.') + 1), k -> new AtomicLong())
                    .incrementAndGet();
            return inv.proceed();
        }
        db.incrementAndGet();
        long now = inDb.incrementAndGet();
        maxInDb.accumulateAndGet(now, Math::max);
        try {
            return inv.proceed();
        } finally {
            inDb.decrementAndGet();
        }
    }

    public void reset() {
        calls.set(0);
        db.set(0);
        maxInDb.set(0);
        byStatement.clear();
    }

    @Override
    public void setProperties(Properties properties) {}
}
