package com.example.demo.notes.shard.common;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.function.IntUnaryOperator;

/**
 * 실험 데이터. 주문 i(1 ~ 200,000)의 모든 칸을 i 로 계산한다. 언제 만들어도 같은 행이 나온다.
 *
 * - id: 앱이 정한 전역 번호 i (샤드마다 AUTO_INCREMENT 를 쓰면 생기는 일은 6절)
 * - user_id: 1 ~ 10,000 (섞기 함수로 흩는다)
 * - created_at: 2026-01-01 00:00 부터 주문마다 2분씩 (같은 시각 없음)
 * - product_id: 5절 ③(집계)용. 1 ~ 5 는 샤드 0 사용자만, 6 ~ 10 은 샤드 1 사용자만 산다(지역 상품),
 *   11 은 양쪽에서 조금씩, 100 ~ 1099 는 배경
 * - order_no: 주문 번호(샤드 키가 아닌 칸으로 찾기, 3절)
 */
public final class Gen {

    public static final int ORDERS = 200_000;
    public static final int USERS = 10_000;
    public static final LocalDateTime BASE = LocalDateTime.of(2026, 1, 1, 0, 0);

    public static final String DDL = """
            CREATE TABLE orders (
              id         BIGINT      NOT NULL PRIMARY KEY,
              user_id    INT         NOT NULL,
              product_id INT         NOT NULL,
              amount     INT         NOT NULL,
              order_no   CHAR(12)    NOT NULL,
              created_at DATETIME(6) NOT NULL,
              KEY idx_user_created (user_id, created_at),
              KEY idx_created (created_at, id),
              KEY idx_order_no (order_no)
            )""";

    private Gen() {}

    /** splitmix64 — 같은 입력이면 같은 출력, 고르게 흩어진다. */
    public static long mix(long x) {
        long z = x + 0x9E3779B97F4A7C15L;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    public static int userOf(long i) {
        return (int) Long.remainderUnsigned(mix(i), USERS) + 1;
    }

    public static LocalDateTime createdOf(long i) {
        return BASE.plusMinutes(2 * i);
    }

    public static String orderNoOf(long i) {
        return String.format("%012x", mix(i * 31 + 7) & 0xFFFF_FFFF_FFFFL);
    }

    public static int productOf(long i) {
        long r = i % 1000;
        if (r < 30) {
            return (userOf(i) % 2 == 0 ? 1 : 6) + (int) ((i / 1000) % 5);
        }
        if (r < 34) {
            return 11;
        }
        return 100 + (int) Long.remainderUnsigned(mix(i * 17 + 3), 1000);
    }

    public static int amountOf(long i) {
        return 1000 + (int) Long.remainderUnsigned(mix(i * 13 + 1), 50_000);
    }

    /** orders 를 지우고 다시 만들어 i ∈ [from, to] 중 route(user_id) == shard 인 행만 넣는다. */
    public static void fill(Connection c, String table, int shard, IntUnaryOperator route, int from, int to)
            throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute("DROP TABLE IF EXISTS " + table);
            s.execute(DDL.replace("CREATE TABLE orders", "CREATE TABLE " + table));
        }
        insert(c, table, shard, route, from, to);
    }

    public static void insert(Connection c, String table, int shard, IntUnaryOperator route, int from, int to)
            throws SQLException {
        c.setAutoCommit(false);
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + table
                + " (id, user_id, product_id, amount, order_no, created_at) VALUES (?, ?, ?, ?, ?, ?)")) {
            int n = 0;
            for (long i = from; i <= to; i++) {
                int u = userOf(i);
                if (route.applyAsInt(u) != shard) {
                    continue;
                }
                ps.setLong(1, i);
                ps.setInt(2, u);
                ps.setInt(3, productOf(i));
                ps.setInt(4, amountOf(i));
                ps.setString(5, orderNoOf(i));
                ps.setTimestamp(6, Timestamp.valueOf(createdOf(i)));
                ps.addBatch();
                if (++n % 2000 == 0) {
                    ps.executeBatch();
                }
            }
            ps.executeBatch();
            c.commit();
        } finally {
            c.setAutoCommit(true);
        }
    }

    /** 1 ~ 5절의 기본 데이터: user_id % 2 로 나눈 orders. 두 샤드를 합쳐 200,000행이 이미 있으면 그대로 둔다. */
    public static void ensureOrders() {
        try {
            long total = 0;
            for (int s = 0; s < 2; s++) {
                try (Connection c = Db.connect(s)) {
                    if (Db.num(
                                    c,
                                    "SELECT COUNT(*) FROM information_schema.TABLES"
                                            + " WHERE TABLE_SCHEMA = 'shard' AND TABLE_NAME = 'orders'")
                            == 1) {
                        total += Db.num(c, "SELECT COUNT(*) FROM orders");
                    }
                }
            }
            if (total == ORDERS) {
                return;
            }
            for (int s = 0; s < 2; s++) {
                try (Connection c = Db.connect(s)) {
                    fill(c, "orders", s, u -> u % 2, 1, ORDERS);
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }
}
