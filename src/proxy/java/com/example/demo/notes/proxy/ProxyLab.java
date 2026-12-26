package com.example.demo.notes.proxy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 시나리오를 골라 실험을 돌린다. 앱 · 끊는 백엔드는 이 JVM 안에, 프록시는 컨테이너로 띄운다.
 * 클라이언트는 curl 이다(손으로 따라 칠 때와 같은 도구).
 * (괄호는 concept.md 의 절 번호)
 *   gateway    꺼진 백엔드 · 늦은 응답 · 처리 중 끊기 · 대답 없는 주소 → 502 / 504   (3절)
 *   chain      프록시가 504 를 낸 뒤에도 앱은 일한다 · 클라이언트가 먼저 끊으면 499  (4절)
 *   ip         X-Forwarded-For · Host · X-Forwarded-Host × forward-headers-strategy   (5절)
 *   retry      처리 중 끊긴 GET · POST, 느린 서버 둘을 다음 서버로 다시 보내나      (6절)
 *   keepalive  요청 20개에 프록시 → 앱 연결이 몇 개인가 · nginx 가 보낸 헤더        (7절)
 *   body       업로드 크기 — nginx 1m · Spring multipart 1MB                        (8절)
 *   reload     nginx -s reload · docker restart 중의 긴 요청                         (9절)
 *   restart    앱을 껐다 켜는 동안 프록시 뒤에서 보이는 것                           (9절)
 *   caddy      같은 장면을 Caddy 기본값으로                                         (10절)
 *   wait       기본값으로 65초 걸리는 요청 — nginx 와 Caddy 동시에                  (10절)
 *   serve      앱(18361) · 끊는 백엔드(18366) · nginx 만 띄우고 Enter 를 기다린다 — 손으로 curl 해 볼 때
 *              앱 설정은 -Pargs='--server.forward-headers-strategy=native' 처럼 넘긴다
 */
public final class ProxyLab {

    static final String NGINX = "http://127.0.0.1:18360";
    static final String CADDY = "http://127.0.0.1:18364";
    static final String CADDY_TRUST = "http://127.0.0.1:18365";
    static final String APP = "http://127.0.0.1:18361";
    static final Path DIR = Path.of("docs/notes/reverse-proxy");
    static final Path WORK = Path.of("build/proxy-work");

    static volatile long t0 = System.nanoTime();

    /** 시나리오 시작부터 흐른 시간을 붙여 찍는다 */
    static synchronized void log(String s) {
        System.out.printf("[+%5.2fs] %s%n", (System.nanoTime() - t0) / 1e9, s);
    }

    static void title(String s) {
        System.out.println("## " + s);
    }

    static void resetClock() {
        t0 = System.nanoTime();
    }

    public static void main(String[] args) throws Exception {
        String scenario = "gateway";
        for (String a : args) if (a.startsWith("--proxy.scenario=")) scenario = a.substring(17);
        System.out.println("# 실행 " + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
                + " · scenario=" + scenario);
        Files.createDirectories(WORK);
        try {
            switch (scenario) {
                case "gateway" -> gateway();
                case "chain" -> chain();
                case "ip" -> ip();
                case "retry" -> retry();
                case "keepalive" -> keepalive();
                case "body" -> body();
                case "reload" -> reload();
                case "restart" -> restart();
                case "caddy" -> caddy();
                case "wait" -> waitDefaults();
                case "serve" -> serve(args);
                default -> throw new IllegalArgumentException(scenario);
            }
        } finally {
            sh(DIR.resolve("run-proxy.sh").toString(), "stop");
        }
        System.exit(0);
    }

