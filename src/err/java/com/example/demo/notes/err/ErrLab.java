package com.example.demo.notes.err;

import ch.qos.logback.classic.spi.ILoggingEvent;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.web.ServerProperties;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcProperties;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * 시나리오를 골라 실험 앱을 127.0.0.1 의 빈 포트에 띄우고, 실제 HTTP 요청을 보내
 * "요청 → 상태 · Content-Type · 본문 · 그동안 찍힌 WARN 이상 로그"를 찍는다.
 *   basic    아무것도 안 했을 때 Boot 의 기본 응답          (2절)
 *   mock     같은 요청을 MockMvc 로                          (2-4)
 *   valid    @Valid · 메서드 검증 · @Validated               (3절)
 *   advice   흔한 첫 advice — Exception 을 다 잡는다          (4절)
 *   handler  ResponseEntityExceptionHandler + ProblemDetail  (4-1)
 *   problem  spring.mvc.problemdetails.enabled=true 만        (4-2)
 *   order    처리기 둘이 같은 예외를 잡을 수 있으면           (4-3)
 *   outside  필터 · 응답 커밋 전후의 실패                     (5-1 · 5-2)
 *   async    @Async 안의 예외                                (5-3)
 *   tx       @Transactional 서비스의 업무 예외               (6절)
 *   log      같은 예외가 로그에 몇 번                        (7절)
 *   sec      Spring Security 와 함께 — /error 막힘 · @PreAuthorize (4-1 · 5-1)
 */
public final class ErrLab {

    static String base;
    static final List<String> EXTRA = new ArrayList<>();
    static final HttpClient client =
            HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    static final String BROKEN_JSON = "{\"name\":\"A\",\"qty\":";
    static final String BAD_MEMBER = "{\"name\":\"\",\"email\":\"not-an-email\",\"age\":0}";

    public static void main(String[] args) throws Exception {
        String scenario = "basic";
        for (String a : args) {
            if (a.startsWith("--err.scenario=")) scenario = a.substring("--err.scenario=".length());
            else if (a.startsWith("--")) EXTRA.add(a.substring(2)); // 그 밖의 --이름=값 은 앱 설정으로
        }
        switch (scenario) {
            case "basic" -> basic();
            case "mock" -> mock();
            case "valid" -> valid();
            case "advice" -> advice();
            case "handler" -> handler();
            case "problem" -> problem();
            case "order" -> order();
            case "outside" -> outside();
            case "async" -> async();
            case "sec" -> sec();
            case "tx" -> tx();
            case "log" -> log();
            default ->
                System.out.println(
                        "basic | mock | valid | advice | handler | problem | order | outside | async | tx | log | sec");
        }
        System.exit(0);
    }

    // ---- 2절 -----------------------------------------------------------------------

    static void basic() throws Exception {
        try (var ctx = start(new String[0])) {
            var e = ctx.getBean(ServerProperties.class).getError();
            System.out.printf(
                    "server.error.include-message=%s · include-stacktrace=%s%n",
                    e.getIncludeMessage(), e.getIncludeStacktrace());
            System.out.printf(
                    "server.error.include-binding-errors=%s · include-exception=%s%n",
                    e.getIncludeBindingErrors(), e.isIncludeException());
            System.out.printf(
                    "server.error.whitelabel.enabled=%s%n%n", e.getWhitelabel().isEnabled());
            show(get("/boom"));
            show(get("/bad"));
            show(get("/sql"));
            show(get("/nope"));
            show(post("/items", BROKEN_JSON));
            show(get("/items/abc"));
            show(get("/search"));
            show(get("/boom").header("Accept", "text/html"));
        }
    }

    // ---- 2-3 -----------------------------------------------------------------------

    static void mock() throws Exception {
        try (var ctx = start(new String[0])) {
            MockMvc mvc = MockMvcBuilders.webAppContextSetup((WebApplicationContext) ctx)
                    .build();
            for (String path : List.of("/bad", "/nope", "/items/abc")) {
                show(get(path));
                mockShow(
                        "MockMvc GET " + path,
                        mvc,
                        MockMvcRequestBuilders.get(path).accept(MediaType.APPLICATION_JSON));
            }
        }
    }

