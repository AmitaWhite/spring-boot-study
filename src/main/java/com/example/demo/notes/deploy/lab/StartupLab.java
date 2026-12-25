package com.example.demo.notes.deploy.lab;

import com.example.demo.notes.deploy.common.Opt;
import com.example.demo.notes.deploy.common.Proc;
import com.example.demo.notes.deploy.common.Raw;
import com.example.demo.notes.deploy.common.Res;
import com.example.demo.notes.deploy.common.Text;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * B1 · B2. 레포 앱(DemoApplication)의 시작 시간 — 어디서 어디까지이고, 무엇으로 얼마나 줄고, 대가는 뭔가.
 *
 * bootJar 로 만든 jar 를 그대로 띄운다. 조건을 라운드마다 번갈아 돌리고 첫 라운드는 버린다(데우기).
 * 측정 중에는 학습용 DispatcherServlet TRACE 로그만 INFO 로 낮춘다(요청마다 로그가 쏟아져 첫 요청을 부풀림).
 */
public final class StartupLab {

    private StartupLab() {}

    static final Path JAR = Path.of("build", "libs", "demo-0.0.1-SNAPSHOT.jar").toAbsolutePath();
    static final Path APP = Target.ROOT.resolve("app");
    static final Path XJAR = APP.resolve("demo-0.0.1-SNAPSHOT.jar");
    static final Path JSA = Target.ROOT.resolve("app.jsa");
    static final Pattern STARTED =
            Pattern.compile("Started DemoApplication in ([0-9.]+) seconds \\(process running for ([0-9.]+)\\)");

    record Cond(String name, String ko, List<String> jvm, Path jar, List<String> app, boolean tcp) {}

    static List<Cond> conds() {
        List<String> lazy = List.of("--spring.main.lazy-initialization=true");
        List<String> cds = List.of("-XX:SharedArchiveFile=" + JSA);
        return List.of(
                new Cond("fat", "fat jar 그대로", List.of(), JAR, List.of(), false),
                new Cond("extracted", "추출한 jar (기준)", List.of(), XJAR, List.of(), false),
                new Cond("tcp", "추출 · 포트만 확인", List.of(), XJAR, List.of(), true),
                new Cond("cds", "+ AppCDS", cds, XJAR, List.of(), false),
                new Cond("lazy", "+ lazy 초기화", List.of(), XJAR, lazy, false),
                new Cond("cds-lazy", "+ AppCDS + lazy", cds, XJAR, lazy, false),
                new Cond("c1", "+ C1만 (Tiered=1)", List.of("-XX:TieredStopAtLevel=1"), XJAR, List.of(), false));
    }

    static List<String> appArgs(int port) {
        return List.of(
                "--server.port=" + port,
                "--management.endpoint.health.probes.enabled=true",
                "--logging.level.org.springframework.web.servlet.DispatcherServlet=INFO");
    }

    static final class R {
        String cond;
        int round;
        double port;
        double ready;
        double started;
        double jvmUp;
        double firstGreet;
        double firstHealth;
        double steady;
        double rps;
        double rssMb;
        int coffeeInserts;
        double firstProbe = Double.NaN;
        String prev = "-";
        String note = "";
    }

