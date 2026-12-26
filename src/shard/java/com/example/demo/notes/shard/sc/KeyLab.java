package com.example.demo.notes.shard.sc;

import com.example.demo.notes.shard.common.Db;
import com.example.demo.notes.shard.common.Gen;
import com.example.demo.notes.shard.common.Text;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.IntUnaryOperator;

/** 3절 — 샤드 키 고르기: 뜨거운 샤드 · 뜨거운 키 · 키에 없는 칸으로 찾기. */
public final class KeyLab {

    static final LocalDateTime BOUNDARY = LocalDateTime.of(2026, 7, 1, 0, 0);

    private KeyLab() {}

    public static void run(int reps, String only) throws Exception {
        if (only == null || only.contains("hot")) {
            hot();
        }
        if (only == null || only.contains("scatter")) {
            scatter(reps);
        }
    }

    // ------------------------------------------------------------------ 뜨거운 샤드 · 뜨거운 키

    static void hot() throws SQLException {
        System.out.println("## 3-1 새 주문 10,000건이 어느 샤드로 가나 (샤드별 Innodb_rows_inserted 차이)");
        System.out.println("  샤드 키 · 나누는 법                      샤드 0    샤드 1");
        for (int s = 0; s < 2; s++) {
            Db.exec(
                    s,
                    "DROP TABLE IF EXISTS new_orders",
                    Gen.DDL.replace("CREATE TABLE orders", "CREATE TABLE new_orders"));
        }
        // 기존 20만 행을 범위 키로 나눴다면 (계산)
        long before = 0;
        for (long i = 1; i <= Gen.ORDERS; i++) {
            if (Gen.createdOf(i).isBefore(BOUNDARY)) {
                before++;
            }
        }
        System.out.printf("  (참고) 기존 20만 행을 created_at 범위로   %,7d   %,7d  ← 계산%n", before, Gen.ORDERS - before);
        // (가) 범위: created_at < 2026-07-01 이면 샤드 0
        insertAndCount(
                "created_at 범위 (7월 1일 경계)", i -> Gen.createdOf(i).isBefore(BOUNDARY) ? 0 : 1, i -> Gen.userOf(i));
        // (나) 해시: user_id % 2
        insertAndCount("user_id % 2", i -> Gen.userOf(i) % 2, i -> Gen.userOf(i));
        // (다) 해시인데 사용자 42 가 주문의 20%
        IntUnaryOperator hotUser = i -> i % 5 == 0 ? 42 : Gen.userOf(i);
        insertAndCount("user_id % 2, 사용자 42가 20%", i -> hotUser.applyAsInt(i) % 2, hotUser);
        // 논리 샤드 16개라면 (계산)
        long[] by16 = new long[16];
        for (int i = Gen.ORDERS + 1; i <= Gen.ORDERS + 10_000; i++) {
            by16[hotUser.applyAsInt(i) % 16]++;
        }
        long max = Arrays.stream(by16).max().orElse(0);
        long min = Arrays.stream(by16).min().orElse(0);
        System.out.printf(
                "  (계산) 같은 데이터를 user_id %% 16 으로%n         가장 큰 샤드 %,d (%.0f%%) · 가장 작은 샤드 %,d%n%n",
                max, 100.0 * max / 10_000, min);
    }

    interface Route {
        int shard(int i);
    }

    static void insertAndCount(String label, Route route, IntUnaryOperator userOf) throws SQLException {
        long[] before = {inserted(0), inserted(1)};
        Connection[] cs = {Db.connect(0), Db.connect(1)};
        PreparedStatement[] ps = new PreparedStatement[2];
        try {
            for (int s = 0; s < 2; s++) {
                cs[s].setAutoCommit(false);
                ps[s] = cs[s].prepareStatement("INSERT INTO new_orders"
                        + " (id, user_id, product_id, amount, order_no, created_at) VALUES (?, ?, ?, ?, ?, ?)");
            }
            for (int i = Gen.ORDERS + 1; i <= Gen.ORDERS + 10_000; i++) {
                int s = route.shard(i);
                ps[s].setLong(1, i);
                ps[s].setInt(2, userOf.applyAsInt(i));
                ps[s].setInt(3, Gen.productOf(i));
                ps[s].setInt(4, Gen.amountOf(i));
                ps[s].setString(5, Gen.orderNoOf(i));
                ps[s].setTimestamp(6, Timestamp.valueOf(Gen.createdOf(i)));
                ps[s].addBatch();
            }
            for (int s = 0; s < 2; s++) {
                ps[s].executeBatch();
                cs[s].commit();
            }
        } finally {
            for (int s = 0; s < 2; s++) {
                cs[s].close();
            }
        }
        long a = inserted(0) - before[0];
        long b = inserted(1) - before[1];
        System.out.printf("  %s %,7d   %,7d%n", Text.pad(label, 40), a, b);
        for (int s = 0; s < 2; s++) {
            Db.exec(s, "TRUNCATE new_orders");
        }
    }

