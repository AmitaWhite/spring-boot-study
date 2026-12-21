package com.example.demo.notes.basics;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.catalina.Context;
import org.apache.catalina.startup.Tomcat;
import org.apache.tomcat.util.descriptor.web.FilterDef;
import org.apache.tomcat.util.descriptor.web.FilterMap;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * 기초 07 — Spring 없이 서블릿 하나를 내장 Tomcat 에 올려 본다.
 *
 *   ./gradlew -q runMain -Pmain=com.example.demo.notes.basics.ServletDemo -Pargs=2
 *   ./gradlew -q runMain -Pmain=com.example.demo.notes.basics.ServletDemo
 *   ./gradlew -q runMain -Pmain=com.example.demo.notes.basics.ServletDemo -Pargs=serve
 *
 * 2 ~ 7: 문서의 그 절 실험만 한다. 출력 머리말 "## N절" 이 문서 절 번호다.
 * 인자 없음: 2 ~ 7절 실험을 차례로 다 한다.
 * serve: 서버만 띄우고 5분 기다린다(Ctrl-C 로 끝낸다). 그동안 curl 로 두드려 본다.
 * 포트 8093 (두 번째 서버 8094). 8080 은 건드리지 않는다.
 */
public class ServletDemo {

    static final int PORT = 8093;
    static final int PORT2 = 8094;

    /** Tomcat 의 시작 · 종료 로그는 실험과 상관없어 끈다 (참조를 잡아 둬야 설정이 남는다) */
    static final java.util.logging.Logger TOMCAT_LOG = java.util.logging.Logger.getLogger("org.apache");

    static {
        TOMCAT_LOG.setLevel(java.util.logging.Level.SEVERE);
    }

    /** 서블릿 하나. 경로마다 하는 일이 다르다. */
    public static class LabServlet extends HttpServlet {
        static final AtomicInteger INITS = new AtomicInteger();

        @Override
        public void init() {
            INITS.incrementAndGet();
        }

        @Override
        protected void doGet(HttpServletRequest req, HttpServletResponse res)
                throws IOException {
            res.setContentType("text/plain; charset=UTF-8");
            String body = switch (req.getRequestURI()) {
                case "/who" -> who(req);
                case "/stack" -> stack();
                case "/count" -> count(req);
                case "/count-sync" -> countSync(req);
                case "/ctx" -> ctx(req);
                default -> "?";
            };
            res.getWriter().print(body);
        }

        String who(HttpServletRequest req) {
            return "servlet=" + System.identityHashCode(this)
                    + " thread=" + Thread.currentThread().getName()
                    + " request=" + req.getClass().getName();
        }

        /** 이 메서드까지 어떤 길로 왔나 — 호출 스택에서 Tomcat · 서블릿 쪽만 */
        String stack() {
            StringBuilder sb = new StringBuilder();
            for (StackTraceElement e : Thread.currentThread().getStackTrace()) {
                String c = e.getClassName();
                if (c.startsWith("org.apache") || c.startsWith("jakarta")
                        || c.contains("ServletDemo")) {
                    String simple = c.substring(c.lastIndexOf('.') + 1);
                    sb.append(simple).append('.').append(e.getMethodName()).append('\n');
                }
            }
            return sb.toString();
        }

        /** 세션에 숫자 하나를 두고 1씩 올린다 — 읽고, 더하고, 쓴다 */
        String count(HttpServletRequest req) {
            HttpSession s = req.getSession();             // 없으면 만든다
            Integer n = (Integer) s.getAttribute("n");
            int next = (n == null ? 0 : n) + 1;
            s.setAttribute("n", next);
            return "session=" + s.getId().substring(0, 8) + " n=" + next
                    + " thread=" + Thread.currentThread().getName();
        }

        /** 대조군: 같은 일을 세션 객체로 잠그고 한다 (Tomcat 은 세션마다 같은 객체를 준다) */
        String countSync(HttpServletRequest req) {
            HttpSession s = req.getSession();
            synchronized (s) {
                return count(req);
            }
        }

