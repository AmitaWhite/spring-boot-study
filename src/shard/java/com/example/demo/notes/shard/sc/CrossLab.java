package com.example.demo.notes.shard.sc;

import com.example.demo.notes.shard.common.Db;
import com.example.demo.notes.shard.common.Gen;
import com.example.demo.notes.shard.common.Text;
import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;

/** 5절 — 샤드를 넘으면 깨지는 것: 페이징 · 유니크 · 집계 · 트랜잭션. */
public final class CrossLab {

    record Row(String createdAt, long id) {}

    static final Comparator<Row> NEWEST =
            Comparator.comparing(Row::createdAt).thenComparingLong(Row::id).reversed();

    private CrossLab() {}

    public static void run(int reps, String only) throws Exception {
        Gen.ensureOrders();
        if (only == null || only.contains("page")) {
            paging(reps);
        }
        if (only == null || only.contains("unique")) {
            unique();
        }
        if (only == null || only.contains("topk")) {
            topk();
        }
        if (only == null || only.contains("tx")) {
            transfer(reps);
        }
    }

    // ------------------------------------------------------------------ ① 페이징

    static void paging(int reps) throws SQLException {
        List<Row> truth = new ArrayList<>();
        for (int s = 0; s < 2; s++) {
            try (Connection c = Db.connect(s)) {
                for (String[] r : Db.rows(c, "SELECT created_at, id FROM orders")) {
                    truth.add(new Row(r[0], Long.parseLong(r[1])));
                }
            }
        }
        truth.sort(NEWEST);
        int[] pages = {1, 10, 100, 1000, 2500};
        System.out.println("## 5-1 최근 주문 목록 size 20 — 샤드 둘에서 한 쪽(page) 만들기");
        System.out.println("  쪽    방법             받은 행  거친 행(샤드 0 · 1)  정답    ms");
        Connection[] cs = {Db.connect(0), Db.connect(1)};
        try {
            for (int p : pages) {
                int off = (p - 1) * 20;
                List<Row> want = truth.subList(off, off + 20);
                for (String how : List.of("전체 OFFSET", "샤드마다 절반", "keyset")) {
                    List<Double> times = new ArrayList<>();
                    String[] last = null;
                    for (int rep = 0; rep < reps + 1; rep++) {
                        String[] r = page(cs, how, off, off == 0 ? null : truth.get(off - 1));
                        if (rep > 0) {
                            times.add(Db.ms(Long.parseLong(r[4])));
                        }
                        last = r;
                    }
                    // last = {받은 행, 거친 행0, 거친 행1, id 목록}
                    String same = last[3].equals(ids(want)) ? "같다" : "다르다";
                    System.out.printf(
                            "  %-5d %s%8s %20s  %s %s%n",
                            p, Text.pad(how, 15), last[0], last[1] + " · " + last[2], Text.pad(same, 6), fmt(times));
                }
            }
        } finally {
            cs[0].close();
            cs[1].close();
        }
        System.out.println("  (ms: 예열 1회 뒤 " + reps + "회. 두 샤드의 SELECT 를 차례로 받는 데까지, 합치기 빼고)");
        System.out.println("  (샤드마다 절반 = 각 샤드에서 OFFSET/2 를 건너뛰고 10행씩)");
        System.out.println();
    }

    static String fmt(List<Double> xs) {
        StringBuilder b = new StringBuilder();
        for (double x : xs) {
            b.append(b.length() == 0 ? "" : " · ").append(String.format(x < 10 ? "%.1f" : "%.0f", x));
        }
        return b.toString();
    }

    static String ids(List<Row> rows) {
        StringBuilder b = new StringBuilder();
        for (Row r : rows) {
            b.append(r.id()).append(',');
        }
        return b.toString();
    }

    static String[] page(Connection[] cs, String how, int off, Row cursor) throws SQLException {
        List<Row> got = new ArrayList<>();
        long[] read = new long[2];
        long nanos = 0;
        for (int s = 0; s < 2; s++) {
            Connection c = cs[s];
            {
                Db.flushStatus(c);
                long t0 = System.nanoTime();
                List<String[]> rs;
                switch (how) {
                    case "전체 OFFSET" ->
                        rs = Db.rows(
                                c,
                                "SELECT created_at, id FROM orders ORDER BY created_at DESC, id DESC LIMIT ?",
                                off + 20);
                    case "샤드마다 절반" ->
                        rs = Db.rows(
                                c,
                                "SELECT created_at, id FROM orders ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?",
                                10,
                                off / 2);
                    default ->
                        rs = cursor == null
                                ? Db.rows(
                                        c,
                                        "SELECT created_at, id FROM orders ORDER BY created_at DESC, id DESC LIMIT 20")
                                : Db.rows(
                                        c,
                                        "SELECT created_at, id FROM orders WHERE created_at < ?"
                                                + " OR (created_at = ? AND id < ?)"
                                                + " ORDER BY created_at DESC, id DESC LIMIT 20",
                                        cursor.createdAt(),
                                        cursor.createdAt(),
                                        cursor.id());
                }
                nanos += System.nanoTime() - t0;
                read[s] = Db.sum(Db.handler(c));
                for (String[] r : rs) {
                    got.add(new Row(r[0], Long.parseLong(r[1])));
                }
            }
        }
        int received = got.size();
        got.sort(NEWEST);
        List<Row> page = how.equals("전체 OFFSET") ? got.subList(off, off + 20) : got.subList(0, 20);
        return new String[] {
            String.format("%,d", received),
            String.format("%,d", read[0]),
            String.format("%,d", read[1]),
            ids(page),
            Long.toString(nanos)
        };
    }