    public static void run(Opt opt) throws Exception {
        int reps = opt.i("reps", 10);
        int fatReps = opt.i("fatreps", reps);
        int restMs = opt.i("rest", 2000);
        int tput = opt.i("tput", 5);
        prepare();
        List<Cond> cs = conds();
        if (opt.has("only")) {
            List<String> only = List.of(opt.str("only", "").split(","));
            cs = cs.stream().filter(c -> only.contains(c.name)).toList();
        }
        Map<String, List<R>> all = new LinkedHashMap<>();
        cs.forEach(c -> all.put(c.name, new ArrayList<>()));
        Path tsv = Target.ROOT.resolve("startup-runs.tsv");
        List<String> rows = new ArrayList<>();
        rows.add("round\tcond\tport\tready\tstarted\tjvmUp\tfirstGreet\tfirstHealth\tsteady\trps\trssMb\tcoffee"
                + "\tfirstProbe\tprev\tnote");
        System.out.println("B2. 시작 매트릭스 — 라운드 " + (reps + 1) + "개(첫 라운드 버림)");
        System.out.println("    라운드마다 조건 순서를 섞음(시드 고정), 실행 사이 " + restMs / 1000.0 + "초 쉼");
        String prev = "-";
        for (int round = 0; round <= reps; round++) {
            StringBuilder line = new StringBuilder("  라운드 " + round + ":");
            List<Cond> order = new ArrayList<>(cs);
            java.util.Collections.shuffle(order, new java.util.Random(29L * 1000 + round));
            for (int i = 0; i < order.size(); i++) {
                Cond c = order.get(i);
                if (c.name.equals("fat") && round > fatReps) {
                    continue;
                }
                Proc.sleep(restMs);
                R r = onceRetry(c, round, tput);
                r.prev = prev;
                prev = c.name;
                if (round > 0) {
                    all.get(c.name).add(r);
                }
                rows.add(round + "\t" + c.name + "\t" + r.port + "\t" + r.ready + "\t" + r.started + "\t" + r.jvmUp
                        + "\t" + r.firstGreet + "\t" + r.firstHealth + "\t" + r.steady + "\t" + r.rps + "\t"
                        + r.rssMb + "\t" + r.coffeeInserts + "\t" + r.firstProbe + "\t" + r.prev + "\t" + r.note);
                String sn = switch (c.name) {
                    case "extracted" -> "ext";
                    case "cds-lazy" -> "cds+l";
                    default -> c.name;
                };
                line.append(String.format(" %s %.2f", sn, c.tcp ? r.port : r.ready));
            }
            System.out.println(line);
            Files.write(tsv, rows);
        }
        System.out.println();
        System.out.println("① 시간 (초, 프로세스 spawn 부터) — 중앙값 (최소~최대)");
        System.out.println(Text.pad("조건", 24) + Text.pad("포트 열림", 18) + Text.pad("Started 로그", 18) + "ready");
        for (Cond c : cs) {
            List<R> rs = all.get(c.name);
            System.out.println(Text.pad(c.ko, 24)
                    + Text.pad(Text.mmm(col(rs, x -> x.port), 2), 18)
                    + Text.pad(Text.mmm(col(rs, x -> x.jvmUp), 2), 18)
                    + (c.tcp ? "-" : Text.mmm(col(rs, x -> x.ready), 2)));
        }
        System.out.println("  Started 로그 = \"process running for\" 값(JVM 이 뜬 뒤부터).");
        System.out.println("  포트 · ready 는 바깥 시계.");
        System.out.println();
        System.out.println("② 첫 요청과 대가 — 중앙값");
        System.out.println(Text.pad("조건", 22) + "첫 탐침 첫 greet 첫 health 2~21번 처리량  RSS  커피");
        System.out.println(Text.pad("", 22) + "   (ms)    (ms)      (ms)   (ms) (건/초) (MB)  적재");
        for (Cond c : cs) {
            List<R> rs = all.get(c.name);
            System.out.println(Text.pad(c.ko, 22)
                    + Text.rpad(c.tcp ? "-" : String.format("%.0f", Text.median(col(rs, x -> x.firstProbe))), 7)
                    + Text.rpad(String.format("%.0f", Text.median(col(rs, x -> x.firstGreet))), 8)
                    + Text.rpad(c.tcp ? "-" : String.format("%.0f", Text.median(col(rs, x -> x.firstHealth))), 10)
                    + Text.rpad(c.tcp ? "-" : String.format("%.1f", Text.median(col(rs, x -> x.steady))), 7)
                    + Text.rpad(c.tcp ? "-" : String.format("%.0f", Text.median(col(rs, x -> x.rps))), 7)
                    + Text.rpad(c.tcp ? "-" : String.format("%.0f", Text.median(col(rs, x -> x.rssMb))), 5)
                    + Text.rpad(
                            rs.stream().allMatch(x -> x.coffeeInserts > 0)
                                    ? "함"
                                    : rs.stream().noneMatch(x -> x.coffeeInserts > 0) ? "안 함" : "섞임",
                            6));
        }
        System.out.println("  첫 탐침 = 거절되지 않은 첫 readiness 요청 = 앱이 받은 첫 HTTP 요청.");
        System.out.println("  첫 greet = ready 직후 첫 GET /greeting (포트만 확인 조건은 포트가 열린 직후).");
        System.out.println("  첫 health = 첫 GET /actuator/health (DB 확인 포함).");
        System.out.println("  2~21번 = 그 뒤 /greeting 20번.");
        System.out.println("  처리량 = keep-alive 연결 4개로 " + tput + "초 동안 /greeting. RSS = ready 1초 뒤.");
        System.out.println("  커피 적재 = DataLoader(@PostConstruct)가 INSERT 를 했는가.");
        System.out.println("  각 회차 값: " + Target.ROOT.relativize(tsv) + " (build/deploy-lab 기준)");
        if (all.containsKey("extracted")) {
            System.out.println();
            System.out.println("③ 같은 라운드의 추출한 jar 와 비교 — ready (포트만 확인은 포트)");
            List<R> base = all.get("extracted");
            for (Cond c : cs) {
                if (c.name.equals("extracted")) {
                    continue;
                }
                List<Double> d = new ArrayList<>();
                int faster = 0;
                for (R x : all.get(c.name)) {
                    for (R b0 : base) {
                        if (b0.round == x.round) {
                            double v = c.tcp ? x.port - b0.port : x.ready - b0.ready;
                            d.add(v);
                            if (v < 0) {
                                faster++;
                            }
                        }
                    }
                }
                List<Double> pct = new ArrayList<>();
                for (R x : all.get(c.name)) {
                    for (R b0 : base) {
                        if (b0.round == x.round) {
                            pct.add(100 * (c.tcp ? (x.port - b0.port) / b0.port : (x.ready - b0.ready) / b0.ready));
                        }
                    }
                }
                System.out.println("  " + Text.pad(c.ko, 22)
                        + String.format(
                                "%+.2f초 (%+.0f%%, %+.0f ~ %+.0f%%)  빠른 회차 %d/%d",
                                Text.median(d), Text.median(pct), Text.min(pct), Text.max(pct), faster, d.size()));
            }
        }
    }