        /** Spring 의 DispatcherServlet 이 요청마다 해 주는 일을 손으로 */
        String ctx(HttpServletRequest req) {
            RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(req));
            try {
                boolean here = RequestContextHolder.getRequestAttributes() != null;
                Boolean[] other = new Boolean[1];
                Thread t = new Thread(() ->
                        other[0] = RequestContextHolder.getRequestAttributes() != null);
                t.start();
                join(t);
                return "같은 스레드=" + here + " 새 스레드=" + other[0];
            } finally {
                RequestContextHolder.resetRequestAttributes();   // 요청 끝: 비운다
            }
        }
    }

    /** 모든 요청 앞에 서는 필터 하나 — 몇 번 지나갔나만 센다 */
    public static class CountFilter implements Filter {
        static final AtomicInteger PASSED = new AtomicInteger();

        @Override
        public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain)
                throws IOException, ServletException {
            PASSED.incrementAndGet();
            chain.doFilter(req, res);                     // 다음(결국 서블릿)으로 넘긴다
        }
    }

    static Tomcat start(int port) throws Exception {
        Tomcat tomcat = new Tomcat();
        tomcat.setPort(port);
        tomcat.setBaseDir(Files.createTempDirectory("servlet-demo").toString());
        tomcat.getConnector();                            // 기본 HTTP 커넥터를 만든다
        Context ctx = tomcat.addContext("", null);
        Tomcat.addServlet(ctx, "lab", new LabServlet());
        ctx.addServletMappingDecoded("/*", "lab");

        FilterDef def = new FilterDef();
        def.setFilterName("count");
        def.setFilter(new CountFilter());
        ctx.addFilterDef(def);
        FilterMap map = new FilterMap();
        map.setFilterName("count");
        map.addURLPattern("/*");
        ctx.addFilterMap(map);

        tomcat.start();
        return tomcat;
    }

    public static void main(String[] args) throws Exception {
        String arg = args.length > 0 ? args[0] : "all";
        boolean serve = arg.equals("serve");
        Tomcat tomcat = start(PORT);
        System.out.println("Tomcat 시작 — http://127.0.0.1:" + PORT);
        if (serve) {
            System.out.println("5분 동안 기다린다. 다른 터미널에서 curl 로 두드려 본다. 끝내려면 Ctrl-C");
            Thread.sleep(300_000);
        } else {
            experiments(arg);
        }
        tomcat.stop();
        tomcat.destroy();
    }

    static final HttpClient CLIENT = HttpClient.newHttpClient();

    static HttpResponse<String> get(int port, String path, String cookie) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(
                URI.create("http://127.0.0.1:" + port + path));
        if (cookie != null) b.header("Cookie", cookie);
        return CLIENT.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    static String jsessionid(HttpResponse<?> r) {
        return r.headers().firstValue("Set-Cookie")
                .map(v -> v.split(";")[0]).orElse(null);
    }

    /** 손님 쪽. 절 번호를 받으면 그 절만, "all" 이면 2 ~ 7절을 차례로 */
    static void experiments(String which) throws Exception {
        boolean all = which.equals("all");
        if (!all && !List.of("2", "3", "4", "5", "6", "7").contains(which)) {
            System.out.println("인자는 2 ~ 7 (그 절만), serve, 또는 없음(전부)이다: " + which);
            return;
        }
        if (all || which.equals("2")) section2();
        if (all || which.equals("3")) section3();
        if (all || which.equals("4")) section4();
        if (all || which.equals("5")) section5();
        if (all || which.equals("6")) section6();
        if (all || which.equals("7")) section7();
    }

    static void section2() throws Exception {
        System.out.println("\n## 2절 · 서블릿 객체와 스레드 — /who 세 번");
        String requestClass = null;
        for (int i = 0; i < 3; i++) {
            String[] parts = get(PORT, "/who", null).body().split(" request=");
            System.out.println("  " + parts[0]);
            requestClass = parts[1];
        }
        System.out.println("  요청 객체 = " + requestClass);
        Set<String> reused = new TreeSet<>();
        for (int i = 0; i < 20; i++) {
            reused.add(get(PORT, "/who", null).body().replaceAll(".*thread=| request=.*", ""));
        }
        System.out.println("  순차로 20번 더 → 쓰인 스레드 " + reused.size() + "개, exec-1 다시 나옴="
                + reused.contains("http-nio-8093-exec-1"));
        System.out.println("  init() 불린 횟수 = " + LabServlet.INITS.get());
    }

    static void section3() throws Exception {
        System.out.println("\n## 3절 · 요청이 서블릿에 닿기까지 — /stack (위가 먼저)");
        String[] lines = get(PORT, "/stack", null).body().split("\n");
        List<String> frames = new ArrayList<>(List.of(lines));
        java.util.Collections.reverse(frames);              // 스택은 거꾸로 쌓여 있다
        frames.forEach(f -> System.out.println("  " + f));
        System.out.println("  필터를 지나간 요청 수 = " + CountFilter.PASSED.get());
    }

    static void section4() throws Exception {
        System.out.println("\n## 4절 · 세션 — 쿠키 JSESSIONID");
        HttpResponse<String> first = get(PORT, "/count", null);
        String cookie = jsessionid(first);
        System.out.println("  쿠키 없이      → " + first.body());
        System.out.println("                   Set-Cookie: " + cookie);
        HttpResponse<String> second = get(PORT, "/count", cookie);
        System.out.println("  같은 쿠키로    → " + second.body());
        System.out.println("                   Set-Cookie: " + jsessionid(second));
        HttpResponse<String> other = get(PORT, "/count", null);
        System.out.println("  쿠키 없이 다시 → " + other.body());
        System.out.println("                   Set-Cookie: " + jsessionid(other));
    }

    static void section5() throws Exception {
        System.out.println("\n## 5절 · 같은 쿠키로 100개를 동시에");
        burst("/count", true);
        System.out.println("  대조군 ① 같은 100개를 하나씩 차례로");
        burst("/count", false);
        System.out.println("  대조군 ② 동시에, 단 세션으로 잠그고 (/count-sync)");
        burst("/count-sync", true);
    }

    static void section6() throws Exception {
        System.out.println("\n## 6절 · 8093 의 쿠키를 8094 에 보낸다");
        Tomcat second2 = start(PORT2);
        try {
            HttpResponse<String> fresh = get(PORT, "/count", null);
            String c2 = jsessionid(fresh);
            HttpResponse<String> r = get(PORT2, "/count", c2);
            System.out.println("  보낸 쿠키 " + c2);
            System.out.println("  8094 → " + r.body().replaceAll(" thread=.*", ""));
            System.out.println("  Set-Cookie: " + jsessionid(r));
            String fake = "JSESSIONID=0123456789ABCDEF0123456789ABCDEF";
            HttpResponse<String> f = get(PORT, "/count", fake);
            System.out.println("  대조군: 지어낸 쿠키를 8093 에 → "
                    + f.body().replaceAll(" thread=.*", "") + " (새 쿠키 "
                    + (jsessionid(f) != null) + ")");
        } finally {
            second2.stop();
            second2.destroy();
        }
    }

    static void section7() throws Exception {
        System.out.println("\n## 7절 · RequestContextHolder — 요청을 ThreadLocal 에");
        System.out.println("  " + get(PORT, "/ctx", null).body());
    }

    /** n=1 인 새 세션을 만들고, 같은 쿠키로 100번 더한 뒤 한 번 더 부른다 */
    static void burst(String path, boolean concurrent) throws Exception {
        String cookie = jsessionid(get(PORT, "/count", null));
        URI uri = URI.create("http://127.0.0.1:" + PORT + path);
        List<CompletableFuture<HttpResponse<String>>> fs = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            HttpRequest r = HttpRequest.newBuilder(uri).header("Cookie", cookie).build();
            var f = CLIENT.sendAsync(r, HttpResponse.BodyHandlers.ofString());
            if (!concurrent) f.join();                    // 차례로: 끝나야 다음
            fs.add(f);
        }
        Set<String> threads = new TreeSet<>();
        Map<String, Integer> seen = new HashMap<>();
        int notOk = 0;
        for (var f : fs) {
            HttpResponse<String> res = f.join();
            if (res.statusCode() != 200) notOk++;
            threads.add(res.body().replaceAll(".*thread=", ""));
            seen.merge(res.body().replaceAll(".* n=| thread=.*", ""), 1, Integer::sum);
        }
        int dup = seen.values().stream().mapToInt(c -> c - 1).sum();   // 같은 n 을 받은 응답 - 1
        String after = get(PORT, "/count", cookie).body().replaceAll(".* n=| thread=.*", "");
        System.out.println("    n=" + after + " (기대 102) · 실패 응답 " + notOk
                + " · 겹친 응답 " + dup + "개 · 스레드 " + threads.size() + "개");
    }

    static void join(Thread t) {
        try {
            t.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