    // ------------------------------------------------------------------ ② 유니크

    static void unique() throws SQLException {
        String email = "kim@example.com";
        for (int s = 0; s < 2; s++) {
            Db.exec(
                    s,
                    "DROP TABLE IF EXISTS users",
                    "DROP TABLE IF EXISTS email_index",
                    "CREATE TABLE users (user_id INT PRIMARY KEY, email VARCHAR(100) NOT NULL, UNIQUE KEY uk_email (email))",
                    "CREATE TABLE email_index (email VARCHAR(100) PRIMARY KEY, user_id INT NOT NULL)");
        }
        System.out.println("## 5-2 이메일 유니크 — 샤드 키 user_id, 샤드마다 UNIQUE KEY (email)");
        for (int user : new int[] {1, 2}) {
            int s = user % 2;
            System.out.printf("  가입 user_id=%d (샤드 %d) %s → %s%n", user, s, email, insertUser(s, user, email));
        }
        System.out.printf(
                "  두 샤드에서 email = '%s' 인 행: %d + %d%n",
                email,
                Db.num(0, "SELECT COUNT(*) FROM users WHERE email = '" + email + "'"),
                Db.num(1, "SELECT COUNT(*) FROM users WHERE email = '" + email + "'"));
        System.out.println();
        for (int s = 0; s < 2; s++) {
            Db.exec(s, "TRUNCATE users");
        }
        int is = emailShard(email);
        System.out.printf(
                "## 5-2 고친 꼴 — 조회 표 email_index(email PK)에 먼저 넣는다%n" + "   이 표는 이메일로 나눈다: crc32(email) %% 2 = 샤드 %d%n",
                is);
        for (int user : new int[] {1, 2}) {
            String r = insertIndex(is, email, user);
            String u = r.equals("OK") ? " → users(샤드 " + (user % 2) + ") " + insertUser(user % 2, user, email) : "";
            System.out.printf("  가입 user_id=%d: email_index %s%s%n", user, r.replace(" for key", "\n      for key"), u);
        }
        System.out.println();
    }

    static int emailShard(String email) {
        CRC32 crc = new CRC32();
        crc.update(email.getBytes(StandardCharsets.UTF_8));
        return (int) (crc.getValue() % 2);
    }

    static String insertUser(int shard, int user, String email) {
        try (Connection c = Db.connect(shard);
                PreparedStatement ps = c.prepareStatement("INSERT INTO users (user_id, email) VALUES (?, ?)")) {
            ps.setInt(1, user);
            ps.setString(2, email);
            ps.executeUpdate();
            return "OK";
        } catch (SQLException e) {
            return e.getErrorCode() + " " + e.getMessage();
        }
    }

    static String insertIndex(int shard, String email, int user) {
        try (Connection c = Db.connect(shard);
                PreparedStatement ps = c.prepareStatement("INSERT INTO email_index (email, user_id) VALUES (?, ?)")) {
            ps.setString(1, email);
            ps.setInt(2, user);
            ps.executeUpdate();
            return "OK";
        } catch (SQLException e) {
            return e.getErrorCode() + " " + e.getMessage();
        }
    }

    // ------------------------------------------------------------------ ③ 집계

    /** 샤드마다 가져올 상위 개수. 할 수 있다에서 이 값만 바꿔 본다. */
    static final int LOCAL_K = 5;