    interface F {
        double get(R r);
    }

    static List<Double> col(List<R> rs, F f) {
        List<Double> out = new ArrayList<>();
        for (R r : rs) {
            double v = f.get(r);
            if (!Double.isNaN(v)) {
                out.add(v);
            }
        }
        return out;
    }

    /** jar 를 풀고 CDS 아카이브를 만든다 (이미 있고 jar 보다 새로우면 그대로 쓴다). */
    static void prepare() throws Exception {
        if (!Files.exists(JAR)) {
            throw new IllegalStateException("먼저 ./gradlew bootJar 로 " + JAR + " 를 만든다");
        }
        if (!Files.exists(XJAR) || Files.getLastModifiedTime(XJAR).compareTo(Files.getLastModifiedTime(JAR)) < 0) {
            Target.wipe(APP);
            long t0 = System.nanoTime();
            Proc p = Proc.start(
                    List.of(
                            Proc.java(),
                            "-Djarmode=tools",
                            "-jar",
                            JAR.toString(),
                            "extract",
                            "--destination",
                            APP.toString()),
                    Target.ROOT.resolve("logs/extract.log"));
            int code = p.waitExit(120_000);
            System.out.printf("jar 풀기: 코드 %d, %.1f초%n", code, (System.nanoTime() - t0) / 1e9);
            Files.deleteIfExists(JSA);
        }
        if (!Files.exists(JSA)) {
            long t0 = System.nanoTime();
            List<String> cmd = new ArrayList<>(List.of(
                    Proc.java(),
                    "-XX:ArchiveClassesAtExit=" + JSA,
                    "-Dspring.context.exit=onRefresh",
                    "-jar",
                    XJAR.toString()));
            cmd.addAll(appArgs(Proc.freePort()));
            Proc p = Proc.start(cmd, Target.ROOT.resolve("logs/cds-train.log"));
            int code = p.waitExit(180_000);
            System.out.printf(
                    "CDS 학습 실행: 코드 %d, %.1f초, 아카이브 %.1fMB%n",
                    code, (System.nanoTime() - t0) / 1e9, Files.size(JSA) / 1048576.0);
        }
        // 아카이브를 실제로 쓰는지: -Xshare:on 이면 못 쓸 때 JVM 이 바로 실패한다
        List<String> v = new ArrayList<>(List.of(
                Proc.java(),
                "-Xshare:on",
                "-XX:SharedArchiveFile=" + JSA,
                "-Dspring.context.exit=onRefresh",
                "-jar",
                XJAR.toString()));
        v.addAll(appArgs(Proc.freePort()));
        Proc p = Proc.start(v, Target.ROOT.resolve("logs/cds-verify.log"));
        int code = p.waitExit(180_000);
        System.out.println("CDS 확인(-Xshare:on): 코드 " + code + (code == 0 ? " — 아카이브를 쓴다" : " — 못 씀!"));
        System.out.println("CDS 아카이브: " + String.format("%.1fMB", Files.size(JSA) / 1048576.0));
    }

