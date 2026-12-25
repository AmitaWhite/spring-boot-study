package com.example.demo.notes.jwt;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

/**
 * 시나리오를 골라 실험을 돌린다. 서버가 필요한 것만 127.0.0.1:18320 에 띄운다.
 *   see     토큰의 가운데 조각을 Base64 로 풀면                       (2절)
 *   sign    고친 토큰 · alg none · 다른 키 · 짧은 키                   (3절)
 *   exp     만료 경계 · nbf · 허용 시간                                (4절)
 *   logout  로그아웃 뒤 · 권한을 내린 뒤 · 막을 목록                   (5절)
 *   where   Authorization 헤더와 쿠키, 쿠키일 때의 CSRF                (6절)
 *   serve   서버만 띄우고 토큰을 찍은 뒤 기다린다 (curl 용, runbook ⑥)
 */
public final class JwtLab {

    static final String BASE = "http://127.0.0.1:18320";
    static final HttpClient client = HttpClient.newHttpClient();

    public static void main(String[] args) throws Exception {
        String scenario = "see";
        for (String a : args) if (a.startsWith("--jwt.scenario=")) scenario = a.substring(15);
        System.out.println("# 실행 "
                + LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
                + " · scenario=" + scenario);
        switch (scenario) {
            case "see" -> see();
            case "sign" -> sign();
            case "exp" -> exp();
            case "logout" -> logout();
            case "where" -> where();
            case "serve" -> serve(args);
            default -> throw new IllegalArgumentException(scenario);
        }
    }

