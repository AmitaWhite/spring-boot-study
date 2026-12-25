package com.example.demo.notes.ddl.sc;

import com.example.demo.notes.ddl.common.Box;
import com.example.demo.notes.ddl.common.Lat;
import com.example.demo.notes.ddl.common.Opt;
import com.example.demo.notes.ddl.common.Text;
import com.zaxxer.hikari.HikariDataSource;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;

/**
 * D5. 스키마를 바꾸는 동안 "지금 떠 있는 앱"(MyBatis 매퍼)이 깨지나.
 *
 * 배포는 DDL 과 동시에 끝나지 않는다. 롤링 배포 동안 옛 버전과 새 버전이 함께 돈다.
 * 매퍼 모양 네 가지를 초당 50번씩 부르며 3초에 DDL 을 건다(8초).
 *
 * 1부: 흔한 DDL 네 가지가 옛 매퍼를 깨뜨리나.
 * 2부: memo → note 이름 바꾸기를 expand/contract 일곱 단계로. 배포 단계에서는 이웃한 두 버전을 함께 돌린다.
 * "앞 실패"는 DDL 이 끝나기 전에 시작한 호출 중 실패한 수다(DDL 과 겹친 호출).
 */
public final class CompatLab {

    /** 행 하나. MyBatis 가 열 이름을 camelCase 로 맞춰 채운다. */
    public static class Order {
        public Long id;
        public Long userId;
        public String status;
        public Integer amount;
        public String memo;
        public String note;
        public LocalDateTime createdAt;

        public Long getId() {
            return id;
        }

        public void setId(Long v) {
            id = v;
        }

        public Long getUserId() {
            return userId;
        }

        public void setUserId(Long v) {
            userId = v;
        }

        public String getStatus() {
            return status;
        }

        public void setStatus(String v) {
            status = v;
        }

        public Integer getAmount() {
            return amount;
        }

        public void setAmount(Integer v) {
            amount = v;
        }

        public String getMemo() {
            return memo;
        }

        public void setMemo(String v) {
            memo = v;
        }

        public String getNote() {
            return note;
        }

        public void setNote(String v) {
            note = v;
        }

        public LocalDateTime getCreatedAt() {
            return createdAt;
        }

        public void setCreatedAt(LocalDateTime v) {
            createdAt = v;
        }
    }

    /** 옛 앱(v1): 열을 적어서 읽고 쓴다. memo 만 안다. */
    public interface V1 {
        @Select("SELECT id, user_id, status, amount, memo, created_at FROM orders WHERE id = #{id}")
        Order find(long id);

        @Insert("INSERT INTO orders (id, user_id, status, amount, memo, created_at) "
                + "VALUES (#{id}, #{userId}, #{status}, #{amount}, #{memo}, #{createdAt})")
        int insert(Order o);
    }

    /** 옛 앱의 다른 모양: SELECT * 와 열 목록 없는 INSERT. */
    public interface Loose {
        @Select("SELECT * FROM orders WHERE id = #{id}")
        Order find(long id);

        @Insert("INSERT INTO orders VALUES (#{id}, #{userId}, #{status}, #{amount}, #{memo}, #{createdAt})")
        int insert(Order o);
    }

    /** v2: memo · note 둘 다 쓰고, 읽기는 memo. */
    public interface V2 {
        @Select("SELECT id, user_id, status, amount, memo, created_at FROM orders WHERE id = #{id}")
        Order find(long id);

        @Insert("INSERT INTO orders (id, user_id, status, amount, memo, note, created_at) "
                + "VALUES (#{id}, #{userId}, #{status}, #{amount}, #{memo}, #{memo}, #{createdAt})")
        int insert(Order o);
    }

    /** v3: 읽기를 note 로 바꾸고, 쓰기는 아직 둘 다. */
    public interface V3 {
        @Select("SELECT id, user_id, status, amount, note AS memo, created_at FROM orders WHERE id = #{id}")
        Order find(long id);

        @Insert("INSERT INTO orders (id, user_id, status, amount, memo, note, created_at) "
                + "VALUES (#{id}, #{userId}, #{status}, #{amount}, #{memo}, #{memo}, #{createdAt})")
        int insert(Order o);
    }

    /** v4: note 만 안다. */
    public interface V4 {
        @Select("SELECT id, user_id, status, amount, note AS memo, created_at FROM orders WHERE id = #{id}")
        Order find(long id);

        @Insert("INSERT INTO orders (id, user_id, status, amount, note, created_at) "
                + "VALUES (#{id}, #{userId}, #{status}, #{amount}, #{memo}, #{createdAt})")
        int insert(Order o);
    }

    /** 호출 하나. 돌려준 값이 false 면 "오류 없이 틀림"(memo 가 비어 옴). */
    interface Call {
        boolean run(SqlSession s, long id) throws Exception;
    }

    record Kind(String name, Call call) {}

    static final class Count {
        long okBefore;
        long okAfter;
        long silentAfter;
        long errAfter;
        long errBefore;
        final Map<String, Long> errs = new LinkedHashMap<>();
    }

