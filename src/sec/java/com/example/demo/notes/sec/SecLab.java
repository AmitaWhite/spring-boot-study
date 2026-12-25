package com.example.demo.notes.sec;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * 시나리오를 골라 실험 앱을 127.0.0.1:8096 에 띄우고, HTTP 요청을 보내 결과를 찍는다.
 *   chain   의존성만 넣었을 때 — 필터 목록, 401 · 302, 보안 헤더          (2절)
 *   deny    401 과 403                                                      (3절)
 *   csrf    로그인했는데 POST 가 403                                        (4절)
 *   filter  내 필터가 몇 번, 어디서 도나                                    (5절)
 *   thread  다른 스레드에서 본 "지금 사용자"                                (6절)
 *   inherit MODE_INHERITABLETHREADLOCAL + 스레드 풀                         (6절)
 *   hash    bcrypt 비용과 HTTP Basic                                        (7절)
 */
public final class SecLab {

    static String PORT = "8096";
    static String BASE = "http://127.0.0.1:8096";
    static final List<String> EXTRA = new ArrayList<>();
    static HttpClient client = HttpClient.newHttpClient(); // 리다이렉트는 따라가지 않는다(기본 NEVER)

    public static void main(String[] args) throws Exception {
        String scenario = arg(args, "--sec.scenario=", "chain");
        PORT = arg(args, "--sec.port=", "8096"); // 여럿이 동시에 돌릴 때
        BASE = "http://127.0.0.1:" + PORT;
        // 그 밖의 --sec.이름=값 은 앱 설정으로 넘긴다 (예: --sec.error=open, --sec.bcrypt=4)
        for (String a : args) {
            if (a.startsWith("--sec.") && !a.matches("--sec\\.(scenario|port|of|rounds)=.*")) EXTRA.add(a.substring(2));
        }
        if (scenario.equals("inherit")) {
            // 보안 클래스가 올라오기 전에 정해야 한다
            System.setProperty("spring.security.strategy", "MODE_INHERITABLETHREADLOCAL");
        }
        switch (scenario) {
            case "chain" -> chain();
            case "deny" -> deny();
            case "csrf" -> csrf();
            case "filter" -> filter();
            case "thread" -> thread();
            case "inherit" -> inherit();
            case "hash" -> hash(arg(args, "--sec.rounds=", "3"));
            case "trace" -> trace(arg(args, "--sec.of=", "deny"));
            case "filter1" -> filter1();
            case "serve" -> serve(arg(args, "--sec.of=", "deny"));
            default ->
                System.out.println("chain | deny | csrf | filter | filter1 | thread | inherit | hash | trace | serve");
        }
        System.exit(0);
    }

    // ---- 2절 -----------------------------------------------------------------------

    static void chain() throws Exception {
        System.out.println("---- 사용자 설정 없이 띄우면 (로그) ----");
        try (var ctx = start("chain")) {
            show("GET /hello (user:pw)", get("/hello", "user"));
        }
        System.out.println("---- spring.security.user.name=user · password=pw ----");
        try (var ctx = start("chain", "spring.security.user.name=user", "spring.security.user.password=pw")) {
            FilterChainProxy proxy = ctx.getBean(FilterChainProxy.class);
            for (SecurityFilterChain c : proxy.getFilterChains()) {
                System.out.printf("보안 필터 체인 — 필터 %d개%n", c.getFilters().size());
                int i = 1;
                for (var f : c.getFilters())
                    System.out.printf("  %2d %s%n", i++, f.getClass().getSimpleName());
            }
            System.out.println();
            show("GET /hello (로그인 없이)", get("/hello", null));
            show(
                    "GET /hello (로그인 없이, 브라우저처럼 Accept: text/html)",
                    send(req("/hello", null).header("Accept", "text/html").GET()));
            show("GET /public (로그인 없이)", get("/public", null));
            show("GET /hello (user:pw)", get("/hello", "user"));
            show("GET /cached (user:pw) — 컨트롤러가 Cache-Control: max-age=60", get("/cached", "user"));
            System.out.println("로그인 없이 GET /hello — Accept 헤더만 바꿔서");
            String[][] accepts = {
                {"(없음)", null},
                {"*/*", "*/*"},
                {"application/json", "application/json"},
                {"text/html", "text/html"},
                {"text/plain", "text/plain"},
                {"application/pdf", "application/pdf"},
                {"text/html,*/*;q=0.8", "text/html,*/*;q=0.8"}
            };
            for (String[] a : accepts) {
                var b = req("/hello", null);
                if (a[1] != null) b.header("Accept", a[1]);
                var r = send(b.GET());
                System.out.printf(
                        "  Accept %-22s → %d%s%n",
                        a[0],
                        r.statusCode(),
                        r.headers()
                                .firstValue("location")
                                .map(l -> " " + l.replace(BASE, ""))
                                .orElse(""));
            }
            var xhr = send(req("/hello", null)
                    .header("X-Requested-With", "XMLHttpRequest")
                    .GET());
            System.out.printf(
                    "  X-Requested-With: XMLHttpRequest → %d (www-authenticate %s)%n%n",
                    xhr.statusCode(),
                    xhr.headers().firstValue("www-authenticate").isPresent() ? "있음" : "없음");
        }
    }

