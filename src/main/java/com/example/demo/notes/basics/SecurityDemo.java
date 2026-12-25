package com.example.demo.notes.basics;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;

/**
 * 기초 11 — 보안. 실험이 있는 절(2 ~ 4절)마다 하나씩 있다. 서버도 Docker도 필요 없다.
 *
 *   ./gradlew -q runMain -Pmain=com.example.demo.notes.basics.SecurityDemo -Pargs=2
 *
 * 2: H2 메모리 DB에서 문자열 이어 붙이기(Statement)와 PreparedStatement, 정렬 허용 목록, 로그 주입
 * 3: SHA-256 · 솔트 · PBKDF2의 1회 시간, 인코딩(Base64) · 암호화(AES) · 해시의 차이
 * 4: record의 toString, 예외 메시지에 들어가는 입력값
 */
public class SecurityDemo {

    public static void main(String[] args) throws Exception {
        String arg = args.length > 0 ? args[0] : "";
        switch (arg) {
            case "2" -> section2();
            case "3" -> section3();
            case "4" -> section4();
            default -> System.out.println("인자: 2 · 3 · 4 (문서의 절 번호)");
        }
    }

    // ───────────────────────── 2절 ─────────────────────────

    static void section2() throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:h2:mem:sec11", "sa", "")) {
            try (Statement s = c.createStatement()) {
                s.execute("CREATE TABLE users(id INT PRIMARY KEY, name VARCHAR(20), pw VARCHAR(20))");
                s.execute("INSERT INTO users VALUES (1,'alice','apple'), (2,'bob','banana'), (3,'carol','cherry')");
            }

            String[][] inputs = {
                {"alice", "apple"},
                {"alice", "wrong"},
                {"' OR '1'='1", "' OR '1'='1"},
                {"alice' --", "x"},
            };

            System.out.println("## (1) 문자열 이어 붙이기 — Statement");
            for (String[] in : inputs) {
                String sql = "SELECT name FROM users WHERE name = '" + in[0] + "' AND pw = '" + in[1] + "'";
                System.out.println("name=" + in[0] + " | pw=" + in[1]);
                System.out.println("  " + sql.substring("SELECT name FROM users ".length()));
                try (Statement s = c.createStatement();
                        ResultSet rs = s.executeQuery(sql)) {
                    System.out.println("  → " + names(rs));
                }
            }

            System.out.println();
            System.out.println("## (2) 자리표시자 — PreparedStatement");
            for (String[] in : inputs) {
                try (PreparedStatement p = c.prepareStatement("SELECT name FROM users WHERE name = ? AND pw = ?")) {
                    p.setString(1, in[0]);
                    p.setString(2, in[1]);
                    try (ResultSet rs = p.executeQuery()) {
                        System.out.println("name=" + in[0] + " | pw=" + in[1] + " → " + names(rs));
                    }
                }
            }

            System.out.println();
            System.out.println("## (3) ORDER BY ? — 열 이름을 값으로 넣으면");
            for (String col : List.of("name", "pw")) {
                try (PreparedStatement p = c.prepareStatement("SELECT name FROM users ORDER BY ? DESC")) {
                    p.setString(1, col);
                    try (ResultSet rs = p.executeQuery()) {
                        System.out.println("ORDER BY ?(" + col + ") DESC → " + names(rs));
                    }
                } catch (java.sql.SQLException e) {
                    String first = e.getMessage().lines().findFirst().orElse("");
                    System.out.println(
                            "ORDER BY ?(" + col + ") → " + e.getClass().getSimpleName());
                    System.out.println("  " + first.replace("; SQL statement:", ""));
                }
            }