    static SqlSessionFactory factory;
    static final AtomicLong NEXT_ID = new AtomicLong();
    static int rows;

    public static void run(Opt o) throws Exception {
        rows = o.i("rows", 100_000);
        Box.up();
        try (HikariDataSource ds = Box.pool(10)) {
            Configuration cfg = new Configuration(new Environment("lab", new JdbcTransactionFactory(), ds));
            cfg.setMapUnderscoreToCamelCase(true);
            cfg.addMapper(V1.class);
            cfg.addMapper(Loose.class);
            cfg.addMapper(V2.class);
            cfg.addMapper(V3.class);
            cfg.addMapper(V4.class);
            factory = new SqlSessionFactoryBuilder().build(cfg);
            String part = o.str("part", "all");
            if (!part.equals("expand")) {
                partOne();
            }
            if (!part.equals("break")) {
                partTwo();
            }
        }
    }

    static List<Kind> oldKinds() {
        return List.of(
                new Kind(
                        "v1 조회 (열을 적음)", (s, id) -> memoOk(s.getMapper(V1.class).find(id))),
                new Kind("v1 저장 (열을 적음)", (s, id) -> s.getMapper(V1.class).insert(newOrder()) == 1),
                new Kind(
                        "SELECT * 조회",
                        (s, id) -> memoOk(s.getMapper(Loose.class).find(id))),
                new Kind("열 목록 없는 INSERT", (s, id) -> s.getMapper(Loose.class).insert(newOrder()) == 1));
    }

    static void partOne() throws Exception {
        System.out.println("## D5-1 DDL 이 떠 있는 옛 앱을 깨뜨리나 (orders " + String.format("%,d", rows) + "행, 각 1회)");
        System.out.println("호출 모양마다 50회/초 · 8초, DDL 은 3초. 숫자는 DDL 뒤 호출 수 기준.");
        String[][] ddls = {
            {"열 추가 (NULL 허용)", "ALTER TABLE orders ADD COLUMN note VARCHAR(50) NULL"},
            {"열 추가 (NOT NULL, DEFAULT 없음)", "ALTER TABLE orders ADD COLUMN region VARCHAR(10) NOT NULL"},
            {"열 이름 바꾸기 memo → note", "ALTER TABLE orders RENAME COLUMN memo TO note"},
            {"열 삭제 memo", "ALTER TABLE orders DROP COLUMN memo"},
        };
        for (String[] d : ddls) {
            Box.seed(rows);
            NEXT_ID.set(rows + 1);
            System.out.println("### " + d[0] + " — " + d[1]);
            drive(oldKinds(), d[1], 8000);
        }
        System.out.println();
    }

    static void partTwo() throws Exception {
        System.out.println("## D5-2 expand/contract — memo 를 note 로 (orders " + String.format("%,d", rows) + "행, 1회)");
        System.out.println("단계마다 이웃한 두 버전을 함께 50회/초씩 · 8초. DDL 이 있으면 3초에.");
        Box.seed(rows);
        NEXT_ID.set(rows + 1);
        List<Kind> v1 = List.of(
                new Kind("v1 조회", (s, id) -> memoOk(s.getMapper(V1.class).find(id))),
                new Kind("v1 저장", (s, id) -> s.getMapper(V1.class).insert(newOrder()) == 1));
        List<Kind> v2 = List.of(
                new Kind("v2 조회", (s, id) -> memoOk(s.getMapper(V2.class).find(id))),
                new Kind("v2 저장", (s, id) -> s.getMapper(V2.class).insert(newOrder()) == 1));
        List<Kind> v3 = List.of(
                new Kind("v3 조회 (note)", (s, id) -> memoOk(s.getMapper(V3.class).find(id))),
                new Kind("v3 저장", (s, id) -> s.getMapper(V3.class).insert(newOrder()) == 1));
        List<Kind> v4 = List.of(
                new Kind("v4 조회 (note)", (s, id) -> memoOk(s.getMapper(V4.class).find(id))),
                new Kind("v4 저장 (note 만)", (s, id) -> s.getMapper(V4.class).insert(newOrder()) == 1));

        System.out.println("### ① expand: note 열 추가 (v1 이 돌고 있다)");
        drive(v1, "ALTER TABLE orders ADD COLUMN note VARCHAR(50) NULL", 8000);
        System.out.println("### ② v2 배포 중 (v1 · v2 함께): 둘 다 쓰고 memo 로 읽는다");
        drive(join(v1, v2), null, 8000);
        System.out.println("### ③ v2 만 남은 뒤 채우기: note IS NULL 인 행을 1,000행씩");
        long t0 = System.nanoTime();
        int batches = 0;
        long filled = 0;
        while (true) {
            long lo = Box.longValue("SELECT COALESCE(MIN(id), -1) FROM orders WHERE note IS NULL");
            if (lo < 0) {
                break;
            }
            try (var c = Box.connect();
                    var s = c.createStatement()) {
                filled += s.executeUpdate("UPDATE orders SET note = memo WHERE id >= " + lo + " AND id < " + (lo + 1000)
                        + " AND note IS NULL");
            }
            batches++;
        }
        System.out.printf(
                "  %,d행을 %d번에 채움 (%.1f초). note 가 memo 와 다른 행: %d%n",
                filled,
                batches,
                (System.nanoTime() - t0) / 1e9,
                Box.longValue("SELECT COUNT(*) FROM orders WHERE NOT (note <=> memo)"));
        System.out.println("### ④ v3 배포 중 (v2 · v3 함께): 읽기를 note 로");
        drive(join(v2, v3), null, 8000);
        System.out.println("### ⑤ v3 만 남은 뒤 memo 를 NULL 허용으로 (v4 가 memo 를 안 써도 INSERT 가 되게)");
        drive(v3, "ALTER TABLE orders MODIFY memo VARCHAR(50) NULL", 8000);
        System.out.println("### ⑥ v4 배포 중 (v3 · v4 함께): note 만 쓴다");
        drive(join(v3, v4), null, 8000);
        System.out.println("### ⑦ contract: v4 만 남은 뒤 memo 삭제");
        drive(v4, "ALTER TABLE orders DROP COLUMN memo", 8000);
    }