    // ---- 1절 ---------------------------------------------------------------
    static void see() {
        NimbusJwtEncoder enc = new NimbusJwtEncoder(new ImmutableSecret<>(JwtApp.SECRET));
        Instant iat = Instant.parse("2026-12-25T00:00:00Z"); // 출력이 매번 같도록 시각을 고정
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .subject("kim")
                .claim("role", "USER")
                .claim("email", "kim@example.com")
                .issuedAt(iat)
                .expiresAt(iat.plusSeconds(900))
                .id("a1b2c3")
                .build();
        String t = enc.encode(JwtEncoderParameters.from(
                        JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
        System.out.println("## (1) 발급한 토큰 (" + t.length() + "자, 76자씩 끊어 찍음)");
        for (int i = 0; i < t.length(); i += 76) System.out.println(t.substring(i, Math.min(t.length(), i + 76)));
        String[] p = t.split("\\.");
        System.out.println(
                "## (2) 점(.)으로 나눈 세 조각의 길이: " + p[0].length() + " · " + p[1].length() + " · " + p[2].length());
        System.out.println("## (3) 키 없이 Base64URL 로 풀면");
        System.out.println("header : " + b64(p[0]));
        String pl = b64(p[1]);
        System.out.println("payload: " + pl.substring(0, 60));
        System.out.println("         " + pl.substring(60));
        System.out.println("서명   : " + Base64.getUrlDecoder().decode(p[2]).length + "바이트 (글자가 아니라 HMAC-SHA256 값)");
    }

    // ---- 2절 ---------------------------------------------------------------
    static void sign() throws Exception {
        NimbusJwtEncoder enc = new NimbusJwtEncoder(new ImmutableSecret<>(JwtApp.SECRET));
        NimbusJwtDecoder dec = JwtApp.decoder(JwtApp.SECRET);
        String ok = JwtApp.issue(enc, "kim", "USER", Instant.now());
        String[] p = ok.split("\\.");
        String payload = b64(p[1]);
        String forged = p[0] + "." + enc64(payload.replace("\"USER\"", "\"ADMIN\"")) + "." + p[2];
        String none = enc64("{\"alg\":\"none\"}") + "." + enc64(payload.replace("\"USER\"", "\"ADMIN\"")) + ".";
        byte[] other = "another-secret-0123456789abcdefghij".getBytes(StandardCharsets.UTF_8);
        String otherKey =
                JwtApp.issue(new NimbusJwtEncoder(new ImmutableSecret<>(other)), "kim", "ADMIN", Instant.now());
        System.out.println("## (1) 디코더를 직접 부르면");
        tryDecode(dec, "원래 토큰", ok);
        wrap("고친 payload: " + b64(forged.split("\\.")[1]));
        tryDecode(dec, "role 고침", forged);
        tryDecode(dec, "alg none", none);
        tryDecode(dec, "다른 키", otherKey);
        // alg none 을 막은 것이 macAlgorithm 설정인지 가려 본다: HS512 만 받는 디코더, HS384 로 서명한 토큰
        NimbusJwtDecoder hs512 = NimbusJwtDecoder.withSecretKey(
                        new javax.crypto.spec.SecretKeySpec(JwtApp.SECRET, "HmacSHA512"))
                .macAlgorithm(MacAlgorithm.HS512)
                .build();
        tryDecode(hs512, "alg none (HS512 디코더)", none);
        byte[] k48 =
                (new String(JwtApp.SECRET, StandardCharsets.UTF_8) + "-0123456789abc").getBytes(StandardCharsets.UTF_8);
        JwtClaimsSet c384 = JwtClaimsSet.builder()
                .subject("kim")
                .claim("role", "USER")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(900))
                .build();
        String hs384 = new NimbusJwtEncoder(new ImmutableSecret<>(k48))
                .encode(JwtEncoderParameters.from(
                        JwsHeader.with(MacAlgorithm.HS384).build(), c384))
                .getTokenValue();
        tryDecode(JwtApp.decoder(k48), "HS384 토큰 (HS256 디코더)", hs384);

        System.out.println("## (2) 서버에 보내면 (GET /api/me, Authorization: Bearer)");
        try (ConfigurableApplicationContext ctx = start()) {
            for (String[] c :
                    new String[][] {{"원래 토큰", ok}, {"role 고침", forged}, {"alg none", none}, {"다른 키", otherKey}}) {
                HttpResponse<String> r = get("/api/me", "Authorization", "Bearer " + c[1]);
                System.out.println(c[0] + " -> " + r.statusCode() + " " + r.body());
                r.headers().firstValue("WWW-Authenticate").ifPresent(h -> wrap("  WWW-Authenticate: " + h));
            }
        }

        System.out.println("## (3) 키가 짧으면 (HS256 은 256비트 = 32바이트 이상)");
        for (int n : new int[] {16, 31, 32}) {
            byte[] k = new byte[n];
            for (int i = 0; i < n; i++) k[i] = (byte) ('a' + i % 26);
            String r, mine = null;
            try {
                mine = JwtApp.issue(new NimbusJwtEncoder(new ImmutableSecret<>(k)), "kim", "USER", Instant.now());
                r = "발급 성공";
            } catch (Exception e) {
                r = e.getClass().getSimpleName() + ": " + msg(e);
            }
            wrap(n + "바이트 키로 발급 -> " + r);
            // 발급이 됐으면 그 토큰을, 안 됐으면 34바이트 키로 만든 원래 토큰을 같은 짧은 키로 검증한다
            try {
                JwtApp.decoder(k).decode(mine != null ? mine : ok);
                r = "통과";
            } catch (Exception e) {
                r = e.getClass().getSimpleName() + ": " + msg(e);
            }
            wrap(n + "바이트 키로 검증 -> " + r);
        }

        System.out.println("## (4) 검증 키가 16바이트인 서버에 보내면 (jwt.short=true)");
        try (ConfigurableApplicationContext ctx = start("--jwt.short=true")) {
            System.out.println("서버 시작 -> 예외 없이 떴다");
            show("원래 토큰 GET /api/me", get("/api/me", "Authorization", "Bearer " + ok));
        }
    }

    // ---- 3절 ---------------------------------------------------------------
    static void exp() {
        NimbusJwtEncoder enc = new NimbusJwtEncoder(new ImmutableSecret<>(JwtApp.SECRET));
        NimbusJwtDecoder dec = JwtApp.decoder(JwtApp.SECRET); // 기본 검증기(JwtValidators.createDefault)
        System.out.println("## (1) exp = 지금 + d초 인 토큰을 기본 디코더로");
        for (int d : new int[] {5, -1, -30, -55, -65, -90, -3600}) {
            Instant now = Instant.now();
            tryDecode(dec, "exp " + sign(d) + "s", token(enc, now.plusSeconds(d - 900), now.plusSeconds(d), null));
        }
        System.out.println("## (2) nbf = 지금 + d초 (발급 서버의 시계가 d초 앞섰다)");
        for (int d : new int[] {30, 55, 65, 120}) {
            Instant now = Instant.now();
            tryDecode(
                    dec,
                    "nbf " + sign(d) + "s",
                    token(enc, now.plusSeconds(d), now.plusSeconds(900 + d), now.plusSeconds(d)));
        }
        System.out.println("## (3) iat = 지금 + 1시간 (nbf 없음) — iat 는 보나");
        Instant now = Instant.now();
        tryDecode(dec, "iat +3600s", token(enc, now.plusSeconds(3600), now.plusSeconds(4500), null));
        System.out.println("## (4) 허용 시간을 0 으로 (new JwtTimestampValidator(Duration.ZERO))");
        NimbusJwtDecoder strict = JwtApp.decoder(JwtApp.SECRET);
        strict.setJwtValidator(new DelegatingOAuth2TokenValidator<Jwt>(new JwtTimestampValidator(Duration.ZERO)));
        for (int d : new int[] {2, -1}) {
            Instant n = Instant.now();
            tryDecode(strict, "exp " + sign(d) + "s", token(enc, n.minusSeconds(900), n.plusSeconds(d), null));
        }
        System.out.println("## (5) 시계를 고정하고 경계를 1초씩 (exp = T, 검증 시계 = T + s초)");
        Instant t0 = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        String fixedTok = token(enc, t0.minusSeconds(900), t0, null);
        for (int sec : new int[] {59, 60, 61}) {
            NimbusJwtDecoder fixed = JwtApp.decoder(JwtApp.SECRET);
            JwtTimestampValidator v = new JwtTimestampValidator();
            v.setClock(java.time.Clock.fixed(t0.plusSeconds(sec), java.time.ZoneOffset.UTC));
            fixed.setJwtValidator(v);
            tryDecode(fixed, "T+" + sec + "s", fixedTok);
        }
    }

    // ---- 4절 ---------------------------------------------------------------
    static void logout() throws Exception {
        try (ConfigurableApplicationContext ctx = start()) {
            System.out.println("## (1) 로그아웃 API 뒤에 같은 토큰으로 (jwt.deny=false)");
            String t = post("/api/login?user=kim").body();
            show("GET  /api/me     ", get("/api/me", "Authorization", "Bearer " + t));
            show("POST /api/logout ", post("/api/logout", "Authorization", "Bearer " + t));
            show("GET  /api/me     ", get("/api/me", "Authorization", "Bearer " + t));

            System.out.println("## (2) 권한을 내린 뒤 옛 토큰으로");
            JwtApp.ROLES.put("lee", "ADMIN");
            String a = post("/api/login?user=lee").body();
            wrap("lee 토큰 payload: " + b64(a.split("\\.")[1]));
            show("GET  /api/admin  ", get("/api/admin", "Authorization", "Bearer " + a));
            show("POST /api/demote ", post("/api/demote?user=lee", "Authorization", "Bearer " + a));
            System.out.println("저장소의 lee 권한: " + JwtApp.ROLES.get("lee"));
            show("GET  /api/admin  ", get("/api/admin", "Authorization", "Bearer " + a));
            String a2 = post("/api/login?user=lee").body();
            show("새 토큰 /api/admin", get("/api/admin", "Authorization", "Bearer " + a2));
        }
        JwtApp.DENY.clear();
        System.out.println("## (3) 막을 목록(jti)을 켜면 (jwt.deny=true)");
        try (ConfigurableApplicationContext ctx = start("--jwt.deny=true")) {
            String t = post("/api/login?user=kim").body();
            show("GET  /api/me     ", get("/api/me", "Authorization", "Bearer " + t));
            show("POST /api/logout ", post("/api/logout", "Authorization", "Bearer " + t));
            show("GET  /api/me     ", get("/api/me", "Authorization", "Bearer " + t));
            String t2 = post("/api/login?user=kim").body();
            show("새 토큰 /api/me  ", get("/api/me", "Authorization", "Bearer " + t2));
            System.out.println("막을 목록 크기: " + JwtApp.DENY.size() + " (서버 메모리 — 서버가 둘이면 따로 논다)");
        }
    }

    // ---- 5절 ---------------------------------------------------------------
    static void where() throws Exception {
        System.out.println("## (1) 기본 설정 — 토큰을 어디서 읽나");
        try (ConfigurableApplicationContext ctx = start()) {
            String t = post("/api/login?user=kim").body();
            show("헤더 GET  /api/me      ", get("/api/me", "Authorization", "Bearer " + t));
            show("쿠키 GET  /api/me      ", get("/api/me", "Cookie", "AT=" + t));
            show("헤더 POST /api/transfer", post("/api/transfer", "Authorization", "Bearer " + t));
        }
        System.out.println("## (2) 쿠키에서 읽도록 바꾸면 (jwt.cookie=true, bearerTokenResolver)");
        try (ConfigurableApplicationContext ctx = start("--jwt.cookie=true")) {
            String t = post("/api/login?user=kim").body();
            show("쿠키 GET  /api/me      ", get("/api/me", "Cookie", "AT=" + t));
            show("헤더 GET  /api/me      ", get("/api/me", "Authorization", "Bearer " + t));
            show("쿠키 POST /api/transfer", post("/api/transfer", "Cookie", "AT=" + t));
            System.out.println("  (위 POST 는 CSRF 토큰 없이 보냈다)");
        }
    }

    // ---- runbook: curl 로 직접 보내 보기 -----------------------------------
    /** 쿠키 모드 서버를 띄우고 토큰을 찍은 뒤 --jwt.wait 초(기본 60) 동안 기다린다. */
    static void serve(String[] args) throws Exception {
        int wait = 60;
        java.util.List<String> extra = new java.util.ArrayList<>();
        for (String a : args) {
            if (a.startsWith("--jwt.wait=")) wait = Integer.parseInt(a.substring(11));
            else if (a.startsWith("--jwt.") && !a.startsWith("--jwt.scenario=")) extra.add(a);
        }
        try (ConfigurableApplicationContext ctx = start(extra.toArray(String[]::new))) {
            String t = post("/api/login?user=kim").body();
            System.out.println("서버 " + BASE + " " + extra + " · " + wait + "초 뒤 내린다");
            System.out.println("TOKEN=" + t);
            System.out.flush();
            Thread.sleep(wait * 1000L);
        }
    }

    // ---- 도우미 ------------------------------------------------------------
    static String token(NimbusJwtEncoder enc, Instant iat, Instant exp, Instant nbf) {
        JwtClaimsSet.Builder b = JwtClaimsSet.builder()
                .subject("kim")
                .claim("role", "USER")
                .issuedAt(iat)
                .expiresAt(exp);
        if (nbf != null) b.notBefore(nbf);
        return enc.encode(JwtEncoderParameters.from(
                        JwsHeader.with(MacAlgorithm.HS256).build(), b.build()))
                .getTokenValue();
    }

    static void tryDecode(NimbusJwtDecoder dec, String label, String token) {
        try {
            Jwt j = dec.decode(token);
            System.out.println(label + " -> 통과 role=" + j.getClaimAsString("role"));
        } catch (Exception e) {
            System.out.println(label + " -> " + e.getClass().getSimpleName());
            wrap("  " + msg(e));
        }
    }

    static String msg(Throwable e) {
        String m = String.valueOf(e.getMessage());
        return m.length() > 200 ? m.substring(0, 200) + "…" : m;
    }

    /** 80열을 넘지 않게 화면 폭 76칸씩 끊어 찍는다(한글은 2칸). 이어지는 줄은 네 칸 들여 쓴다. */
    static void wrap(String s) {
        StringBuilder line = new StringBuilder();
        int w = 0, limit = 76;
        for (char ch : s.toCharArray()) {
            int cw = ch >= 0x1100 ? 2 : 1;
            if (w + cw > limit) {
                System.out.println(line);
                line.setLength(0);
                line.append("    ");
                w = 4;
            }
            line.append(ch);
            w += cw;
        }
        System.out.println(line);
    }

    static String sign(int d) {
        return d > 0 ? "+" + d : String.valueOf(d);
    }

    static String b64(String s) {
        return new String(Base64.getUrlDecoder().decode(s), StandardCharsets.UTF_8);
    }

    static String enc64(String s) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(s.getBytes(StandardCharsets.UTF_8));
    }