    static void mockShow(String title, MockMvc mvc, RequestBuilder rb) {
        System.out.println(title);
        try {
            MvcResult r = mvc.perform(rb).andReturn();
            var res = r.getResponse();
            System.out.printf("  → %d %s%n", res.getStatus(), String.valueOf(res.getContentType()));
            String body = res.getContentAsString();
            System.out.println(wrap("  본문: " + (body.isEmpty() ? "(비어 있음)" : clip(body)), "        "));
            System.out.println(wrap(
                    "  errorMessage: " + res.getErrorMessage() + " · resolvedException: "
                            + (r.getResolvedException() == null
                                    ? "없음"
                                    : r.getResolvedException().getClass().getSimpleName()),
                    "    "));
        } catch (Exception ex) {
            System.out.println(wrap(
                    "  perform 이 예외를 던졌다: " + ex.getClass().getSimpleName() + ": " + firstLine(ex.getMessage()),
                    "    "));
        }
        logs();
        System.out.println();
    }

    // ---- 3절 -----------------------------------------------------------------------

    static void valid() throws Exception {
        try (var ctx = start(new String[0])) {
            show(post("/members", BAD_MEMBER));
            show(get("/members/0"));
            show(get("/members?size=0"));
            System.out.println("---- 클래스에 @Validated 가 붙은 컨트롤러 ----");
            show(get("/v/members/0"));
            show(get("/v/members?size=0"));
            show(post("/v/members", BAD_MEMBER));
        }
        System.out.println("---- server.error.include-binding-errors=always ----");
        try (var ctx = start(new String[0], "server.error.include-binding-errors=always")) {
            show(post("/members", BAD_MEMBER));
            show(get("/members/0"));
        }
    }

    // ---- 4절 -----------------------------------------------------------------------

    static void advice() throws Exception {
        try (var ctx = start(new String[] {"naive"})) {
            show(get("/sold-out"));
            show(post("/members", BAD_MEMBER));
            show(get("/bad"));
            show(get("/sql"));
            show(get("/nope"));
            show(get("/items/abc"));
            show(get("/search"));
            show(post("/items", BROKEN_JSON));
        }
    }

    static void handler() throws Exception {
        try (var ctx = start(new String[] {"handler"})) {
            show(get("/sold-out"));
            show(post("/members", BAD_MEMBER));
            show(get("/v/members/0"));
            show(get("/members/0"));
            show(get("/nope"));
            show(get("/items/abc"));
            show(get("/search"));
            show(post("/items", BROKEN_JSON));
            show(get("/bad"));
            show(get("/sql"));
            show(post("/members", BAD_MEMBER).header("Accept-Language", "ko-KR,ko;q=0.9"));
            show(get("/rs-annot"));
            show(get("/rs-ex"));
            show(get("/mpv/1"));
        }
    }

    static void problem() throws Exception {
        try (var ctx = start(new String[0], "spring.mvc.problemdetails.enabled=true")) {
            System.out.println("spring.mvc.problemdetails.enabled="
                    + ctx.getBean(WebMvcProperties.class).getProblemdetails().isEnabled() + "\n");
            show(get("/nope"));
            show(get("/items/abc"));
            show(post("/members", BAD_MEMBER));
            show(get("/v/members/0"));
            show(get("/bad"));
        }
        try (var ctx = start(new String[0])) {
            System.out.println("(설정을 안 줬을 때) spring.mvc.problemdetails.enabled="
                    + ctx.getBean(WebMvcProperties.class).getProblemdetails().isEnabled());
        }
    }

    static void order() throws Exception {
        System.out.println("---- (a) advice 하나에 RuntimeException · IllegalArgumentException 처리기 ----");
        try (var ctx = start(new String[] {"order1"})) {
            show(get("/bad"));
            show(get("/boom"));
        }
        System.out.println("---- (b) advice 둘: RuntimeAdvice 순서 1 · IaeAdvice 순서 2 ----");
        try (var ctx = start(new String[] {"order2"}, "err.runtime-order=1", "err.iae-order=2")) {
            show(get("/bad"));
        }
        System.out.println("---- (c) advice 둘: RuntimeAdvice 순서 2 · IaeAdvice 순서 1 ----");
        try (var ctx = start(new String[] {"order2"}, "err.runtime-order=2", "err.iae-order=1")) {
            show(get("/bad"));
        }
        System.out.println("---- (d) advice 둘: 순서를 안 정함 ----");
        try (var ctx = start(new String[] {"order2"})) {
            show(get("/bad"));
        }
    }

    // ---- 5절 -----------------------------------------------------------------------

