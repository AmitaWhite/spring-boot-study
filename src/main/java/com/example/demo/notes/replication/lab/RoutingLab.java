package com.example.demo.notes.replication.lab;

import com.example.demo.notes.replication.common.Rig;
import com.example.demo.notes.replication.common.Text;
import com.example.demo.notes.replication.lab.entity.RpProduct;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.LazyConnectionDataSourceProxy;
import org.springframework.jdbc.datasource.lookup.AbstractRoutingDataSource;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 3절 — readOnly = true 는 정말 레플리카로 가나.
 *
 * 흔한 조립 세 가지를 만들고, 같은 서비스 코드를 붙여 각 메서드가 어느 서버에서 돌았는지(@@server_id) 센다.
 *   (a) AbstractRoutingDataSource 만        — readOnly 표시를 보고 원본 · 레플리카를 고른다
 *   (b) (a) 를 LazyConnectionDataSourceProxy 로 감쌈
 *   (c) LazyConnectionDataSourceProxy + setReadOnlyDataSource (Spring 6.1+, 라우팅 클래스 없이)
 * 트랜잭션 관리자는 실무에서 흔한 JpaTransactionManager(Hibernate).
 *
 * 원본 server_id = 1, 레플리카 = 2.
 */
@Component
@Profile("replication")
public class RoutingLab {

    static final int REPS = 10;

    private final Rig rig;
    private final DataSource source;
    private final DataSource replica;

    public RoutingLab(Rig rig, @Qualifier("source") DataSource source, @Qualifier("replica") DataSource replica) {
        this.rig = rig;
        this.source = source;
        this.replica = replica;
    }

    public void run() throws Exception {
        rig.src().update("INSERT INTO rp_product VALUES (1, '연필', 100, 0)");
        rig.awaitCaughtUp(10);

        System.out.println();
        System.out.println("== routing — 메서드마다 어느 서버에서 돌았나 (각 " + REPS + "번, 1=원본 2=레플리카)");
        Map<String, Wiring> wirings = new LinkedHashMap<>();
        wirings.put("(a) 라우팅만", wire("a", this::routingOnly));
        wirings.put("(b) 라우팅 + Lazy", wire("b", ds -> new LazyConnectionDataSourceProxy(routingOnly(ds))));
        wirings.put("(c) Lazy + readOnlyDS", wire("c", ds -> {
            LazyConnectionDataSourceProxy p = new LazyConnectionDataSourceProxy(source);
            p.setReadOnlyDataSource(replica);
            return p;
        }));

        List<String> cases = List.of(
                "① readOnly 메서드",
                "② 쓰기 메서드",
                "③ 쓰기 안에서 readOnly 호출",
                "④ readOnly 안에서 쓰기 호출",
                "⑤ 클래스 readOnly + 메서드 쓰기");
        System.out.println("   (a) 라우팅만 · (b) 라우팅 + Lazy · (c) Lazy + readOnlyDS");
        StringBuilder head = new StringBuilder("   " + Text.pad("경우", 32));
        for (String w : wirings.keySet()) {
            head.append(Text.pad(w.substring(0, 3), 14));
        }
        System.out.println(head.toString().stripTrailing());
        for (int i = 0; i < cases.size(); i++) {
            StringBuilder row = new StringBuilder("   " + Text.pad(cases.get(i), 32));
            for (Wiring w : wirings.values()) {
                row.append(Text.pad(w.runCase(i).replace("드라이버 ", "").replace("오류 ", ""), 14));
            }
            System.out.println(row.toString().stripTrailing());
        }
        System.out.println("   S1009 = 드라이버가 막음 · 1290 = 서버(super_read_only)가 막음");

        System.out.println();
        System.out.println("   readOnly 메서드에서 JPA 엔티티를 고치면 (재고 100 → 99 시도, 원본 값 확인)");
        for (Map.Entry<String, Wiring> e : wirings.entrySet()) {
            System.out.printf(
                    "   %s %s%n", Text.pad(e.getKey(), 24), e.getValue().jpaChangeInReadOnly());
        }
        replicaWrite(wirings.get("(c) Lazy + readOnlyDS"));
        for (Wiring w : wirings.values()) {
            w.close();
        }
    }