    /** 고른 포트를 그새 다른 연결이 가져가 "already in use" 로 못 뜨면 새 포트로 다시 (최대 3번). */
    static R onceRetry(Cond c, int round, int tput) throws IOException {
        for (int attempt = 1; ; attempt++) {
            try {
                return once(c, round, tput);
            } catch (IllegalStateException e) {
                Path log = Target.ROOT.resolve("logs/startup-" + c.name + "-" + round + ".log");
                boolean busy = Files.exists(log) && Files.readString(log).contains("was already in use");
                if (!busy || attempt == 3) {
                    throw e;
                }
                System.out.println("    (" + c.name + " 라운드 " + round + ": 포트가 이미 쓰여 다시 띄움)");
                Proc.sleep(1000);
            }
        }
    }

    static R once(Cond c, int round, int tput) throws IOException {
        int port = Proc.freePort();
        List<String> cmd = new ArrayList<>();
        cmd.add(Proc.java());
        cmd.addAll(c.jvm);
        cmd.add("-jar");
        cmd.add(c.jar.toString());
        cmd.addAll(appArgs(port));
        cmd.addAll(c.app);
        Proc p = Proc.start(cmd, Target.ROOT.resolve("logs/startup-" + c.name + "-" + round + ".log"));
        R r = new R();
        r.cond = c.name;
        r.round = round;
        r.ready = Double.NaN;
        r.firstHealth = Double.NaN;
        r.steady = Double.NaN;
        r.rps = Double.NaN;
        r.rssMb = Double.NaN;
        long t0 = p.spawnNanos;
        long deadline = System.nanoTime() + 90_000_000_000L;
        try {
            if (c.tcp) {
                while (!Raw.canConnect(port, 200)) {
                    if (System.nanoTime() > deadline || !p.p.isAlive()) {
                        throw new IllegalStateException("포트가 안 열림: " + p.log);
                    }
                    Proc.sleep(10);
                }
                r.port = (System.nanoTime() - t0) / 1e9;
                Raw.Reply g = Raw.once(port, "GET", "/greeting", 60_000);
                r.firstGreet = g.nanos() / 1e6;
                if (g.res() != Res.OK) {
                    r.note = "첫 greet " + g.res().ko + " " + g.status();
                }
                p.waitLog("Started DemoApplication", 60_000);
            } else {
                r.port = Double.NaN;
                while (true) {
                    long ts = System.nanoTime();
                    Raw.Reply h = Raw.once(port, "GET", "/actuator/health/readiness", 5000);
                    if (h.res() != Res.REFUSED && Double.isNaN(r.port)) {
                        r.port = (ts - t0) / 1e9;
                        r.firstProbe = h.nanos() / 1e6;
                    }
                    if (h.res() == Res.OK) {
                        r.ready = (System.nanoTime() - t0) / 1e9;
                        break;
                    }
                    if (System.nanoTime() > deadline || !p.p.isAlive()) {
                        throw new IllegalStateException("ready 가 안 됨: " + p.log);
                    }
                    Proc.sleep(10);
                }
                Raw.Reply g = Raw.once(port, "GET", "/greeting", 30_000);
                r.firstGreet = g.nanos() / 1e6;
                Raw.Reply h = Raw.once(port, "GET", "/actuator/health", 30_000);
                r.firstHealth = h.nanos() / 1e6;
                if (g.res() != Res.OK || h.res() != Res.OK) {
                    r.note = "첫 요청 실패 " + g.status() + "/" + h.status();
                }
                List<Double> lat = new ArrayList<>();
                for (int i = 0; i < 20; i++) {
                    lat.add(Raw.once(port, "GET", "/greeting", 30_000).nanos() / 1e6);
                }
                r.steady = Text.median(lat);
                long sinceReady = (System.nanoTime() - t0) / 1_000_000 - (long) (r.ready * 1000);
                if (sinceReady < 1000) {
                    Proc.sleep(1000 - sinceReady);
                }
                r.rssMb = p.rssKb() / 1024.0;
                r.rps = throughput(port, tput);
            }
            Matcher m = STARTED.matcher(p.text());
            if (m.find()) {
                r.started = Double.parseDouble(m.group(1));
                r.jvmUp = Double.parseDouble(m.group(2));
            } else {
                r.started = Double.NaN;
                r.jvmUp = Double.NaN;
            }
            r.coffeeInserts = p.count("insert into coffee");
        } finally {
            p.term();
            if (p.waitExit(30_000) == -1) {
                p.kill();
                p.waitExit(10_000);
            }
        }
        return r;
    }