    static void outside() throws Exception {
        try (var ctx = start(new String[] {"handler", "outside"})) {
            show(get("/filtered/x"));
            show(get("/rows?n=20&failAt=10"));
            raw(get("/rows?n=5000&failAt=4000"));
            raw(get("/flushed"));
            raw(get("/stream"));
            System.out.println("---- 응답 커밋 문턱: 몇 번째 행에서 실패하면 200 이 되나 ----");
            for (int k : new int[] {290, 291}) {
                var r = send(get("/rows?n=5000&failAt=" + k));
                System.out.printf("  failAt=%d → %d%n", k, r.statusCode());
            }
            Thread.sleep(150);
            LogTap.drain();
            ExceptionSpy.SEEN.clear();
            System.out.println();
        }
        System.out.println("---- unknown 의 응답 커밋 검사를 끄면 (err.commit-check=off) ----");
        try (var ctx = start(new String[] {"handler", "outside"}, "err.commit-check=off")) {
            raw(get("/stream"));
        }
    }

    // ---- 5-3 -----------------------------------------------------------------------

    static void async() throws Exception {
        try (var ctx = start(new String[] {"handler", "outside"})) {
            show(get("/async"));
            Thread.sleep(500);
            System.out.println("(0.5초 뒤)");
            logs();
            System.out.println();
            show(get("/async-future"));
            Thread.sleep(500);
            System.out.println("(0.5초 뒤)");
            logs();
        }
    }

    // ---- 4-1 · 5-1: Security 와 함께 ------------------------------------------------

    static final String USER =
            "Basic " + java.util.Base64.getEncoder().encodeToString("user:pw".getBytes(StandardCharsets.UTF_8));

    static void sec() throws Exception {
        System.out.println("---- (a) advice 없음 · /error 를 열지 않음 ----");
        try (var ctx = start(new String[] {"sec", "outside"})) {
            show(get("/pub/boom"));
            show(get("/pub/boom").header("Authorization", USER));
            show(get("/filtered/x"));
            show(get("/nope"));
        }
        System.out.println("---- (b) advice 없음 · 오류 디스패치만 누구나 (err.error-open=true) ----");
        try (var ctx = start(new String[] {"sec", "outside"}, "err.error-open=true")) {
            show(get("/pub/boom"));
            show(get("/filtered/x"));
        }
        System.out.println("---- (c) ApiErrors · Security 예외도 unknown 으로 (err.sec-rethrow=off) ----");
        try (var ctx = start(new String[] {"sec", "handler"}, "err.sec-rethrow=off")) {
            show(get("/admin").header("Authorization", USER));
        }
        System.out.println("---- (d) ApiErrors · Security 예외를 다시 던짐 (4-1의 코드) ----");
        try (var ctx = start(new String[] {"sec", "handler"})) {
            show(get("/admin").header("Authorization", USER));
            show(get("/admin"));
            show(get("/pub/boom"));
        }
    }

    // ---- 6절 -----------------------------------------------------------------------

    static void tx() throws Exception {
        try (var ctx = start(new String[] {"handler"})) {
            for (String p : List.of("/orders/unchecked", "/orders/checked", "/orders/checked-rollback-for")) {
                int before = Integer.parseInt(send(get("/orders/count")).body());
                showNoBlank(post(p, ""));
                int after = Integer.parseInt(send(get("/orders/count")).body());
                System.out.printf("  orders 행: 요청 전 %d → 요청 뒤 %d%n%n", before, after);
            }
        }
    }

    // ---- 7절 -----------------------------------------------------------------------

    static void log() throws Exception {
        System.out.println("---- (a) advice 없음 ----");
        try (var ctx = start(new String[0])) {
            show(get("/boom"));
            show(post("/pay", ""));
        }
        System.out.println("---- (b) advice 가 log.error 하고 다시 던짐 ----");
        try (var ctx = start(new String[] {"log"}, "err.log-mode=rethrow")) {
            show(get("/boom"));
            show(post("/pay", ""));
        }
        System.out.println("---- (c) advice 가 log.error 하고 500 응답 ----");
        try (var ctx = start(new String[] {"log"}, "err.log-mode=respond")) {
            show(get("/boom"));
            show(post("/pay", ""));
        }
        System.out.println("---- (d) 4-1의 ApiErrors (5xx 만 advice 에서 한 번) ----");
        try (var ctx = start(new String[] {"handler"})) {
            show(get("/boom"));
            show(post("/pay", ""));
            show(get("/sold-out"));
        }
    }

    // ---- 도우미 ---------------------------------------------------------------------