    static void topk() throws SQLException {
        System.out.println("## 5-3 가장 많이 팔린 상품 5개 — 샤드 둘");
        Map<Integer, Long> local = new HashMap<>();
        Map<Integer, Long> all = new HashMap<>();
        int localRows = 0;
        int allRows = 0;
        for (int s = 0; s < 2; s++) {
            try (Connection c = Db.connect(s)) {
                List<String[]> top = Db.rows(
                        c,
                        "SELECT product_id, COUNT(*) c FROM orders GROUP BY product_id"
                                + " ORDER BY c DESC, product_id LIMIT " + LOCAL_K);
                StringBuilder b = new StringBuilder();
                for (String[] r : top) {
                    local.merge(Integer.parseInt(r[0]), Long.parseLong(r[1]), Long::sum);
                    b.append(r[0]).append('(').append(r[1]).append(") ");
                }
                localRows += top.size();
                System.out.printf(
                        "  샤드 %d의 TOP %d: %s%n", s, LOCAL_K, b.toString().trim());
                List<String[]> groups = Db.rows(c, "SELECT product_id, COUNT(*) FROM orders GROUP BY product_id");
                allRows += groups.size();
                for (String[] r : groups) {
                    all.merge(Integer.parseInt(r[0]), Long.parseLong(r[1]), Long::sum);
                }
            }
        }
        System.out.printf("  (가) 샤드마다 TOP %d → 합쳐 TOP 5 (받은 행 %d)%n      %s%n", LOCAL_K, localRows, top5(local));
        System.out.printf("  (나) 샤드마다 상품별 개수 전부 → 합쳐 TOP 5 (받은 행 %,d)%n      %s%n", allRows, top5(all));
        System.out.printf(
                "  상품 11: 샤드 0에서 %d, 샤드 1에서 %d%n%n",
                Db.num(0, "SELECT COUNT(*) FROM orders WHERE product_id = 11"),
                Db.num(1, "SELECT COUNT(*) FROM orders WHERE product_id = 11"));
    }

    static String top5(Map<Integer, Long> m) {
        StringBuilder b = new StringBuilder();
        m.entrySet().stream()
                .sorted(Map.Entry.<Integer, Long>comparingByValue()
                        .reversed()
                        .thenComparing(Map.Entry.comparingByKey()))
                .limit(5)
                .forEach(e ->
                        b.append(e.getKey()).append('(').append(e.getValue()).append(") "));
        return b.toString().trim();
    }

    // ------------------------------------------------------------------ ④ 트랜잭션

    static final long START = 1_000_000;

    static void transfer(int reps) throws Exception {
        System.out.println("## 5-4 계좌 1(샤드 1) → 계좌 2(샤드 0)로 10,000원 이체");
        System.out.println("   샤드 1 커밋 → (샤드 0 커밋 전에) 이체 프로세스를 kill -9");
        System.out.println("  회차  샤드 0 열린 트랜잭션    계좌 1      계좌 2          합");
        System.out.println("        (죽이기 전 → 뒤)");
        for (int rep = 1; rep <= reps; rep++) {
            for (int s = 0; s < 2; s++) {
                Db.exec(
                        s,
                        "DROP TABLE IF EXISTS accounts",
                        "CREATE TABLE accounts (id INT PRIMARY KEY, balance BIGINT NOT NULL)");
            }
            Db.exec(1, "INSERT INTO accounts VALUES (1, " + START + ")");
            Db.exec(0, "INSERT INTO accounts VALUES (2, " + START + ")");

            String java = System.getProperty("java.home") + File.separator + "bin" + File.separator + "java";
            Process p = new ProcessBuilder(
                            java,
                            "-cp",
                            System.getProperty("java.class.path"),
                            "com.example.demo.notes.shard.ShardLab",
                            "--shard.scenario=transfer-child",
                            "--shard.amount=10000")
                    .redirectErrorStream(true)
                    .start();
            BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
            String l;
            long trxBefore = -1;
            while ((l = in.readLine()) != null) {
                if (l.startsWith("COMMITTED shard1")) {
                    trxBefore = Db.num(0, "SELECT COUNT(*) FROM information_schema.innodb_trx");
                    p.destroyForcibly();
                    break;
                }
            }
            p.waitFor();
            long trxAfter = -1;
            for (int i = 0; i < 50; i++) {
                trxAfter = Db.num(0, "SELECT COUNT(*) FROM information_schema.innodb_trx");
                if (trxAfter == 0) {
                    break;
                }
                Db.sleep(100);
            }
            long a = Db.num(1, "SELECT balance FROM accounts WHERE id = 1");
            long b = Db.num(0, "SELECT balance FROM accounts WHERE id = 2");
            System.out.printf(
                    "  %4d  %d → %d %20s %11s %11s%n",
                    rep,
                    trxBefore,
                    trxAfter,
                    String.format("%,d", a),
                    String.format("%,d", b),
                    String.format("%,d", a + b));
        }
        System.out.printf("  (처음 합 %,d)%n", 2 * START);
        System.out.println();
    }

    /** 자식 프로세스: 두 샤드에 각각 트랜잭션을 열고, 샤드 1만 커밋한 뒤 멈춘다(부모가 kill -9). */
    public static void transferChild(long amount) throws Exception {
        Connection c1 = Db.connect(1);
        Connection c0 = Db.connect(0);
        c1.setAutoCommit(false);
        c0.setAutoCommit(false);
        try (Statement s1 = c1.createStatement();
                Statement s0 = c0.createStatement()) {
            s1.executeUpdate("UPDATE accounts SET balance = balance - " + amount + " WHERE id = 1");
            s0.executeUpdate("UPDATE accounts SET balance = balance + " + amount + " WHERE id = 2");
            c1.commit();
            System.out.println("COMMITTED shard1");
            System.out.flush();
            Thread.sleep(30_000);
            c0.commit();
            System.out.println("COMMITTED shard0");
        }
    }
}