    static List<Kind> join(List<Kind> a, List<Kind> b) {
        List<Kind> r = new ArrayList<>(a);
        r.addAll(b);
        return r;
    }

    static boolean memoOk(Order o) {
        return o != null && o.memo != null;
    }

    static Order newOrder() {
        Order o = new Order();
        o.id = NEXT_ID.getAndIncrement();
        o.userId = o.id % 50_000;
        o.status = "PAID";
        o.amount = 1000;
        o.memo = "memo-" + o.id;
        o.createdAt = LocalDateTime.of(2026, 12, 16, 0, 0);
        return o;
    }

    /** kinds 를 각각 50회/초로 durationMs 동안. ddl 이 있으면 3초에 걸고, 끝난 뒤 호출을 "뒤"로 센다. */
    static void drive(List<Kind> kinds, String ddl, long durationMs) throws Exception {
        Map<Kind, Count> counts = new LinkedHashMap<>();
        kinds.forEach(k -> counts.put(k, new Count()));
        ExecutorService ex = Executors.newFixedThreadPool(50);
        long start = System.nanoTime();
        final long[] ddlEnd = {ddl == null ? 0 : Long.MAX_VALUE};
        final String[] ddlResult = {""};
        Thread dt = null;
        if (ddl != null) {
            dt = Thread.ofPlatform().start(() -> {
                Lat.until(start + 3_000_000_000L);
                try {
                    ddlResult[0] = MdlLab.ddl(ddl, 0);
                } catch (Exception e) {
                    ddlResult[0] = "실패: " + e.getMessage();
                }
                ddlEnd[0] = System.nanoTime();
            });
        }
        SplittableRandom rnd = new SplittableRandom(7);
        long interval = 20_000_000L; // 종류마다 50회/초
        long n = durationMs * 1_000_000L / interval;
        for (long i = 0; i < n; i++) {
            Lat.until(start + i * interval);
            for (Kind k : kinds) {
                long id = 1 + rnd.nextInt(rows);
                ex.submit(() -> {
                    boolean ok;
                    String err = null;
                    long t = System.nanoTime();
                    try (SqlSession s = factory.openSession(true)) {
                        ok = k.call.run(s, id);
                    } catch (Exception e) {
                        ok = false;
                        Throwable c = e;
                        while (c.getCause() != null) {
                            c = c.getCause();
                        }
                        err = c.getMessage() == null ? c.getClass().getSimpleName() : c.getMessage();
                        if (err.length() > 60) {
                            err = err.substring(0, 60) + "…";
                        }
                    }
                    boolean after = t > ddlEnd[0];
                    Count cnt = counts.get(k);
                    synchronized (cnt) {
                        if (!after) {
                            if (err == null) {
                                cnt.okBefore++;
                            } else {
                                cnt.errBefore++;
                            }
                        } else if (err != null) {
                            cnt.errAfter++;
                            cnt.errs.merge(err, 1L, Long::sum);
                        } else if (!ok) {
                            cnt.silentAfter++;
                        } else {
                            cnt.okAfter++;
                        }
                    }
                });
            }
        }
        ex.shutdown();
        ex.awaitTermination(60, TimeUnit.SECONDS);
        if (dt != null) {
            dt.join();
            System.out.println("  DDL: " + ddlResult[0]);
        }
        System.out.println("  " + Text.pad("호출", 26) + Text.rpad("앞 실패", 8) + Text.rpad("뒤 정상", 8)
                + Text.rpad("뒤 실패", 8) + Text.rpad("뒤 조용히 틀림", 15) + "  오류");
        for (var e : counts.entrySet()) {
            Count c = e.getValue();
            System.out.println("  " + Text.pad(e.getKey().name, 26) + Text.rpad(String.valueOf(c.errBefore), 8)
                    + Text.rpad(String.valueOf(c.okAfter), 8) + Text.rpad(String.valueOf(c.errAfter), 8)
                    + Text.rpad(String.valueOf(c.silentAfter), 15) + "  "
                    + (c.errs.isEmpty() ? "" : c.errs.keySet().iterator().next()));
        }
    }
}
