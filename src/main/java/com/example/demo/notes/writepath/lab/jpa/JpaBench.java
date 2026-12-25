package com.example.demo.notes.writepath.lab.jpa;

import com.example.demo.notes.writepath.common.Ids;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.nio.ByteBuffer;
import java.util.Random;
import java.util.UUID;
import java.util.function.Supplier;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.springframework.context.annotation.Profile;
import org.springframework.data.jpa.repository.support.SimpleJpaRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 같은 행 n 개를 Spring Data 의 save() 로 저장한다. 50개마다 flush · clear, 1,000개마다 커밋.
 * 리포지토리는 SimpleJpaRepository 를 직접 만든다(Spring Data 리포지토리 스캔이 데모 앱에 퍼지지 않게).
 */
@Component
@Profile("writepath")
public class JpaBench {

    public record Result(double sec, long jdbcStatements, long comInsert, long comSelect) {}

    private final EntityManagerFactory emf;
    private final EntityManager em;
    private final TransactionTemplate tx;
    private final JdbcTemplate jdbc;

    public JpaBench(EntityManagerFactory emf, EntityManager em, TransactionTemplate tx, JdbcTemplate jdbc) {
        this.emf = emf;
        this.em = em;
        this.tx = tx;
        this.jdbc = jdbc;
    }

    public <T> Result save(Class<T> type, Supplier<T> make, int n) {
        SimpleJpaRepository<T, Object> repo = new SimpleJpaRepository<>(type, em);
        Statistics stats = emf.unwrap(SessionFactory.class).getStatistics();
        stats.setStatisticsEnabled(true);
        stats.clear();
        long ins0 = status("Com_insert");
        long sel0 = status("Com_select");
        long t0 = System.nanoTime();
        for (int done = 0; done < n; done += 1000) {
            int m = Math.min(1000, n - done);
            tx.executeWithoutResult(s -> {
                for (int i = 0; i < m; i++) {
                    repo.save(make.get());
                    if ((i + 1) % 50 == 0) {
                        em.flush();
                        em.clear();
                    }
                }
            });
        }
        double sec = (System.nanoTime() - t0) / 1e9;
        return new Result(
                sec, stats.getPrepareStatementCount(), status("Com_insert") - ins0, status("Com_select") - sel0);
    }

    long status(String name) {
        return jdbc.query("SHOW GLOBAL STATUS LIKE '" + name + "'", rs -> rs.next() ? rs.getLong(2) : 0L);
    }

    public String columnType(String table) {
        return jdbc.queryForObject(
                "SELECT COLUMN_TYPE FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = 'wp'"
                        + " AND TABLE_NAME = ? AND COLUMN_NAME = 'id'",
                String.class,
                table);
    }

    public long count(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
    }

    // ---- 행 만들기 -------------------------------------------------------------

    final Random rnd = new Random(29);
    final Ids.Gen v7 = Ids.V7.gen(29);
    final Ids.Gen tsid = Ids.TSID.gen(29);

    String payload() {
        char[] s = new char[100];
        for (int i = 0; i < s.length; i++) {
            s[i] = (char) ('a' + rnd.nextInt(26));
        }
        return new String(s);
    }

    UUID nextV7() {
        ByteBuffer b = ByteBuffer.wrap((byte[]) v7.next());
        return new UUID(b.getLong(), b.getLong());
    }

    public WpEntities.Identity identity() {
        var e = new WpEntities.Identity();
        e.fill(rnd.nextLong() & Long.MAX_VALUE, payload());
        return e;
    }

    public WpEntities.UuidRandom uuidRandom() {
        var e = new WpEntities.UuidRandom();
        e.fill(rnd.nextLong() & Long.MAX_VALUE, payload());
        return e;
    }

    public WpEntities.V7Plain v7Plain() {
        var e = new WpEntities.V7Plain();
        e.id = nextV7();
        e.fill(rnd.nextLong() & Long.MAX_VALUE, payload());
        return e;
    }

    public WpEntities.V7Persistable v7Persistable() {
        var e = new WpEntities.V7Persistable();
        e.id = nextV7();
        e.fill(rnd.nextLong() & Long.MAX_VALUE, payload());
        return e;
    }

    public WpEntities.Tsid tsid() {
        var e = new WpEntities.Tsid();
        e.id = (Long) tsid.next();
        e.fill(rnd.nextLong() & Long.MAX_VALUE, payload());
        return e;
    }
}