    static ConfigurableApplicationContext start(String[] profiles, String... props) {
        List<String> all = new ArrayList<>(List.of(
                "server.port=0",
                "server.address=127.0.0.1",
                "spring.main.banner-mode=off",
                "logging.level.root=WARN",
                "logging.threshold.console=OFF",
                "spring.main.log-startup-info=false",
                "spring.datasource.url=jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1"));
        if (!List.of(profiles).contains("sec")) {
            // spring-security 가 클래스패스에 있어도 sec 시나리오가 아니면 켜지 않는다
            all.add("spring.autoconfigure.exclude="
                    + "org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration,"
                    + "org.springframework.boot.autoconfigure.security.servlet.SecurityFilterAutoConfiguration,"
                    + "org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration");
        }
        all.addAll(List.of(props));
        all.addAll(EXTRA);
        ConfigurableApplicationContext ctx;
        try {
            ctx = new SpringApplicationBuilder(ErrApp.class)
                    .profiles(profiles)
                    .properties(all.toArray(String[]::new))
                    .run();
        } catch (RuntimeException ex) {
            // 콘솔 로그를 꺼 두었으니 시작 실패의 맨 안쪽 원인을 직접 찍는다
            Throwable root = ex;
            while (root.getCause() != null && root.getCause() != root) root = root.getCause();
            System.out.println(
                    wrap("앱 시작 실패: " + root.getClass().getSimpleName() + ": " + firstLine(root.getMessage()), "  "));
            System.out.println("  (전체 로그: -Pargs='--logging.threshold.console=ERROR')");
            System.exit(1);
            throw ex;
        }
        int port = ((WebServerApplicationContext) ctx).getWebServer().getPort();
        base = "http://127.0.0.1:" + port;
        LogTap.install();
        LogTap.drain();
        ExceptionSpy.SEEN.clear();
        return ctx;
    }

    static HttpRequest.Builder get(String path) {
        return HttpRequest.newBuilder(URI.create(base + path)).GET();
    }

    static HttpRequest.Builder post(String path, String json) {
        return HttpRequest.newBuilder(URI.create(base + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json));
    }