    // ---- 3절 -----------------------------------------------------------------------

    static void deny() throws Exception {
        try (var ctx = start("deny")) {
            show("GET /admin (로그인 없이)", get("/admin", null));
            show("GET /admin (user — ROLE_USER)", get("/admin", "user"));
            show("GET /admin (admin — ROLE_ADMIN)", get("/admin", "admin"));
            show(
                    "GET /admin (user, 비밀번호 틀림)",
                    send(req("/admin", null)
                            .header("Authorization", basic("user", "wrong"))
                            .GET()));
            show("GET /public (로그인 없이)", get("/public", null));
            show("GET /admin/users (user — ROLE_USER)", get("/admin/users", "user"));
            show(
                    "GET /public (user, 비밀번호 틀림)",
                    send(req("/public", null)
                            .header("Authorization", basic("user", "wrong"))
                            .GET()));
            show("GET //hello (user:pw) — 슬래시 두 개", get("//hello", "user"));
            show("GET /hello;x=1 (user:pw) — 세미콜론", get("/hello;x=1", "user"));
        }
        try (var ctx = start("deny", "sec.stateless=on")) {
            show("GET /admin (로그인 없이, 세션 STATELESS)", get("/admin", null));
        }
    }

    // ---- 4절 -----------------------------------------------------------------------

    static void csrf() throws Exception {
        try (var ctx = start("csrf")) {
            show(
                    "POST /orders (user:pw, CSRF 켬)",
                    send(req("/orders", "user").POST(HttpRequest.BodyPublishers.noBody())));
            HttpClient withCookies =
                    HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
            HttpResponse<String> t =
                    withCookies.send(req("/csrf", "user").GET().build(), HttpResponse.BodyHandlers.ofString());
            show("GET /csrf (user:pw, 쿠키 저장)", t);
            String[] kv = t.body().split("=", 2);
            show(
                    "POST /orders (user:pw + 쿠키 + " + kv[0] + ")",
                    withCookies.send(
                            req("/orders", "user")
                                    .header(kv[0], kv[1])
                                    .POST(HttpRequest.BodyPublishers.noBody())
                                    .build(),
                            HttpResponse.BodyHandlers.ofString()));
            show(
                    "POST /orders (user:pw + " + kv[0] + ", 쿠키 없이)",
                    send(req("/orders", "user").header(kv[0], kv[1]).POST(HttpRequest.BodyPublishers.noBody())));
        }
        try (var ctx = start("csrf", "sec.error=open")) {
            show(
                    "POST /orders (user:pw, CSRF 켬, /error 는 누구나)",
                    send(req("/orders", "user").POST(HttpRequest.BodyPublishers.noBody())));
        }
        try (var ctx = start("csrf", "sec.error=dispatch")) {
            show(
                    "POST /orders (user:pw, CSRF 켬, 오류 디스패치만 누구나)",
                    send(req("/orders", "user").POST(HttpRequest.BodyPublishers.noBody())));
            show("GET /error (로그인 없이, 오류 디스패치만 누구나)", get("/error", null));
        }
        try (var ctx = start("csrf", "sec.error=open")) {
            show("GET /error (로그인 없이, /error 는 누구나)", get("/error", null));
        }
        try (var ctx = start("form")) {
            HttpClient browser =
                    HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
            System.out.println("폼 로그인(세션 쿠키) + CSRF 켬, /error 는 막힌 채로");
            show("POST /login (user/pw + 로그인 화면의 _csrf)", formLogin(browser));
            show(
                    "GET /hello (세션 쿠키)",
                    browser.send(req("/hello", null).GET().build(), HttpResponse.BodyHandlers.ofString()));
            show(
                    "POST /orders (세션 쿠키, CSRF 토큰 없이)",
                    browser.send(
                            req("/orders", null)
                                    .POST(HttpRequest.BodyPublishers.noBody())
                                    .build(),
                            HttpResponse.BodyHandlers.ofString()));
        }
        try (var ctx = start("csrf", "sec.csrf=off")) {
            show(
                    "POST /orders (user:pw, CSRF 끔)",
                    send(req("/orders", "user").POST(HttpRequest.BodyPublishers.noBody())));
        }
    }