    /** keep-alive 연결 4개로 sec 초 동안 GET /greeting 을 쉬지 않고 → 초당 성공 건수. */
    static double throughput(int port, int sec) {
        AtomicInteger ok = new AtomicInteger();
        AtomicBoolean go = new AtomicBoolean(true);
        List<Thread> ts = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            ts.add(Thread.ofPlatform().start(() -> {
                Raw.Conn c = new Raw.Conn(port);
                while (go.get()) {
                    if (c.send("GET", "/greeting", 5000).res() == Res.OK) {
                        ok.incrementAndGet();
                    }
                }
                c.close();
            }));
        }
        Proc.sleep(sec * 1000L);
        go.set(false);
        for (Thread t : ts) {
            try {
                t.join(10_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        return ok.get() / (double) sec;
    }

    /**
     * B3. C1 만 쓰면(TieredStopAtLevel=1) 처리량이 언제부터 뒤지나.
     * ready 뒤 sec 초 동안 keep-alive 연결 4개로 /greeting 을 보내고 5초 구간마다 처리량을 찍는다.
     */
    public static void jit(Opt opt) throws Exception {
        int reps = opt.i("reps", 3);
        int sec = opt.i("sec", 60);
        prepare();
        List<Cond> cs = conds().stream()
                .filter(c -> c.name.equals("extracted") || c.name.equals("c1"))
                .toList();
        Map<String, List<double[]>> all = new LinkedHashMap<>();
        System.out.println("B3. C1 만 쓰면 — ready 뒤 " + sec + "초 동안 처리량 (건/초, 5초 구간), " + reps + "회");
        List<String> tsv = new ArrayList<>();
        tsv.add("rep\tcond\torder\twindows");
        for (int r = 0; r < reps; r++) {
            List<Cond> order = new ArrayList<>(cs);
            if (r % 2 == 1) {
                java.util.Collections.reverse(order);
            }
            for (int oi = 0; oi < order.size(); oi++) {
                Cond c = order.get(oi);
                Proc.sleep(5000);
                int port = Proc.freePort();
                List<String> cmd = new ArrayList<>();
                cmd.add(Proc.java());
                cmd.addAll(c.jvm);
                cmd.add("-jar");
                cmd.add(c.jar.toString());
                cmd.addAll(appArgs(port));
                Proc p = Proc.start(cmd, Target.ROOT.resolve("logs/jit-" + c.name + "-" + r + ".log"));
                try {
                    while (Raw.once(port, "GET", "/actuator/health/readiness", 5000)
                                    .res()
                            != Res.OK) {
                        if (!p.p.isAlive()) {
                            throw new IllegalStateException("안 뜸: " + p.log);
                        }
                        Proc.sleep(10);
                    }
                    double[] w = windows(port, sec, 5);
                    all.computeIfAbsent(c.ko, k -> new ArrayList<>()).add(w);
                    StringBuilder ws = new StringBuilder();
                    for (double x : w) {
                        ws.append(String.format("%.0f ", x));
                    }
                    tsv.add(r + "\t" + c.name + "\t" + (oi + 1) + "\t"
                            + ws.toString().trim());
                    Files.write(Target.ROOT.resolve("jit-runs.tsv"), tsv);
                } finally {
                    p.term();
                    p.waitExit(30_000);
                }
            }
        }
        StringBuilder h = new StringBuilder(Text.pad("구간(초)", 8));
        for (int i = 0; i < sec / 5; i++) {
            h.append(Text.rpad(String.valueOf((i + 1) * 5), 6));
        }
        System.out.println(h);
        for (var e : all.entrySet()) {
            StringBuilder sb = new StringBuilder(Text.pad(e.getKey().startsWith("+") ? "C1 만" : "기준", 8));
            for (int i = 0; i < sec / 5; i++) {
                List<Double> xs = new ArrayList<>();
                for (double[] w : e.getValue()) {
                    xs.add(w[i]);
                }
                sb.append(Text.rpad(String.format("%.0f", Text.median(xs)), 6));
            }
            System.out.println(sb);
        }
        System.out.println("  값 = " + reps + "회 중앙값. 기준 = 추출한 jar, 기본 JIT(C1 → C2).");
        System.out.println("  회차마다 순서를 번갈아 돌림(짝수 회차 기준 먼저). 실행 사이 5초 쉼.");
        System.out.println("  20~60초 평균 (회차별):");
        for (var e : all.entrySet()) {
            StringBuilder sb = new StringBuilder("    " + Text.pad(e.getKey().startsWith("+") ? "C1 만" : "기준", 8));
            for (double[] w : e.getValue()) {
                double s = 0;
                int n = 0;
                for (int i = 3; i < w.length; i++) {
                    s += w[i];
                    n++;
                }
                sb.append(Text.rpad(String.format("%.0f", s / n), 7));
            }
            System.out.println(sb);
        }
        System.out.println("  각 회차 구간 값: jit-runs.tsv (build/deploy-lab 기준)");
    }

    static double[] windows(int port, int sec, int win) {
        int n = sec / win;
        AtomicInteger ok = new AtomicInteger();
        AtomicBoolean go = new AtomicBoolean(true);
        List<Thread> ts = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            ts.add(Thread.ofPlatform().start(() -> {
                Raw.Conn c = new Raw.Conn(port);
                while (go.get()) {
                    if (c.send("GET", "/greeting", 5000).res() == Res.OK) {
                        ok.incrementAndGet();
                    }
                }
                c.close();
            }));
        }
        double[] out = new double[n];
        int prev = 0;
        long t0 = System.nanoTime();
        for (int i = 0; i < n; i++) {
            long until = t0 + (i + 1) * win * 1_000_000_000L;
            while (System.nanoTime() < until) {
                Proc.sleep(Math.max(1, (until - System.nanoTime()) / 1_000_000));
            }
            int now = ok.get();
            out[i] = (now - prev) / (double) win;
            prev = now;
        }
        go.set(false);
        for (Thread t : ts) {
            try {
                t.join(10_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        return out;
    }

    /** B1: JVM 만 · 스프링 내역. */
    public static void breakdown(Opt opt) throws Exception {
        int reps = opt.i("reps", 5);
        System.out.println("B1. 시작 내역");
        List<Double> hello = new ArrayList<>();
        for (int i = 0; i <= reps; i++) {
            Proc p = Proc.start(
                    List.of(
                            Proc.java(),
                            "-cp",
                            System.getProperty("java.class.path"),
                            "com.example.demo.notes.deploy.startup.Hello"),
                    Target.ROOT.resolve("logs/hello.log"));
            p.waitExit(30_000);
            double s = (System.nanoTime() - p.spawnNanos) / 1e9;
            if (i > 0) {
                hello.add(s);
            }
        }
        System.out.println("JVM 만 (main 하나 찍고 끝): " + Text.mmm(hello, 3) + "초, " + reps + "회");
        List<String> cmd = new ArrayList<>(List.of(
                Proc.java(),
                "-cp",
                System.getProperty("java.class.path"),
                "com.example.demo.notes.deploy.startup.StartupBreakdown"));
        cmd.addAll(appArgs(Proc.freePort()));
        for (int i = 0; i < 2; i++) { // 첫 번은 데우기
            Proc p = Proc.start(cmd, Target.ROOT.resolve("logs/breakdown.log"));
            p.waitExit(120_000);
            if (i == 0) {
                continue;
            }
            for (String l : p.lines()) {
                if (l.startsWith("BD ")) {
                    System.out.println(l.substring(3));
                }
            }
        }
    }
}