    static HttpResponse<String> send(HttpRequest.Builder b) throws Exception {
        return client.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    /** 요청 → 상태 · Content-Type · 본문, 그리고 그동안 찍힌 WARN 이상 로그 */
    static void show(HttpRequest.Builder b) throws Exception {
        showNoBlank(b);
        System.out.println();
    }

    static void showNoBlank(HttpRequest.Builder b) throws Exception {
        HttpRequest req = b.build();
        System.out.println(wrap(title(req), "    "));
        HttpResponse<String> r = client.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        System.out.printf(
                "  → %d %s%n",
                r.statusCode(), r.headers().firstValue("content-type").orElse("(Content-Type 없음)"));
        r.headers().firstValue("www-authenticate").ifPresent(h -> System.out.println("  WWW-Authenticate: " + h));
        String body = r.body() == null ? "" : r.body().strip();
        System.out.println(wrap("  본문: " + (body.isEmpty() ? "(비어 있음)" : clip(body)), "        "));
        Thread.sleep(150); // 응답 뒤에 찍히는 로그를 기다린다
        logs();
    }

    /** 본문을 스트림으로 끝까지 읽는다. 중간에 끊기면 받은 만큼과 예외를 찍는다 */
    static void raw(HttpRequest.Builder b) throws Exception {
        HttpRequest req = b.build();
        System.out.println(wrap(title(req), "    "));
        HttpResponse<InputStream> r = client.send(req, HttpResponse.BodyHandlers.ofInputStream());
        System.out.printf(
                "  → %d %s · Transfer-Encoding: %s%n",
                r.statusCode(),
                r.headers().firstValue("content-type").orElse("(Content-Type 없음)"),
                r.headers().firstValue("transfer-encoding").orElse("(없음)"));
        var got = new java.io.ByteArrayOutputStream();
        String error = null;
        try (InputStream in = r.body()) {
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) != -1; ) got.write(buf, 0, n);
        } catch (Exception ex) {
            error = ex.getClass().getSimpleName() + ": " + firstLine(ex.getMessage());
        }
        String s = got.toString(StandardCharsets.UTF_8);
        System.out.printf(
                "  받은 본문 %,d바이트%s%n",
                got.size(),
                s.startsWith("[")
                        ? " · 행 " + (s.split("\\{\"no\"", -1).length - 1) + "개, 그중 "
                                + (s.split("\"name\"", -1).length - 1) + "개에 name"
                        : "");
        System.out.println("  앞: " + clipPlain(s.substring(0, Math.min(40, s.length()))));
        System.out.println("  끝: " + clipPlain(s.substring(Math.max(0, s.length() - 40))));
        System.out.println("  읽기: " + (error == null ? "정상 종료" : "예외 — " + error));
        if (s.startsWith("[")) {
            String parsed;
            try {
                parsed = "된다 (배열 길이 "
                        + new com.fasterxml.jackson.databind.ObjectMapper()
                                .readTree(s)
                                .size() + ")";
            } catch (Exception ex) {
                parsed = "안 된다 — " + ex.getClass().getSimpleName();
            }
            System.out.println("  JSON 으로 읽기: " + parsed);
        }
        Thread.sleep(150);
        logs();
        System.out.println();
    }

    static String title(HttpRequest req) {
        String t = req.method() + " " + req.uri().getRawPath()
                + (req.uri().getRawQuery() == null ? "" : "?" + req.uri().getRawQuery());
        return req.headers()
                        .firstValue("accept")
                        .map(a -> t + "  (Accept: " + a + ")")
                        .orElse(t)
                + req.headers()
                        .firstValue("accept-language")
                        .map(a -> "  (Accept-Language: " + a + ")")
                        .orElse("")
                + (req.headers().firstValue("authorization").isPresent() ? "  (user 로그인)" : "")
                + (req.method().equals("POST")
                                && req.bodyPublisher()
                                        .map(p -> p.contentLength() > 0)
                                        .orElse(false)
                        ? "  " + bodyLabel(req)
                        : "");
    }

    static String bodyLabel(HttpRequest req) {
        // 어떤 본문을 보냈는지 이름만
        return req.uri().getPath().contains("members") ? "본문 " + BAD_MEMBER : "본문 " + BROKEN_JSON;
    }

    static void logs() {
        List<String> seen = new ArrayList<>();
        for (String x; (x = ExceptionSpy.SEEN.poll()) != null; ) seen.add(x);
        System.out.println("  MVC 예외: " + (seen.isEmpty() ? "(없음)" : String.join(", ", seen)));
        List<ILoggingEvent> events = LogTap.drain();
        if (events.isEmpty()) System.out.println("  로그: 없음");
        else {
            System.out.println("  로그 " + events.size() + "줄:");
            for (ILoggingEvent e : events) System.out.println(wrap("    " + LogTap.line(e), "      "));
        }
    }

    static String clip(String s) {
        String one = s.replaceAll("\\s*\\n\\s*", " ").replaceAll("\"timestamp\":\"[^\"]+\"", "\"timestamp\":\"…\"");
        if (one.length() > 300) one = one.substring(0, 300) + "…";
        return one;
    }

    static String clipPlain(String s) {
        return s.replace("\n", "\\n");
    }

    static String firstLine(String s) {
        if (s == null) return "null";
        String f = s.lines().findFirst().orElse("");
        return f.length() > 160 ? f.substring(0, 160) + "…" : f;
    }

    /** 표시 폭 78칸(한글 2칸)으로 접는다. 되도록 공백 · 쉼표 뒤에서 */
    static String wrap(String s, String indent) {
        StringBuilder out = new StringBuilder();
        StringBuilder line = new StringBuilder();
        int lastBreak = -1;
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            line.appendCodePoint(cp);
            i += Character.charCount(cp);
            if (cp == ' ' || cp == ',') lastBreak = line.length();
            if (width(line) > 78) {
                int cut = (lastBreak > indent.length() + 10) ? lastBreak : line.length() - Character.charCount(cp);
                out.append(line, 0, cut).append('\n');
                String rest = line.substring(cut);
                line.setLength(0);
                line.append(indent).append(rest.stripLeading());
                lastBreak = -1;
            }
        }
        return out.append(line).toString().replaceAll(" +\n", "\n");
    }

    static int width(CharSequence s) {
        int w = 0;
        for (int i = 0; i < s.length(); ) {
            int cp = Character.codePointAt(s, i);
            w += (cp >= 0x1100
                            && (cp <= 0x115f
                                    || (cp >= 0x2e80 && cp <= 0xa4cf)
                                    || (cp >= 0xac00 && cp <= 0xd7a3)
                                    || (cp >= 0xf900 && cp <= 0xfaff)
                                    || (cp >= 0xff00 && cp <= 0xff60)))
                    ? 2
                    : 1;
            i += Character.charCount(cp);
        }
        return w;
    }

    private ErrLab() {}
}