    // ---- 3절 ---------------------------------------------------------------
    static void gateway() throws Exception {
        try (var app = ProxyApp.start(18361);
                var app2 = ProxyApp.start(18362);
                var raw = new RawBackend(18366)) {
            proxy("nginx");
            resetClock();
            title("(1) 백엔드가 꺼져 있다 — 18368 에는 아무도 없다");
            show(curl(NGINX + "/off/whoami"));
            nginxLogs();
            title("(2) 꺼진 A 다음에 살아 있는 B 가 있으면 (A 먼저, B 는 backup)");
            show(curl(NGINX + "/off2/whoami"));
            nginxLogs();
            title("(3) 앱이 4초 걸린다 — proxy_read_timeout 2s");
            show(curl(NGINX + "/t2/work?ms=4000"));
            Thread.sleep(2500); // 앱이 끝까지 도는 것을 보려고
            nginxLogs();
            for (String p : List.of("close", "reset", "half")) {
                title("(4) 백엔드가 처리 중 끊는다 — /" + p);
                show(curl(NGINX + "/raw/" + p));
                nginxLogs();
            }
            title("(5) 대답이 오지 않는 주소(10.255.255.1) — proxy_connect_timeout 2s");
            show(curl(NGINX + "/blackhole/whoami"));
            nginxLogs();
        }
    }

    // ---- 4절 ---------------------------------------------------------------
    static void chain() throws Exception {
        try (var app = ProxyApp.start(18361)) {
            proxy("nginx");
            resetClock();
            title("(1) 클라이언트 10s > 프록시 2s < 앱 5s");
            show(curl("-m", "10", NGINX + "/chain/work?ms=5000"));
            log("클라이언트는 응답을 받았다. 앱이 끝날 때까지 기다린다");
            Thread.sleep(3500);
            nginxLogs();
            resetClock();
            title("(2) 클라이언트 1s < 프록시 2s < 앱 5s");
            show(curl("-m", "1", NGINX + "/chain/work?ms=5000"));
            Thread.sleep(5000);
            nginxLogs();
        }
    }

    // ---- 5절 ---------------------------------------------------------------
    static void ip() throws Exception {
        proxy("nginx");
        String[][] strategies = {
            {"none", "server.forward-headers-strategy=none"},
            {"native", "server.forward-headers-strategy=native"},
            {"framework", "server.forward-headers-strategy=framework"},
            {
                "native+127만",
                "server.forward-headers-strategy=native",
                "server.tomcat.remoteip.internal-proxies=127\\.0\\.0\\.1"
            },
        };
        ProxyApp.logArrivals = false;
        title("Tomcat RemoteIpValve 가 믿는 프록시(internal-proxies) 기본값");
        System.out.println("  "
                + new org.springframework.boot.autoconfigure.web.ServerProperties()
                        .getTomcat()
                        .getRemoteip()
                        .getInternalProxies());
        for (String[] st : strategies) {
            String[] props = java.util.Arrays.copyOfRange(st, 1, st.length);
            try (var app = ProxyApp.start(18361, props)) {
                title("forward-headers-strategy=" + st[0]);
                row("nginx 경유, X-Forwarded-For 없음", curl(NGINX + "/whoami").body);
                row("nginx 경유, 위조 1.2.3.4 (덧붙임)", curl("-H", "X-Forwarded-For: 1.2.3.4", NGINX + "/whoami").body);
                row(
                        "nginx 경유, 위조 1.2.3.4 (덮어씀)",
                        curl("-H", "X-Forwarded-For: 1.2.3.4", NGINX + "/xff-remote/whoami").body);
                row(
                        "앱 직접, 위조 1.2.3.4 + Proto https",
                        curl("-H", "X-Forwarded-For: 1.2.3.4", "-H", "X-Forwarded-Proto: https", APP + "/whoami").body);
                row(
                        "앱 직접, '1.2.3.4, 203.0.113.7' (공인 IP 손님 + 덧붙임 흉내)",
                        curl(
                                        "-H",
                                        "X-Forwarded-For: 1.2.3.4, 203.0.113.7",
                                        "-H",
                                        "X-Forwarded-Proto: https",
                                        APP + "/whoami")
                                .body);
                row("nginx 경유 201 Location", header(NGINX + "/created", "Location"));
                row("nginx 경유 302 Location", header(NGINX + "/go", "Location"));
                hostRows();
            }
        }
        // 설정을 적지 않고, 쿠버네티스가 넣어 주는 환경 변수만 있는 앱(다른 JVM)
        String[][] envs = {
            {"설정 없음, 환경 변수 없음"},
            {
                "설정 없음, KUBERNETES_SERVICE_HOST=x KUBERNETES_SERVICE_PORT=1",
                "KUBERNETES_SERVICE_HOST=x",
                "KUBERNETES_SERVICE_PORT=1"
            },
        };
        for (String[] e : envs) {
            Process child = childApp(java.util.Arrays.copyOfRange(e, 1, e.length));
            try {
                title("forward-headers-strategy 를 적지 않음 — " + e[0] + " (다른 JVM)");
                row("nginx 경유, 위조 1.2.3.4 (덧붙임)", curl("-H", "X-Forwarded-For: 1.2.3.4", NGINX + "/whoami").body);
                row("nginx 경유 201 Location", header(NGINX + "/created", "Location"));
            } finally {
                child.getOutputStream().close();
                child.waitFor();
            }
        }
    }