    static long inserted(int shard) {
        try (Connection c = Db.connect(shard);
                ResultSet rs = c.createStatement().executeQuery("SHOW GLOBAL STATUS LIKE 'Innodb_rows_inserted'")) {
            rs.next();
            return rs.getLong(2);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    // ------------------------------------------------------------------ scatter-gather

    static final int SG_ORDERS = 40_000;
    static final int LOOKUPS = 300;

    static void scatter(int reps) throws Exception {
        System.out.printf("## 3-2 주문 %,d건을 user_id %% N 으로 논리 샤드 N개에 (서버 둘에 번갈아)%n", SG_ORDERS);
        System.out.println("   찾기 " + LOOKUPS + "번의 한 번당 ms — 중앙값 / p99");
        System.out.println("  N   user_id로   order_no로(차례로)    order_no로(동시에)  보낸 쿼리");
        for (int n : new int[] {2, 4, 8, 16}) {
            Connection[] cs = build(n);
            ExecutorService pool = Executors.newFixedThreadPool(n);
            try {
                List<Double> byUser = new ArrayList<>();
                List<Double> seq = new ArrayList<>();
                List<Double> par = new ArrayList<>();
                for (int rep = 0; rep <= reps; rep++) {
                    List<Double> u = new ArrayList<>();
                    List<Double> sq = new ArrayList<>();
                    List<Double> pr = new ArrayList<>();
                    for (int k = 0; k < LOOKUPS; k++) {
                        long i = 1 + Long.remainderUnsigned(Gen.mix(k * 7L + rep), SG_ORDERS);
                        int user = Gen.userOf(i);
                        String no = Gen.orderNoOf(i);
                        long t0 = System.nanoTime();
                        count(cs[user % n], "user_id", user);
                        u.add(Db.ms(System.nanoTime() - t0));
                        t0 = System.nanoTime();
                        long found = 0;
                        for (Connection c : cs) {
                            found += count(c, "order_no", no);
                        }
                        sq.add(Db.ms(System.nanoTime() - t0));
                        t0 = System.nanoTime();
                        List<Future<Long>> fs = new ArrayList<>();
                        for (Connection c : cs) {
                            fs.add(pool.submit(() -> count(c, "order_no", no)));
                        }
                        long found2 = 0;
                        for (Future<Long> f : fs) {
                            found2 += f.get();
                        }
                        pr.add(Db.ms(System.nanoTime() - t0));
                        if (found != 1 || found2 != 1) {
                            throw new IllegalStateException("order_no " + no + " 가 " + found + "건");
                        }
                    }
                    if (rep > 0) { // 0회차는 예열
                        byUser.addAll(u);
                        seq.addAll(sq);
                        par.addAll(pr);
                    }
                }
                System.out.printf(
                        "  %-3d %s %s %s %5d%n",
                        n, Text.rpad(mp(byUser), 10), Text.rpad(mp(seq), 18), Text.rpad(mp(par), 18), n);
            } finally {
                pool.shutdown();
                for (Connection c : cs) {
                    c.close();
                }
            }
        }
        System.out.println("  (예열 1회 뒤 " + reps + "회 × " + LOOKUPS + "번을 모은 값. user_id로는 쿼리 1개)");
        System.out.println();
        for (int s = 0; s < 2; s++) {
            try (Connection c = Db.connect(s);
                    Statement st = c.createStatement()) {
                for (String[] r : Db.rows(
                        c, "SELECT SCHEMA_NAME FROM information_schema.SCHEMATA" + " WHERE SCHEMA_NAME LIKE 'sg%'")) {
                    st.execute("DROP DATABASE " + r[0]);
                }
            }
        }
    }

    static String mp(List<Double> xs) {
        List<Double> s = new ArrayList<>(xs);
        s.sort(null);
        double p99 = s.get((int) Math.ceil(0.99 * s.size()) - 1);
        return String.format("%.2f / %.1f", Text.median(s), p99);
    }

    static long count(Connection c, String col, Object v) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM orders WHERE " + col + " = ?")) {
            ps.setObject(1, v);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    /** 논리 샤드 n 개 = 스키마 sg{n}_{k}, 서버 k % 2. 연결을 돌려준다(쿼리 보낼 곳). */
    static Connection[] build(int n) throws SQLException {
        Connection[] cs = new Connection[n];
        for (int k = 0; k < n; k++) {
            String schema = String.format("sg%d_%02d", n, k);
            int server = k % 2;
            try (Connection c = Db.connect(server);
                    Statement s = c.createStatement()) {
                s.execute("DROP DATABASE IF EXISTS " + schema);
                s.execute("CREATE DATABASE " + schema);
            }
            cs[k] = Db.connect(server, schema);
            final int kk = k;
            Gen.fill(cs[k], "orders", kk, u -> u % n, 1, SG_ORDERS);
        }
        return cs;
    }
}