            System.out.println();
            System.out.println("## (4) 허용 목록 — 들어온 값은 열쇠로만 쓴다");
            for (String sort : List.of("name", "newest", "pw; DROP TABLE users")) {
                String orderBy = SORTS.get(sort);
                if (orderBy == null) {
                    System.out.println("sort=" + sort + " → 거절(400)");
                    continue;
                }
                try (Statement s = c.createStatement();
                        ResultSet rs = s.executeQuery("SELECT name FROM users ORDER BY " + orderBy)) {
                    System.out.println("sort=" + sort + " → ORDER BY " + orderBy + " → " + names(rs));
                }
            }
        }

        System.out.println();
        System.out.println("## (5) 로그 주입 — 입력의 줄바꿈");
        String evil = "mallory\nINFO  로그인 성공 user=admin";
        System.out.println("-- 그대로 찍기");
        logFail(evil);
        System.out.println("-- 줄바꿈을 \\n 글자로 바꿔 찍기");
        logFail(evil.replace("\r", "\\r").replace("\n", "\\n"));
    }

    /** 화면의 정렬 이름 → SQL 조각. SQL 조각은 코드에만 있다. */
    static final Map<String, String> SORTS = Map.of(
            "name", "name",
            "newest", "id DESC");

    static void logFail(String user) {
        System.out.println("WARN  로그인 실패 user=" + user);
    }

    static List<String> names(ResultSet rs) throws Exception {
        List<String> out = new ArrayList<>();
        while (rs.next()) out.add(rs.getString(1));
        return out;
    }

    // ───────────────────────── 3절 ─────────────────────────

    static void section3() throws Exception {
        HexFormat hex = HexFormat.of();

        System.out.println("## (1) SHA-256 — 같은 비밀번호를 쓰는 두 사람");
        System.out.println(
                "alice apple → " + hex.formatHex(sha256("apple".getBytes())).substring(0, 32) + "…");
        System.out.println(
                "bob   apple → " + hex.formatHex(sha256("apple".getBytes())).substring(0, 32) + "…");

        System.out.println();
        System.out.println("## (2) 사람마다 다른 솔트를 앞에 붙이면");
        SecureRandom rnd = new SecureRandom();
        for (String who : List.of("alice", "bob  ")) {
            byte[] salt = new byte[16];
            rnd.nextBytes(salt);
            byte[] h = sha256(concat(salt, "apple".getBytes()));
            System.out.println(who + " salt=" + hex.formatHex(salt).substring(0, 12) + "… → "
                    + hex.formatHex(h).substring(0, 32) + "…");
        }

        System.out.println();
        System.out.println("## (3) 사전 대입 — 솔트 없는 SHA-256 값 되돌리기");
        String leaked = hex.formatHex(sha256("apple".getBytes()));
        List<String> dict = List.of("123456", "password", "qwerty", "iloveyou", "apple", "dragon");
        int tried = 0;
        for (String guess : dict) {
            tried++;
            if (hex.formatHex(sha256(guess.getBytes())).equals(leaked)) {
                System.out.println("찾음: " + guess + " (" + tried + "번째 후보)");
                break;
            }
        }

        System.out.println();
        System.out.println("## (4) 1회 시간 — 예열 뒤 21번 잰 중앙값");
        byte[] salt = new byte[16];
        rnd.nextBytes(salt);
        double shaNs = medianNanos(() -> sha256(concat(salt, "apple".getBytes())), 20_000, 21, 1000);
        // 한글은 화면에서 두 칸이라 머리 줄은 손으로 맞췄다
        System.out.println("방식" + " ".repeat(14) + " " + " ".repeat(7) + "1회" + "  " + "1초에 몇 번");
        System.out.printf("%-18s %10s %12s%n", "SHA-256 x1", fmt(shaNs), perSec(shaNs));
        for (int iter : new int[] {1_000, 10_000, 100_000, 600_000}) {
            int warm = iter <= 1_000 ? 500 : iter <= 10_000 ? 50 : 3;
            double ns = medianNanos(() -> pbkdf2("apple", salt, iter), warm, 21, 1);
            System.out.printf("%-18s %10s %12s%n", "PBKDF2 x" + String.format("%,d", iter), fmt(ns), perSec(ns));
        }

        System.out.println();
        System.out.println("## (5) 인코딩 · 암호화 · 해시");
        String b64 = Base64.getEncoder().encodeToString("apple".getBytes());
        System.out.println("Base64 → " + b64 + " → 디코딩(열쇠 없이) → "
                + new String(Base64.getDecoder().decode(b64), StandardCharsets.UTF_8));
        SecretKey key = KeyGenerator.getInstance("AES").generateKey();
        byte[] iv = new byte[12];
        rnd.nextBytes(iv);
        Cipher enc = Cipher.getInstance("AES/GCM/NoPadding");
        enc.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, iv));
        byte[] ct = enc.doFinal("apple".getBytes());
        Cipher dec = Cipher.getInstance("AES/GCM/NoPadding");
        dec.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
        System.out.println("AES → " + Base64.getEncoder().encodeToString(ct) + " → 열쇠로 복호화 → "
                + new String(dec.doFinal(ct), StandardCharsets.UTF_8));
        SecretKey other = KeyGenerator.getInstance("AES").generateKey();
        Cipher wrong = Cipher.getInstance("AES/GCM/NoPadding");
        wrong.init(Cipher.DECRYPT_MODE, other, new GCMParameterSpec(128, iv));
        try {
            wrong.doFinal(ct);
        } catch (Exception e) {
            System.out.println("AES 다른 열쇠로 복호화 → " + e.getClass().getSimpleName());
        }
        System.out.println(
                "SHA-256 → " + hex.formatHex(sha256("apple".getBytes())).substring(0, 24) + "… → 되돌리는 함수가 없다");
    }

    static byte[] sha256(byte[] in) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(in);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static byte[] pbkdf2(String pw, byte[] salt, int iter) {
        try {
            PBEKeySpec spec = new PBEKeySpec(pw.toCharArray(), salt, iter, 256);
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(spec)
                    .getEncoded();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static byte[] concat(byte[] a, byte[] b) {
        byte[] out = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    static volatile Object sink;

    /** 예열 warmup번 → 측정 runs번(한 번에 batch번 돌려 1회 평균) → 중앙값(ns). */
    static double medianNanos(Supplier<byte[]> f, int warmup, int runs, int batch) {
        for (int i = 0; i < warmup; i++) sink = f.get();
        double[] t = new double[runs];
        for (int i = 0; i < runs; i++) {
            long s = System.nanoTime();
            for (int j = 0; j < batch; j++) sink = f.get();
            t[i] = (System.nanoTime() - s) / (double) batch;
        }
        Arrays.sort(t);
        return t[runs / 2];
    }

    static String fmt(double ns) {
        if (ns < 1_000_000) return String.format("%.1fµs", ns / 1000);
        return String.format("%.1fms", ns / 1_000_000);
    }

    static String perSec(double ns) {
        return String.format("%,d", (long) (1_000_000_000 / ns));
    }

    // ───────────────────────── 4절 ─────────────────────────

    record User(String name, String password) {}

    record SafeUser(String name, String password) {
        @Override
        public String toString() {
            return "SafeUser[name=" + name + ", password=***]";
        }
    }

    static void section4() {
        System.out.println("## (1) record의 toString");
        User u = new User("alice", "apple123");
        System.out.println("log.info(\"가입 {}\", user) → 가입 " + u);
        System.out.println("log.info(\"가입 {}\", safe) → 가입 " + new SafeUser("alice", "apple123"));

        System.out.println();
        System.out.println("## (2) 예외 메시지에 들어가는 입력값");
        String header = "Bearer hunter2-token";
        try {
            Integer.parseInt(header.substring("Bearer ".length()));
        } catch (NumberFormatException e) {
            System.out.println(e);
        }
        try {
            checkPin("4321-secret");
        } catch (IllegalArgumentException e) {
            System.out.println(e);
        }
    }

    static void checkPin(String pin) {
        if (!pin.matches("\\d{4}")) {
            throw new IllegalArgumentException("PIN 형식이 아님: " + pin);
        }
    }
}