    /**
     * (c) 에서 ④ 를 막은 것은 레플리카의 super_read_only 하나였다. 그 설정이 꺼져 있으면?
     * 레플리카에 조용히 써지고, 원본이 같은 번호를 쓰는 순간 레플리카의 복제가 멈춘다.
     */
    private void replicaWrite(Wiring c) throws InterruptedException {
        System.out.println();
        System.out.println("   (c) 에서 레플리카의 super_read_only 를 끄고 ④ 를 한 번 하면");
        JdbcTemplate rep = rig.rep();
        rep.execute("SET GLOBAL super_read_only = OFF");
        rep.execute("SET GLOBAL read_only = OFF");
        Long stray = null;
        try {
            System.out.println("   ④ 결과: " + c.outer.readOnlyThenWrite());
            stray = rep.queryForObject("SELECT MAX(id) FROM noise", Long.class);
            Long srcRows = rig.src().queryForObject("SELECT COUNT(*) FROM noise", Long.class);
            Long repRows = rep.queryForObject("SELECT COUNT(*) FROM noise", Long.class);
            System.out.printf("   noise 행 수: 원본 %d · 레플리카 %d%n", srcRows, repRows);
            rig.src().update("INSERT INTO noise (v) VALUES (3)");
            Thread.sleep(1000);
            Map<String, Object> st = rep.queryForList("SHOW REPLICA STATUS").get(0);
            String err = rep
                    .queryForList(
                            "SELECT LAST_ERROR_MESSAGE FROM"
                                    + " performance_schema.replication_applier_status_by_worker WHERE LAST_ERROR_NUMBER <> 0",
                            String.class)
                    .stream()
                    .findFirst()
                    .orElse("");
            int dup = err.indexOf("Duplicate entry");
            err = dup >= 0 ? err.substring(dup, err.indexOf("'", err.indexOf("for key '") + 9) + 1) : err;
            System.out.printf(
                    "   원본이 다음 행을 넣은 뒤 레플리카: 적용 스레드 %s · 오류 %s%n",
                    st.get("Replica_SQL_Running"), st.get("Last_SQL_Errno"));
            System.out.println("     " + (err.length() > 110 ? err.substring(0, 110) + "…" : err));
        } finally {
            repair(stray);
        }
    }

    /** 레플리카에만 생긴 줄을 지우고(binlog 에 안 남기고) 복제를 다시 돌린 뒤 super_read_only 를 켠다. */
    private void repair(Long stray) {
        JdbcTemplate rep = rig.rep();
        rep.execute("STOP REPLICA");
        if (stray != null) {
            rep.execute((java.sql.Connection con) -> {
                try (var st = con.createStatement()) {
                    st.execute("SET SESSION sql_log_bin = 0");
                    st.executeUpdate("DELETE FROM noise WHERE id = " + stray);
                    st.execute("SET SESSION sql_log_bin = 1");
                }
                return null;
            });
        }
        rep.execute("START REPLICA");
        rig.awaitCaughtUp(30);
        rep.execute("SET GLOBAL super_read_only = ON");
        Map<String, Object> st = rep.queryForList("SHOW REPLICA STATUS").get(0);
        System.out.printf(
                "   복구 뒤: 적용 스레드 %s · 오류 %s · super_read_only 다시 켬%n",
                st.get("Replica_SQL_Running"), st.get("Last_SQL_Errno"));
    }

    // ---- 조립 -----------------------------------------------------------------

    private DataSource routingOnly(DataSource ignored) {
        AbstractRoutingDataSource r = new AbstractRoutingDataSource() {
            @Override
            protected Object determineCurrentLookupKey() {
                return TransactionSynchronizationManager.isCurrentTransactionReadOnly() ? "replica" : "source";
            }
        };
        r.setTargetDataSources(Map.of("source", source, "replica", replica));
        r.setDefaultTargetDataSource(source);
        r.afterPropertiesSet();
        return r;
    }

    private Wiring wire(String name, Function<DataSource, DataSource> build) {
        DataSource ds = build.apply(source);
        LocalContainerEntityManagerFactoryBean f = new LocalContainerEntityManagerFactoryBean();
        f.setDataSource(ds);
        f.setPersistenceUnitName("rp-" + name);
        f.setPackagesToScan(RpProduct.class.getPackageName());
        f.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        Properties props = new Properties();
        props.setProperty("hibernate.dialect", "org.hibernate.dialect.MySQLDialect");
        props.setProperty("hibernate.boot.allow_jdbc_metadata_access", "false");
        props.setProperty("hibernate.hbm2ddl.auto", "none");
        f.setJpaProperties(props);
        f.afterPropertiesSet();
        EntityManagerFactory emf = f.getObject();
        JpaTransactionManager tm = new JpaTransactionManager(emf);
        tm.setDataSource(ds);
        tm.afterPropertiesSet();
        return new Wiring(ds, emf, tm);
    }

    @SuppressWarnings("unchecked")
    static <T> T tx(T target, JpaTransactionManager tm) {
        ProxyFactory pf = new ProxyFactory(target);
        pf.setProxyTargetClass(true);
        pf.addAdvice(new TransactionInterceptor(tm, new AnnotationTransactionAttributeSource()));
        return (T) pf.getProxy();
    }