    static ConfigurableApplicationContext start(String... extra) {
        String[] args = new String[extra.length + 3];
        args[0] = "--server.port=18320";
        args[1] = "--server.address=127.0.0.1";
        args[2] = "--spring.main.banner-mode=off";
        System.arraycopy(extra, 0, args, 3, extra.length);
        return new SpringApplicationBuilder(JwtApp.class)
                .logStartupInfo(false)
                .properties("logging.level.root=WARN")
                .run(args);
    }

    static void show(String label, HttpResponse<String> r) {
        String body = r.body().length() > 50 ? r.body().substring(0, 50) + "…" : r.body();
        System.out.println(label + " -> " + r.statusCode() + " " + body);
        r.headers().firstValue("WWW-Authenticate").ifPresent(h -> wrap("  WWW-Authenticate: " + h));
    }

    static HttpResponse<String> get(String path, String... h) throws Exception {
        return send(HttpRequest.newBuilder(URI.create(BASE + path)).GET(), h);
    }

    static HttpResponse<String> post(String path, String... h) throws Exception {
        return send(HttpRequest.newBuilder(URI.create(BASE + path)).POST(HttpRequest.BodyPublishers.noBody()), h);
    }

    static HttpResponse<String> send(HttpRequest.Builder b, String... h) throws Exception {
        for (int i = 0; i + 1 < h.length; i += 2) b.header(h[i], h[i + 1]);
        return client.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }
}