    /** Host · X-Forwarded-Host 를 손님이 지어 보낼 때 Location */
    static void hostRows() {
        row(
                "위조 X-Forwarded-Host: evil.example → 201 Location",
                header(NGINX + "/created", "Location", "-H", "X-Forwarded-Host: evil.example"));
        row(
                "같은 위조, nginx 가 X-Forwarded-Host $host 로 덮어씀",
                header(NGINX + "/xfh/created", "Location", "-H", "X-Forwarded-Host: evil.example"));
        row(
                "위조 Host: evil.example (nginx Host $http_host)",
                header(NGINX + "/created", "Location", "-H", "Host: evil.example"));
        row(
                "위조 Host: evil.example (nginx Host $host)",
                header(NGINX + "/host/created", "Location", "-H", "Host: evil.example"));
    }

    /** 이 클래스패스로 ProxyApp 을 다른 JVM 에 띄운다(환경 변수를 바꾸려고). 18361, "app-ready" 를 기다린다 */
    static Process childApp(String... env) throws Exception {
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        ProcessBuilder pb = new ProcessBuilder(
                        java, "-cp", System.getProperty("java.class.path"), ProxyApp.class.getName(), "18361")
                .redirectErrorStream(true);
        for (String kv : env) {
            String[] p = kv.split("=", 2);
            pb.environment().put(p[0], p[1]);
        }
        Process p = pb.start();
        var r = new java.io.BufferedReader(new java.io.InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
        String line;
        while ((line = r.readLine()) != null) {
            if (line.contains("app-ready")) break;
            if (line.contains("WARN") || line.contains("ERROR")) System.out.println("  (자식 JVM) " + line);
        }
        Thread drain = new Thread(() -> read(p.getInputStream()));
        drain.setDaemon(true);
        drain.start();
        return p;
    }

    static void row(String label, String value) {
        System.out.println("  " + label);
        System.out.println("    " + value.strip());
    }

    // ---- 6절 ---------------------------------------------------------------
    static void retry() throws Exception {
        try (var b = ProxyApp.start(18362);
                var slowA = ProxyApp.start(18361);
                var a = new RawBackend(18366)) {
            ProxyApp bApp = b.getBean(ProxyApp.class);
            proxy("nginx");
            resetClock();
            String[][] cases = {
                {"GET  /retry/count (기본 proxy_next_upstream)", "GET", "/retry/count"},
                {"POST /retry/count (기본 proxy_next_upstream)", "POST", "/retry/count"},
                {"POST /retry-ni/count (non_idempotent 추가)", "POST", "/retry-ni/count"},
                {"PUT  /retry/count (기본, PUT 은 멱등 메서드)", "PUT", "/retry/count"},
            };
            for (String[] c : cases) {
                title(c[0]);
                int a0 = a.count.get(), b0 = bApp.count();
                show(c[1].equals("GET") ? curl(NGINX + c[2]) : curl("-X", c[1], "-d", "x=1", NGINX + c[2]));
                Thread.sleep(200);
                log("처리 횟수: A(끊는 서버) +" + (a.count.get() - a0) + " · B(Spring) +" + (bApp.count() - b0));
                nginxLogs();
            }
            for (String loc : List.of("/slow2/", "/slow2-t1/")) {
                title("GET " + loc + "work?ms=3000 — 서버 둘(18361 · 18362) 다 3초, proxy_read_timeout 2s"
                        + (loc.contains("t1") ? ", proxy_next_upstream_tries 1" : ""));
                show(curl(NGINX + loc + "work?ms=3000"));
                Thread.sleep(3500); // 두 서버의 일이 끝날 때까지
                nginxLogs();
            }
        }
    }

    // ---- 7절 ---------------------------------------------------------------
    static void keepalive() throws Exception {
        try (var app = ProxyApp.start(18361)) {
            proxy("nginx");
            ProxyApp.logArrivals = false;
            String[][] cases = {
                {"/", "nginx 1.31.10 기본값 (아무것도 안 적음)"},
                {"/old/", "proxy_http_version 1.0 (1.29.7 전의 기본값)"},
                {"/old-ka/", "proxy_http_version 1.0 + upstream keepalive 8"},
                {"/ka/", "keepalive 8 + proxy_http_version 1.1 + Connection \"\""},
            };
            for (String[] c : cases) {
                ProxyApp.REMOTE_PORTS.clear();
                for (int i = 0; i < 20; i++) curl(NGINX + c[0] + "port");
                TreeSet<Integer> ports = new TreeSet<>(ProxyApp.REMOTE_PORTS);
                title(c[1]);
                System.out.println("  요청 20개 → 앱이 본 원격 포트(연결) " + ports.size() + "개 " + head(ports, 5));
            }
            title("끝난 뒤 앱(18361) 쪽에 열려 있는 연결 (lsof ESTABLISHED)");
            System.out.print(
                    sh(
                            "sh",
                            "-c",
                            "lsof -nP -iTCP:18361 -sTCP:ESTABLISHED | awk '$9 ~ /^127.0.0.1:18361->/ {print \"  \" $9}' | sort"));
            title("nginx 컨테이너 안에서 본 연결 (netstat, 18361 쪽)");
            System.out.print(
                    sh("docker", "exec", "proxy-nginx", "sh", "-c", "netstat -tn 2>/dev/null | grep 18361 || true"));
            List<String> last = nginxAccessTail(1);
            System.out.println("  마지막 access 줄: " + (last.isEmpty() ? "-" : last.get(0)));
        }
        try (var raw = new RawBackend(18366)) {
            ProxyApp.logArrivals = false;
            title("nginx 가 upstream 에 보낸 요청 줄 · 헤더 (RawBackend /echo 가 받은 그대로)");
            System.out.println("  -- 기본값(/raw/echo)");
            curl(NGINX + "/raw/echo").body.lines().forEach(l -> System.out.println("    " + l));
            System.out.println("  -- proxy_http_version 1.0 (/old-raw/echo)");
            curl(NGINX + "/old-raw/echo").body.lines().forEach(l -> System.out.println("    " + l));
        }
    }

    static String head(TreeSet<Integer> ports, int n) {
        List<Integer> l = new ArrayList<>(ports);
        return (l.size() <= n ? l : l.subList(0, n)) + (l.size() > n ? " …" : "");
    }

    // ---- 8절 ---------------------------------------------------------------
    static void body() throws Exception {
        Path mib = file("1MiB.bin", 1_048_576);
        Path mib1 = file("1MiB+1.bin", 1_048_577);
        Path two = file("2MiB.bin", 2_097_152);
        try (var app = ProxyApp.start(18361)) {
            proxy("nginx");
            resetClock();
            Object[][] cases = {
                {"nginx 기본 → /upload 1MiB(1048576B)", NGINX + "/upload", mib, false},
                {"nginx 기본 → /upload 1MiB+1B", NGINX + "/upload", mib1, false},
                {"nginx 기본 → /upload 2MiB", NGINX + "/upload", two, false},
                {"nginx 20m  → /upload 2MiB", NGINX + "/big/upload", two, false},
                {"nginx 20m  → /multipart 2MiB 파일", NGINX + "/big/multipart", two, true},
                {"nginx 기본 → /multipart 2MiB 파일", NGINX + "/multipart", two, true},
                {"앱 직접    → /multipart 2MiB 파일", APP + "/multipart", two, true},
                {"앱 직접    → /multipart 1MiB(1048576B) 파일", APP + "/multipart", mib, true},
                {"앱 직접    → /multipart 1MiB+1B 파일", APP + "/multipart", mib1, true},
            };
            title("Spring 의 1MB 는 몇 바이트인가 — DataSize.parse(\"1MB\").toBytes()");
            System.out.println(
                    "  " + org.springframework.util.unit.DataSize.parse("1MB").toBytes());
            for (Object[] c : cases) {
                title((String) c[0]);
                int before = ProxyApp.arrived(18361);
                Path f = (Path) c[2];
                Result r = (Boolean) c[3]
                        ? curl("-F", "file=@" + f, (String) c[1])
                        : curl("--data-binary", "@" + f, "-H", "Content-Type: application/octet-stream", (String) c[1]);
                show(r);
                Thread.sleep(200);
                log("앱에 도착한 요청 " + (ProxyApp.arrived(18361) - before) + "개");
                nginxLogs();
            }
            title("curl -v 로 본 2MiB 업로드(nginx 기본) — 보낸 Expect · 받은 상태 줄");
            System.out.print(
                    sh(
                            "sh",
                            "-c",
                            "curl -sv -o /dev/null --data-binary @" + two
                                    + " -H 'Content-Type: application/octet-stream' " + NGINX
                                    + "/upload 2>&1 | grep -E '^> (POST|Content-Length|Expect)|^< HTTP|^\\* (upload|Done|We are)' | tr -d '\\r'"));
        }
    }

    static Path file(String name, int size) throws IOException {
        Path p = WORK.resolve(name).toAbsolutePath();
        if (!Files.exists(p) || Files.size(p) != size) Files.write(p, new byte[size]);
        return p;
    }

    // ---- 9절 ---------------------------------------------------------------
    static void reload() throws Exception {
        try (var app = ProxyApp.start(18361)) {
            proxy("nginx");
            resetClock();
            title("긴 요청(5초) 도중에 nginx -s reload");
            CompletableFuture<Result> longReq = CompletableFuture.supplyAsync(() -> curl(NGINX + "/work?ms=5000"));
            Thread.sleep(1000);
            log("reload 전 프로세스:\n" + ps());
            log("nginx -s reload → "
                    + sh("docker", "exec", "proxy-nginx", "nginx", "-s", "reload")
                            .strip());
            Thread.sleep(500);
            log("reload 직후 프로세스:\n" + ps());
            show(curl(NGINX + "/count"));
            Result r = longReq.get();
            log("긴 요청 결과");
            show(r);
            Thread.sleep(500);
            log("긴 요청이 끝난 뒤 프로세스:\n" + ps());
            nginxLogs();
            resetClock();
            title("(2) 긴 요청 5초 · 15초 도중에 docker restart proxy-nginx (stop 한도 기본 10초)");
            log("이미지의 StopSignal: "
                    + sh("docker", "inspect", "-f", "{{.Config.StopSignal}}", "proxy-nginx")
                            .strip());
            CompletableFuture<Result> r5 = CompletableFuture.supplyAsync(() -> curl(NGINX + "/work?ms=5000"));
            CompletableFuture<Result> r15 = CompletableFuture.supplyAsync(() -> curl(NGINX + "/work?ms=15000"));
            Thread.sleep(1000);
            log("docker restart 시작");
            sh("docker", "restart", "proxy-nginx");
            log("docker restart 끝");
            log("5초 요청 결과");
            show(r5.get());
            log("15초 요청 결과");
            show(r15.get());
            Thread.sleep(500);
        }
    }

    static String ps() {
        return sh("docker", "exec", "proxy-nginx", "ps", "-o", "pid,args")
                .lines()
                .filter(l -> l.contains("nginx"))
                .map(l -> "    " + l.strip())
                .reduce((x, y) -> x + "\n" + y)
                .orElse("");
    }

    static void restart() throws Exception {
        proxy("nginx");
        for (String mode : List.of("graceful", "immediate")) {
            var app = ProxyApp.start(
                    18361,
                    "server.shutdown=" + mode,
                    "logging.level.org.springframework.boot.web.embedded.tomcat=info");
            ProxyApp.logArrivals = false;
            resetClock();
            title("server.shutdown=" + mode + " — 긴 요청 3초 도중 앱을 끄고, 2초 뒤 다시 켠다");
            CompletableFuture<Result> longReq = CompletableFuture.supplyAsync(() -> curl(NGINX + "/work?ms=3000"));
            List<String> probes = new ArrayList<>();
            CompletableFuture<Void> prober = CompletableFuture.runAsync(() -> {
                long end = System.nanoTime() + 7_000_000_000L;
                while (System.nanoTime() < end) {
                    double at = (System.nanoTime() - t0) / 1e9;
                    Result r = curl("-m", "3", NGINX + "/whoami");
                    probes.add(String.format("%.2f %s %.2f", at, r.code, r.time));
                    sleep(250);
                }
            });
            Thread.sleep(1000);
            log("앱 종료 시작 (context.close)");
            app.close();
            log("앱 종료 끝");
            Thread.sleep(2000);
            log("앱 다시 시작");
            app = ProxyApp.start(18361, "server.shutdown=" + mode);
            log("앱 다시 뜸");
            prober.get();
            log("긴 요청 결과");
            show(longReq.get());
            log("0.25초마다 보낸 짧은 요청(보낸 시각 · 코드 · 걸린 초), 같은 코드는 묶음:");
            printRuns(probes);
            nginxLogs();
            app.close();
        }
    }

    /** "시각 코드 걸린시간" 목록에서 같은 코드가 이어지는 구간을 한 줄로 */
    static void printRuns(List<String> probes) {
        String prev = null;
        String first = null, lastT = null;
        double maxT = 0;
        int n = 0;
        for (String p : probes) {
            String[] f = p.split(" ");
            if (!f[1].equals(prev)) {
                if (prev != null) runLine(first, lastT, prev, n, maxT);
                prev = f[1];
                first = f[0];
                n = 0;
                maxT = 0;
            }
            lastT = f[0];
            n++;
            maxT = Math.max(maxT, Double.parseDouble(f[2]));
        }
        if (prev != null) runLine(first, lastT, prev, n, maxT);
    }

    static void runLine(String from, String to, String code, int n, double maxT) {
        System.out.printf("    +%ss ~ +%ss  %s ×%d  (가장 오래 걸린 것 %.2fs)%n", from, to, code, n, maxT);
    }

    // ---- 10절 ---------------------------------------------------------------
    static void caddy() throws Exception {
        try (var app = ProxyApp.start(18361);
                var b = ProxyApp.start(18362);
                var a = new RawBackend(18366)) {
            ProxyApp bApp = b.getBean(ProxyApp.class);
            proxy("caddy");
            resetClock();
            title("(1) 백엔드가 꺼져 있다");
            show(curl(CADDY + "/off/whoami"));
            caddyLogs();
            title("(2) 꺼진 A 다음에 살아 있는 B (lb_policy first, 그 밖은 기본값)");
            show(curl(CADDY + "/off2/whoami"));
            caddyLogs();
            title("(3) 앱이 4초 걸린다 — response_header_timeout 2s");
            show(curl(CADDY + "/t2/work?ms=4000"));
            Thread.sleep(2500);
            caddyLogs();
            for (String p : List.of("close", "reset", "half")) {
                title("(4) 백엔드가 처리 중 끊는다 — /" + p);
                show(curl(CADDY + "/raw/" + p));
                caddyLogs();
            }
            ProxyApp.logArrivals = false;
            title("(5) X-Forwarded-For — 앱은 forward-headers-strategy=none");
            row("Caddy 기본, X-Forwarded-For 없음", curl(CADDY + "/whoami").body);
            row("Caddy 기본, 위조 1.2.3.4", curl("-H", "X-Forwarded-For: 1.2.3.4", CADDY + "/whoami").body);
            row(
                    "trusted_proxies private_ranges, 위조 1.2.3.4",
                    curl("-H", "X-Forwarded-For: 1.2.3.4", CADDY_TRUST + "/whoami").body);
            ProxyApp.logArrivals = true;
            title("(6) 업로드 2MiB (크기 제한 설정 없음)");
            show(curl(
                    "--data-binary",
                    "@" + file("2MiB.bin", 2_097_152),
                    "-H",
                    "Content-Type: application/octet-stream",
                    CADDY + "/upload"));
            caddyLogs();
            String[][] cases = {
                {"(7) GET  /retry/count (기본값)", "GET", "/retry/count"},
                {"(7) POST /retry/count (기본값)", "POST", "/retry/count"},
                {"(7) GET  /retry1/count (lb_retries 1)", "GET", "/retry1/count"},
                {"(7) POST /retry1/count (lb_retries 1)", "POST", "/retry1/count"},
                {"(7) GET  /retry2/count (lb_retries 1 + fail_duration 1s)", "GET", "/retry2/count"},
                {"(7) POST /retry2/count (lb_retries 1 + fail_duration 1s)", "POST", "/retry2/count"},
                {"(8) GET  /off2r/count — 꺼진 A + B (lb_retries 1)", "GET", "/off2r/count"},
                {"(8) POST /off2r/count — 꺼진 A + B (lb_retries 1)", "POST", "/off2r/count"},
                {"(8) GET  /off2rf/count — 꺼진 A + B (lb_retries 1 + fail_duration 1s)", "GET", "/off2rf/count"},
                {"(8) POST /off2rf/count — 꺼진 A + B (lb_retries 1 + fail_duration 1s)", "POST", "/off2rf/count"},
            };
            for (String[] c : cases) {
                Thread.sleep(1500); // fail_duration 1s 가 풀리도록
                title(c[0]);
                int a0 = a.count.get(), b0 = bApp.count();
                show(c[1].equals("GET") ? curl(CADDY + c[2]) : curl("-X", c[1], "-d", "x=1", CADDY + c[2]));
                Thread.sleep(200);
                log("처리 횟수: A(끊는 서버) +" + (a.count.get() - a0) + " · B(Spring) +" + (bApp.count() - b0));
                caddyLogs();
            }
        }
    }

    static void waitDefaults() throws Exception {
        try (var app = ProxyApp.start(18361)) {
            proxy("nginx");
            proxy("caddy");
            resetClock();
            title("앱이 65초 걸리는 요청을 nginx · Caddy 기본값으로 동시에");
            var n = CompletableFuture.supplyAsync(() -> curl(NGINX + "/work?ms=65000"));
            var c = CompletableFuture.supplyAsync(() -> curl(CADDY + "/work?ms=65000"));
            Result rn = n.get();
            log("nginx 쪽 결과");
            show(rn);
            Result rc = c.get();
            log("Caddy 쪽 결과");
            show(rc);
            Thread.sleep(500);
            nginxLogs();
            caddyLogs();
        }
    }

    static void serve(String[] args) throws Exception {
        List<String> props = new ArrayList<>();
        for (String a : args) if (a.startsWith("--") && !a.startsWith("--proxy.")) props.add(a.substring(2));
        try (var app = ProxyApp.start(18361, props.toArray(String[]::new));
                var raw = new RawBackend(18366)) {
            proxy("nginx");
            System.out.println("앱 127.0.0.1:18361 " + props + " · 끊는 백엔드 127.0.0.1:18366 · nginx 127.0.0.1:18360");
            System.out.println("다른 터미널에서 curl 한다. 끝내려면 이 터미널에서 Enter");
            System.in.read();
        }
    }

    // ---- 도구 ----------------------------------------------------------------
    record Result(String code, double time, String body, int exit, String err) {}

    static void show(Result r) {
        String b = r.body.replace("\r", "").strip().replace("\n", " ⏎ ");
        if (b.length() > 60) b = b.substring(0, 60) + "…";
        log("curl → " + r.code + " (" + String.format("%.2f", r.time) + "s)"
                + (r.exit != 0 ? " curl exit " + r.exit + " " + r.err.strip() : "")
                + (b.isEmpty() ? "" : " 본문: " + b));
    }

    static final String MARK = "\n@@@";

    static Result curl(String... args) {
        List<String> cmd = new ArrayList<>(List.of("curl", "-s", "-S", "-w", MARK + "%{http_code} %{time_total}"));
        cmd.addAll(List.of(args));
        try {
            Process p = new ProcessBuilder(cmd).start();
            CompletableFuture<String> err = CompletableFuture.supplyAsync(() -> read(p.getErrorStream()));
            String out = read(p.getInputStream());
            int exit = p.waitFor();
            int i = out.lastIndexOf(MARK);
            String body = i >= 0 ? out.substring(0, i) : out;
            String[] w =
                    (i >= 0 ? out.substring(i + MARK.length()) : "000 0").trim().split(" ");
            return new Result(w[0], Double.parseDouble(w[1]), body, exit, err.get());
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    static String header(String url, String name, String... extra) {
        List<String> cmd = new ArrayList<>(List.of("curl", "-s", "-o", "/dev/null", "-D", "-"));
        cmd.addAll(List.of(extra));
        cmd.add(url);
        String out = sh(cmd.toArray(String[]::new));
        return out.lines()
                .filter(l -> l.toLowerCase().startsWith(name.toLowerCase() + ":"))
                .findFirst()
                .orElse(out.lines().findFirst().orElse("(응답 없음)"))
                .strip();
    }

    static String read(java.io.InputStream in) {
        try {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }

    static String sh(String... cmd) {
        try {
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            String out = read(p.getInputStream());
            p.waitFor();
            return out;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** run-proxy.sh 로 컨테이너를 띄우고 응답할 때까지 기다린다 */
    static void proxy(String kind) {
        System.out.print(sh(DIR.resolve("run-proxy.sh").toString(), kind));
        String url = kind.equals("nginx") ? NGINX : CADDY;
        for (int i = 0; i < 100; i++) {
            Result r = curl("-o", "/dev/null", "-m", "1", url + "/off/");
            if (!r.code.equals("000")) break;
            sleep(100);
        }
        seen.keySet().removeIf(k -> k.startsWith("proxy-" + kind));
        sleep(200);
        // 준비 확인 요청이 남긴 로그 줄은 건너뛴다
        logLines("proxy-" + kind, true);
        logLines("proxy-" + kind, false);
    }

    static final Map<String, Integer> seen = new HashMap<>();

    /** 컨테이너 로그(stdout 또는 stderr)에서 지난번 뒤로 새로 생긴 줄 */
    static List<String> logLines(String name, boolean stdout) {
        try {
            Process p = new ProcessBuilder("docker", "logs", name)
                    .redirectOutput(stdout ? ProcessBuilder.Redirect.PIPE : ProcessBuilder.Redirect.DISCARD)
                    .redirectError(stdout ? ProcessBuilder.Redirect.DISCARD : ProcessBuilder.Redirect.PIPE)
                    .start();
            String out = read(stdout ? p.getInputStream() : p.getErrorStream());
            p.waitFor();
            List<String> all = out.lines().toList();
            String key = name + stdout;
            int from = seen.getOrDefault(key, 0);
            seen.put(key, all.size());
            return from >= all.size() ? List.of() : all.subList(from, all.size());
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    static List<String> nginxAccessTail(int n) {
        List<String> l = logLines("proxy-nginx", true);
        return l.size() <= n ? l : l.subList(l.size() - n, l.size());
    }

    static void nginxLogs() {
        sleep(100);
        for (String l : logLines("proxy-nginx", true)) System.out.println("  access| " + l);
        for (String l : logLines("proxy-nginx", false)) {
            if (l.contains("docker-entrypoint") || l.contains("10-listen") || l.contains("20-envsubst")) continue;
            System.out.println("  error | " + l);
        }
    }

    static final Pattern JSON_FIELD =
            Pattern.compile("\"(level|msg|error|status|duration|upstream)\":(\"[^\"]*\"|[0-9.]+)");

    static void caddyLogs() {
        sleep(100);
        for (String l : logLines("proxy-caddy", false)) {
            if (!l.startsWith("{") || l.contains("\"logger\":\"admin") || l.contains("\"logger\":\"tls")) continue;
            if (!l.contains("\"logger\":\"http")) continue;
            Matcher m = JSON_FIELD.matcher(l);
            StringBuilder sb = new StringBuilder();
            while (m.find())
                sb.append(m.group(1)).append('=').append(m.group(2)).append(' ');
            System.out.println("  caddy | " + sb.toString().strip());
        }
    }
}