    /** 오류를 "1792" 같은 MySQL 오류 번호로 줄인다. */
    static String code(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof SQLException s && s.getErrorCode() != 0) {
                return "오류 " + s.getErrorCode();
            }
            if (t instanceof SQLException s && s.getSQLState() != null) {
                return "드라이버 " + s.getSQLState(); // 서버에 보내기 전에 Connector/J 가 막음
            }
        }
        return e.getClass().getSimpleName();
    }

    final class Wiring {

        final EntityManagerFactory emf;
        final Reads reads;
        final Outer outer;
        final ClassReadOnly classReadOnly;

        Wiring(DataSource ds, EntityManagerFactory emf, JpaTransactionManager tm) {
            this.emf = emf;
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            EntityManager em = SharedEntityManagerCreator.createSharedEntityManager(emf);
            this.reads = tx(new Reads(jdbc, em), tm);
            this.outer = tx(new Outer(jdbc, reads), tm);
            this.classReadOnly = tx(new ClassReadOnly(jdbc), tm);
        }

        String runCase(int i) {
            Map<String, Integer> count = new LinkedHashMap<>();
            for (int r = 0; r < REPS; r++) {
                String got;
                try {
                    got = switch (i) {
                        case 0 -> String.valueOf(reads.serverId());
                        case 1 -> String.valueOf(reads.serverIdWrite());
                        case 2 -> String.valueOf(outer.writeThenRead());
                        case 3 -> outer.readOnlyThenWrite();
                        default -> String.valueOf(classReadOnly.write());
                    };
                } catch (RuntimeException e) {
                    got = code(e);
                }
                count.merge(got, 1, Integer::sum);
            }
            StringBuilder sb = new StringBuilder();
            count.forEach((k, v) ->
                    sb.append(sb.isEmpty() ? "" : " · ").append(k).append("×").append(v));
            return sb.toString();
        }

        String jpaChangeInReadOnly() {
            rig.src().update("UPDATE rp_product SET stock = 100, version = 0 WHERE id = 1");
            rig.awaitCaughtUp(10);
            String where;
            try {
                where = "서버 " + reads.changeStock();
            } catch (RuntimeException e) {
                where = code(e);
            }
            Integer stock = rig.src().queryForObject("SELECT stock FROM rp_product WHERE id = 1", Integer.class);
            return where + " · 원본 재고 " + stock;
        }

        void close() {
            emf.close();
        }
    }

    // ---- 서비스 (메서드마다 @Transactional) -----------------------------------

    public static class Reads {

        private final JdbcTemplate jdbc;
        private final EntityManager em;

        public Reads(JdbcTemplate jdbc, EntityManager em) {
            this.jdbc = jdbc;
            this.em = em;
        }

        @Transactional(readOnly = true)
        public int serverId() {
            return jdbc.queryForObject("SELECT @@server_id", Integer.class);
        }

        @Transactional
        public int serverIdWrite() {
            return jdbc.queryForObject("SELECT @@server_id", Integer.class);
        }

        @Transactional
        public String insert() {
            int sid = jdbc.queryForObject("SELECT @@server_id", Integer.class);
            jdbc.update("INSERT INTO noise (v) VALUES (1)");
            return "성공@" + sid;
        }

        @Transactional(readOnly = true)
        public int changeStock() {
            RpProduct p = em.find(RpProduct.class, 1L);
            p.setStock(p.getStock() - 1);
            return jdbc.queryForObject("SELECT @@server_id", Integer.class);
        }
    }

    public static class Outer {

        private final JdbcTemplate jdbc;
        private final Reads inner;

        public Outer(JdbcTemplate jdbc, Reads inner) {
            this.jdbc = jdbc;
            this.inner = inner;
        }

        /** 쓰기 트랜잭션 안에서 readOnly 메서드를 부른다. 안쪽이 돈 서버를 돌려준다. */
        @Transactional
        public int writeThenRead() {
            jdbc.update("INSERT INTO noise (v) VALUES (2)");
            return inner.serverId();
        }

        /** readOnly 트랜잭션 안에서 쓰기 메서드를 부른다. */
        @Transactional(readOnly = true)
        public String readOnlyThenWrite() {
            jdbc.queryForObject("SELECT COUNT(*) FROM rp_product", Integer.class);
            return inner.insert();
        }
    }

    @Transactional(readOnly = true)
    public static class ClassReadOnly {

        private final JdbcTemplate jdbc;

        public ClassReadOnly(JdbcTemplate jdbc) {
            this.jdbc = jdbc;
        }

        @Transactional
        public int write() {
            return jdbc.queryForObject("SELECT @@server_id", Integer.class);
        }
    }
}