    // ---- 5절 -----------------------------------------------------------------------

    static void filter() throws Exception {
        try (var ctx = start("filter")) {
            for (String[] c : new String[][] {{"/hello", "user"}, {"/hello", null}}) {
                Chains.Trace.LOG.setLength(0);
                var r = get(c[0], c[1]);
                System.out.printf(
                        "GET %s (%s) → %d%n  필터가 불린 순서(그때 보인 사용자): %s%n%n",
                        c[0],
                        c[1] == null ? "로그인 없이" : c[1] + ":pw",
                        r.statusCode(),
                        Chains.Trace.LOG.toString().trim());
            }
        }
        filterFirst();
    }

    /** 5절 직접 해 보기 — 필터 하나(Chains.FilterExercise)만 넣은 앱. */
    static void filter1() throws Exception {
        try (var ctx = start("filter1")) {
            for (String[] c : new String[][] {{"/hello", "user"}, {"/hello", null}}) {
                Chains.Trace.LOG.setLength(0);
                var r = get(c[0], c[1]);
                System.out.printf(
                        "GET %s (%s) → %d%n  필터가 불린 순서(그때 보인 사용자): %s%n%n",
                        c[0],
                        c[1] == null ? "로그인 없이" : c[1] + ":pw",
                        r.statusCode(),
                        Chains.Trace.LOG.toString().trim());
            }
        }
    }

    /** 앱을 띄운 채로 둔다 — curl로 직접 두드려 볼 때. Ctrl+C로 끈다. */
    static void serve(String of) throws Exception {
        var ctx = of.equals("chain")
                ? start("chain", "spring.security.user.name=user", "spring.security.user.password=pw")
                : start(of);
        System.out.println(of + " 설정으로 " + BASE + " 에 떠 있다. 사용자 user/pw" + (of.equals("chain") ? "" : " · admin/pw")
                + ". Ctrl+C로 끈다.");
        Thread.currentThread().join();
    }

    static void filterFirst() throws Exception {
        try (var ctx = start("filter", "sec.outside=first")) {
            Chains.Trace.LOG.setLength(0);
            var r = get("/hello", null);
            System.out.printf(
                    "outside 를 보안 체인 앞에(sec.outside=first) · GET /hello (로그인 없이) → %d%n  필터가 불린 순서: %s%n%n",
                    r.statusCode(), Chains.Trace.LOG.toString().trim());
        }
    }

    // ---- 6절 -----------------------------------------------------------------------

    static void thread() throws Exception {
        try (var ctx = start("thread")) {
            show(
                    "GET /me/async?mode=common (user) — CompletableFuture.supplyAsync",
                    get("/me/async?mode=common", "user"));
            show("GET /me/async?mode=pool (admin) — 직접 만든 풀", get("/me/async?mode=pool", "admin"));
            show("GET /me/async?mode=wrapped (admin) — 감싼 실행기", get("/me/async?mode=wrapped", "admin"));
            show("GET /me/async?mode=wrapped (user)", get("/me/async?mode=wrapped", "user"));
        }
    }

    static void inherit() throws Exception {
        try (var ctx = start("inherit")) {
            System.out.println("전략: "
                    + org.springframework.security.core.context.SecurityContextHolder.getContextHolderStrategy()
                            .getClass()
                            .getSimpleName());
            System.out.println();
            show("GET /me/async?mode=pool (admin) — 풀 스레드가 이때 만들어진다", get("/me/async?mode=pool", "admin"));
            show("GET /me/async?mode=pool (user)", get("/me/async?mode=pool", "user"));
            show("GET /me/async?mode=pool (로그인 없이 → 401이어야)", get("/me/async?mode=pool", null));
            show("GET /me/async?mode=common (admin) — 공용 풀(supplyAsync)", get("/me/async?mode=common", "admin"));
            show("GET /me/async?mode=common (user)", get("/me/async?mode=common", "user"));
        }
    }

