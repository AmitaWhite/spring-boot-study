package com.example.demo.notes.jpa.lab;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javax.sql.DataSource;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.stereotype.Component;

/**
 * DataSource 를 감싸서 "JDBC 드라이버에 실제로 넘어간 것"을 센다. 새 라이브러리 없이 JDK 동적 프록시만 쓴다.
 *
 *   statements  DB 가 실행할 SQL 문장 수 = execute* 호출 + addBatch 로 쌓은 행
 *   calls       JDBC 실행 호출 수     = execute* 호출 + executeBatch 호출
 *   rows        ResultSet 에서 next() 로 읽은 행 수 (DB 가 돌려준 행)
 *
 * 배치가 없으면 statements == calls 다. 배치를 쓰면 문장 50개가 executeBatch 한 번(calls 1)으로 나간다.
 * 다만 calls 가 곧 네트워크 왕복 수는 아니다 — MySQL 드라이버는 rewriteBatchedStatements 가 꺼져 있으면
 * executeBatch 안에서도 문장을 하나씩 보낸다. 서버 쪽 숫자는 BatchLab 이 Com_insert 로 따로 본다.
 *
 * Hibernate 가 별도 커넥션으로 처리하는 일(MySQL 의 시퀀스 흉내 테이블 갱신 등)도 이 DataSource 를
 * 거치므로 빠짐없이 잡힌다. StatementInspector 로는 안 보이는 부분이다.
 */
@Component
@Profile("jpa")
public class JdbcSpy implements BeanPostProcessor {

    private static long statements;
    private static long calls;
    private static long rows;
    private static long inserts;
    private static final List<String> SQLS = new ArrayList<>();

    private final boolean enabled;

    /** --jpa.spy=false 면 감싸지 않는다 (프록시 자체가 시간에 얼마나 붙는지 비교용, 숫자는 0 으로 나온다). */
    public JdbcSpy(org.springframework.core.env.Environment env) {
        this.enabled = env.getProperty("jpa.spy", Boolean.class, true);
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (enabled && bean instanceof DataSource ds && !(bean instanceof CountingDataSource)) {
            return new CountingDataSource(ds);
        }
        return bean;
    }

    // ------------------------------------------------------------------ 숫자

    public record Snapshot(long statements, long calls, long rows, long inserts, List<String> sqls) {
        public long others() {
            return statements - inserts;
        }
    }

    public static synchronized void reset() {
        statements = 0;
        calls = 0;
        rows = 0;
        inserts = 0;
        SQLS.clear();
    }

    public static synchronized Snapshot snapshot() {
        return new Snapshot(statements, calls, rows, inserts, List.copyOf(SQLS));
    }

    public static synchronized long inserts() {
        return inserts;
    }

    private static synchronized void executed(String sql, int count, boolean oneCall) {
        statements += count;
        if (oneCall) {
            calls++;
        }
        if (sql != null && sql.toLowerCase(Locale.ROOT).contains("insert into")) {
            inserts += count;
        }
        if (SQLS.size() < 1000 && sql != null) {
            SQLS.add(count > 1 ? "[배치 " + count + "건] " + sql : sql);
        }
    }

    private static synchronized void rowRead() {
        rows++;
    }

    // ------------------------------------------------------------------ 프록시

    static final class CountingDataSource extends DelegatingDataSource {
        CountingDataSource(DataSource target) {
            super(target);
        }

        @Override
        public Connection getConnection() throws SQLException {
            return connection(super.getConnection());
        }

        @Override
        public Connection getConnection(String username, String password) throws SQLException {
            return connection(super.getConnection(username, password));
        }
    }

    private static Connection connection(Connection target) {
        return proxy(Connection.class, (p, m, args) -> {
            Object result = call(target, m, args);
            String name = m.getName();
            if (result instanceof Statement st
                    && (name.equals("prepareStatement")
                            || name.equals("prepareCall")
                            || name.equals("createStatement"))) {
                String sql = args != null && args.length > 0 && args[0] instanceof String s ? s : null;
                return statement(st, sql);
            }
            return result;
        });
    }

    private static Statement statement(Statement target, String preparedSql) {
        Class<?> type = target instanceof CallableStatement
                ? CallableStatement.class
                : target instanceof PreparedStatement ? PreparedStatement.class : Statement.class;
        // addBatch 로 쌓인 행 수 (executeBatch 때 한꺼번에 센다)
        int[] pending = {0};
        String[] batchSql = {preparedSql};
        return (Statement) proxy(type, (p, m, args) -> {
            String name = m.getName();
            String sql = args != null && args.length > 0 && args[0] instanceof String s ? s : preparedSql;
            switch (name) {
                case "addBatch" -> {
                    pending[0]++;
                    if (args != null && args.length > 0 && args[0] instanceof String s) {
                        batchSql[0] = s;
                    }
                }
                case "clearBatch" -> pending[0] = 0;
                case "executeBatch", "executeLargeBatch" -> {
                    executed(batchSql[0], pending[0], true);
                    pending[0] = 0;
                }
                case "execute", "executeQuery", "executeUpdate", "executeLargeUpdate" -> executed(sql, 1, true);
                default -> {}
            }
            Object result = call(target, m, args);
            if (result instanceof ResultSet rs && (name.equals("executeQuery") || name.equals("getResultSet"))) {
                return resultSet(rs);
            }
            return result;
        });
    }

    private static ResultSet resultSet(ResultSet target) {
        return proxy(ResultSet.class, (p, m, args) -> {
            Object result = call(target, m, args);
            if (m.getName().equals("next") && Boolean.TRUE.equals(result)) {
                rowRead();
            }
            return result;
        });
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, InvocationHandler h) {
        return (T) Proxy.newProxyInstance(JdbcSpy.class.getClassLoader(), new Class<?>[] {type}, h);
    }

    private static Object call(Object target, Method m, Object[] args) throws Throwable {
        try {
            return m.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }
}