    /** 보안 로그를 TRACE 로 켜고 요청 하나 — 어느 필터를 몇 번째로 지났나. */
    static void trace(String of) throws Exception {
        try (var ctx = start(of.equals("wrong") ? "deny" : of, "logging.level.org.springframework.security=TRACE")) {
            if (of.equals("wrong")) {
                System.out.println("---- GET /admin (user, 비밀번호 틀림) ----");
                show(
                        "GET /admin (user, 비밀번호 틀림)",
                        send(req("/admin", null)
                                .header("Authorization", basic("user", "wrong"))
                                .GET()));
            } else if (of.equals("csrf")) {
                System.out.println("---- POST /orders (user:pw, CSRF 토큰 없이) ----");
                show("POST /orders (user:pw)", send(req("/orders", "user").POST(HttpRequest.BodyPublishers.noBody())));
            } else {
                System.out.println("---- GET /admin (user) ----");
                show("GET /admin (user)", get("/admin", "user"));
            }
        }
    }

    // ---- 7절 -----------------------------------------------------------------------

    static void hash(String roundsArg) throws Exception {
        int rounds = Integer.parseInt(roundsArg);
        System.out.println("bcrypt 한 번 대조(matches)에 걸린 시간 — 비용마다 예열 5번 뒤 20번의 중앙값");
        for (int cost : new int[] {4, 8, 10, 12}) {
            BCryptPasswordEncoder enc = new BCryptPasswordEncoder(cost);
            String h = enc.encode("pw");
            for (int i = 0; i < 5; i++) enc.matches("pw", h);
            List<Double> ms = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                long t = System.nanoTime();
                enc.matches("pw", h);
                ms.add((System.nanoTime() - t) / 1e6);
            }
            Collections.sort(ms);
            System.out.printf("  비용 %2d: %7.2f ms   (해시 앞부분 %s)%n", cost, ms.get(10), h.substring(0, 7));
        }
        System.out.println();
        System.out.println("HTTP 없이 bcrypt(비용 10) matches 만 — 스레드 수별 5초 동안");
        BCryptPasswordEncoder enc10 = new BCryptPasswordEncoder(10);
        String h10 = enc10.encode("pw");
        for (int threads : new int[] {1, 2, 4, 8, 16}) {
            var pool = java.util.concurrent.Executors.newFixedThreadPool(threads);
            var done = new java.util.concurrent.atomic.AtomicInteger();
            long end = System.nanoTime() + 5_000_000_000L;
            for (int i = 0; i < threads; i++)
                pool.submit(() -> {
                    while (System.nanoTime() < end) {
                        enc10.matches("pw", h10);
                        done.incrementAndGet();
                    }
                });
            pool.shutdown();
            pool.awaitTermination(1, java.util.concurrent.TimeUnit.MINUTES);
            System.out.printf(
                    "  스레드 %2d: 초당 %5.1f번 (한 번 %.1f ms)%n", threads, done.get() / 5.0, threads * 5000.0 / done.get());
        }
        System.out.println();
        try (var ctx = start("form", "sec.bcrypt=10")) {
            HttpClient browser =
                    HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
            int before = Chains.CountingEncoder.MATCHES.get();
            var login = formLogin(browser);
            int mLogin = Chains.CountingEncoder.MATCHES.get() - before;
            for (int i = 0; i < 20; i++)
                browser.send(req("/hello", null).GET().build(), HttpResponse.BodyHandlers.ofString());
            before = Chains.CountingEncoder.MATCHES.get();
            long t = System.nanoTime();
            HttpResponse<String> last = null;
            for (int i = 0; i < 50; i++)
                last = browser.send(req("/hello", null).GET().build(), HttpResponse.BodyHandlers.ofString());
            System.out.printf(
                    "폼 로그인(비용 10): POST /login → %d (대조 %d번) · 그 뒤 세션 쿠키로 GET /hello 50번 → %d, 평균 %.2f ms (대조 %d번)%n%n",
                    login.statusCode(),
                    mLogin,
                    last.statusCode(),
                    (System.nanoTime() - t) / 1e6 / 50,
                    Chains.CountingEncoder.MATCHES.get() - before);
        }
        for (int cost : new int[] {10, 4}) {
            try (var ctx = start("hash", "sec.bcrypt=" + cost)) {
                for (int i = 0; i < 20; i++) get("/hello", "user"); // 예열
                for (int r = 1; r <= rounds; r++) {
                    int before = Chains.CountingEncoder.MATCHES.get();
                    long t = System.nanoTime();
                    for (int i = 0; i < 50; i++) get("/hello", "user");
                    double plain = (System.nanoTime() - t) / 1e6 / 50;
                    int m1 = Chains.CountingEncoder.MATCHES.get() - before;
                    System.out.printf("비용 %2d · 라운드 %d: Basic 50번 평균 %6.2f ms (대조 %d번)%n", cost, r, plain, m1);
                }
                if (cost == 10) {
                    for (String[] who : new String[][] {{"nobody", "pw"}, {"user", "wrong"}}) {
                        int before = Chains.CountingEncoder.MATCHES.get();
                        var last = send(req("/hello", null)
                                .header("Authorization", basic(who[0], who[1]))
                                .GET());
                        for (int i = 1; i < 20; i++)
                            send(req("/hello", null)
                                    .header("Authorization", basic(who[0], who[1]))
                                    .GET());
                        System.out.printf(
                                "비용 10: %s:%s × 20 → %d, 대조 %d번%n",
                                who[0], who[1], last.statusCode(), Chains.CountingEncoder.MATCHES.get() - before);
                    }
                }
                for (int r = 1; r <= rounds; r++) {
                    // 동시에 16개씩, 모두 400번 — 1초에 몇 건을 처리하나
                    var pool = java.util.concurrent.Executors.newFixedThreadPool(16);
                    long t = System.nanoTime();
                    var fs = new ArrayList<java.util.concurrent.Future<?>>();
                    for (int i = 0; i < 400; i++) fs.add(pool.submit(() -> get("/hello", "user")));
                    for (var f : fs) f.get();
                    double sec = (System.nanoTime() - t) / 1e9;
                    pool.shutdown();
                    System.out.printf("비용 %2d · 라운드 %d: 동시 16 · 400번 %.2f초 → 초당 %.0f건%n", cost, r, sec, 400 / sec);
                }
            }
        }
    }

    // ---- 도우미 ---------------------------------------------------------------------

    /** 로그인 화면에서 _csrf 를 읽어 user/pw 로 폼 로그인. 쿠키는 client 가 들고 있는다. */
    static HttpResponse<String> formLogin(HttpClient client) throws Exception {
        String page = client.send(req("/login", null).GET().build(), HttpResponse.BodyHandlers.ofString())
                .body();
        var m = java.util.regex.Pattern.compile("name=\"_csrf\"[^>]*value=\"([^\"]+)\"")
                .matcher(page);
        if (!m.find()) throw new IllegalStateException("로그인 화면에 _csrf 가 없다");
        String form =
                "username=user&password=pw&_csrf=" + java.net.URLEncoder.encode(m.group(1), StandardCharsets.UTF_8);
        return client.send(
                req("/login", null)
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .POST(HttpRequest.BodyPublishers.ofString(form))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    static ConfigurableApplicationContext start(String profile, String... props) {
        List<String> all = new ArrayList<>(List.of(
                "server.port=" + PORT,
                "server.address=127.0.0.1",
                "spring.main.banner-mode=off",
                "logging.level.root=WARN",
                "spring.main.log-startup-info=false",
                "logging.pattern.console=%m%n"));
        all.addAll(List.of(props));
        all.addAll(EXTRA);
        return new SpringApplicationBuilder(SecApp.class)
                .profiles(profile)
                .properties(all.toArray(String[]::new))
                .run();
    }

    static HttpRequest.Builder req(String path, String user) {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(BASE + path));
        if (user != null) b.header("Authorization", basic(user, "pw"));
        return b;
    }

    static String basic(String u, String p) {
        return "Basic " + Base64.getEncoder().encodeToString((u + ":" + p).getBytes(StandardCharsets.UTF_8));
    }

    static HttpResponse<String> get(String path, String user) throws Exception {
        return send(req(path, user).GET());
    }

    static HttpResponse<String> send(HttpRequest.Builder b) throws Exception {
        return client.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    static final List<String> SHOW = List.of(
            "location",
            "www-authenticate",
            "set-cookie",
            "x-frame-options",
            "x-content-type-options",
            "x-xss-protection",
            "cache-control",
            "pragma",
            "expires");

    static void show(String title, HttpResponse<String> r) {
        System.out.println(title + " → " + r.statusCode());
        Map<String, List<String>> h = r.headers().map();
        for (String k : SHOW) {
            if (h.containsKey(k))
                System.out.println("  " + k + ": "
                        + String.join(", ", h.get(k)).replaceAll("JSESSIONID=[0-9A-F]+", "JSESSIONID=…"));
        }
        String body = r.body() == null ? "" : r.body().strip();
        if (!body.isEmpty()) System.out.println("  본문: " + (body.length() > 100 ? body.substring(0, 100) + "…" : body));
        System.out.println();
    }

    static String arg(String[] args, String key, String def) {
        for (String a : args) if (a.startsWith(key)) return a.substring(key.length());
        return def;
    }

    private SecLab() {}
}
