package com.example.demo.notes.obs.http;

import com.example.demo.notes.obs.common.Opt;
import com.example.demo.notes.obs.common.Text;
import com.sun.net.httpserver.HttpServer;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.SplittableRandom;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * E7: 실제 Spring Boot 앱(ObsApp)을 조건마다 새로 띄우고 부하를 건다.
 *
 * <ol>
 * <li>워밍업: 닫힌 루프 (연결 16개) warm 초</li>
 * <li>열린 루프: 고정 속도 rate 건/초, open 초. 지연은 "보내려던 시각"부터 잰다. 서버 CPU · 할당 · GC 는 /stats 차이</li>
 * <li>포화: 닫힌 루프 (연결 16개) sat 초 → 초당 처리 건수</li>
 * </ol>
 *
 * 부하기는 같은 맥에서 돈다(코어를 나눠 쓴다). 그래서 주 지표는 "요청 하나에 서버가 쓴 CPU µs"이고,
 * 포화 처리량은 보조 지표다.
 */
public final class HttpLab {

    private HttpLab() {}

    static final PrintStream OUT = new PrintStream(System.out, true, StandardCharsets.UTF_8);

    /** 조건 이름 → 앱 실행 인자. 모두 Boot 의 기본 콘솔 로그를 쓰고, 앱 stdout 은 파일로 받는다. */
    static List<String> props(String cond, int zipkinPort) {
        String noTrace = "--management.tracing.enabled=false";
        String zipkin = "--management.zipkin.tracing.endpoint=http://127.0.0.1:" + zipkinPort + "/api/v2/spans";
        return switch (cond) {
            // Boot 가 기본으로 켜는 http.server.requests 관측까지 끈다 (관측 0)
            case "noobs" -> List.of(noTrace, "--management.observations.enable.http.server.requests=false");
            case "base" -> List.of(noTrace);
            case "base-scrape" -> List.of(noTrace);
            // 확인 실험: 관측마다 만드는 롱태스크 타이머(http.server.requests.active)만 끈다
            case "noltt" -> List.of(noTrace, "--management.observations.long-task-timer.enabled=false");
            case "log2" -> List.of(noTrace, "--obs.log-lines=2");
            case "log2-async" ->
                List.of(noTrace, "--obs.log-lines=2", "--logging.config=classpath:obs-async-logback.xml");
            // 비동기 어펜더 기본값 (큐가 80% 차면 INFO 를 버림): 로그 B/건으로 버린 줄을 본다
            case "log2-async-dflt" ->
                List.of(noTrace, "--obs.log-lines=2", "--logging.config=classpath:obs-async-dflt-logback.xml");
            // log2 와 같지만 앱의 stdout 을 버린다 (/dev/null): 파일 write 를 빼면 무엇이 남나
            case "log2-null" -> List.of(noTrace, "--obs.log-lines=2");
            // Boot 기본 샘플링 10% (management.tracing.sampling.probability 기본 0.1)
            case "trace10-log2" -> List.of(zipkin, "--obs.log-lines=2");
            case "trace100-log2" ->
                List.of(zipkin, "--obs.log-lines=2", "--management.tracing.sampling.probability=1.0");
            default -> throw new IllegalArgumentException(cond);
        };
    }

    public static void run(Opt o, Path out) throws Exception {
        List<String> conds = List.of(o.str("conds", "noobs,log2,log2-async,trace10-log2,trace100-log2,base-scrape")
                .split(","));
        int reps = o.i("reps", 3);
        double warm = o.d("warm", 20);
        double open = o.d("open", 20);
        double sat = o.d("sat", 6);
        long iters = o.has("iters") ? Long.parseLong(o.str("iters", "0")) : calibrateIters(50_000);
        AtomicLong zipBytes = new AtomicLong();
        AtomicLong zipPosts = new AtomicLong();
        HttpServer zipkin = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        zipkin.createContext("/api/v2/spans", ex -> {
            try (InputStream in = ex.getRequestBody()) {
                zipBytes.addAndGet(in.readAllBytes().length);
            }
            zipPosts.incrementAndGet();
            ex.sendResponseHeaders(202, -1);
            ex.close();
        });
        zipkin.start();
        int zport = zipkin.getAddress().getPort();
        OUT.printf("일: 요청마다 xorshift %,d회 (이 맥에서 약 50µs 로 맞춤) · 가짜 zipkin 127.0.0.1:%d%n", iters, zport);
        // 기본 5,000 건/초: base 포화(약 4만)의 1/8, log2 포화(약 1.9만)의 약 1/4 — 스모크 실행에서 정함.
        // 0 을 주면 base 포화의 50% 로 정한다.
        int rate = o.i("rate", 5000);
        if (rate == 0) {
            Map<String, Double> c = once("base", iters, zport, out, warm, 0, sat, 0, zipBytes, zipPosts);
            rate = (int) (Math.round(c.get("satRps") * 0.5 / 100.0) * 100);
            OUT.printf("보정: base 포화 %.0f 건/초 → 열린 루프 속도 %d 건/초 (50%%)%n", c.get("satRps"), rate);
        }
        List<Map<String, String>> rows = new ArrayList<>();
        for (int round = 1; round <= reps; round++) {
            List<String> mid = new ArrayList<>(conds);
            // java.util.Random 은 이어진 시드(1, 2, 3 …)의 첫 값이 비슷하다. 원소 2개면
            // 모든 라운드가 같은 순서가 된다. SplittableRandom 으로 시드를 한 번 섞는다.
            Collections.shuffle(mid, new Random(new SplittableRandom(29L * 1000 + round).nextLong()));
            List<String> order = new ArrayList<>();
            order.add("base");
            order.addAll(mid);
            order.add("base");
            for (int k = 0; k < order.size(); k++) {
                String c = order.get(k);
                Map<String, Double> m = once(c, iters, zport, out, warm, open, sat, rate, zipBytes, zipPosts);
                Map<String, String> row = new LinkedHashMap<>();
                row.put("round", String.valueOf(round));
                row.put("pos", String.valueOf(k));
                row.put("cond", c);
                row.put("prev", k == 0 ? "-" : order.get(k - 1));
                m.forEach((kk, v) -> row.put(kk, String.format("%.3f", v)));
                rows.add(row);
                OUT.printf(
                        "  %d %-13s 앱 CPU %5.1f µs  p50 %.3f  p99 %.3f ms  포화 %,6.0f%n",
                        round, c, m.get("thrCpuUs"), m.get("p50"), m.get("p99"), m.get("satRps"));
            }
        }
        zipkin.stop(0);
        writeTsv(out.resolve("http-runs.tsv"), rows);
        summarize(rows, conds, reps, rate);
    }

    // ------------------------------------------------------------------ 한 번 실행

    static Map<String, Double> once(
            String cond,
            long iters,
            int zport,
            Path out,
            double warm,
            double open,
            double sat,
            int rate,
            AtomicLong zipBytes,
            AtomicLong zipPosts)
            throws Exception {
        for (int attempt = 1; ; attempt++) {
            int port;
            try (ServerSocket s = new ServerSocket(0)) {
                port = s.getLocalPort();
            }
            Path log = out.resolve("app-" + cond + "-" + System.nanoTime() + ".log");
            List<String> cmd = new ArrayList<>(List.of(
                    ProcessHandle.current().info().command().orElse("java"),
                    "-Xms512m",
                    "-Xmx512m",
                    "-XX:+UseG1GC",
                    "-cp",
                    System.getProperty("java.class.path"),
                    "com.example.demo.notes.obs.http.ObsApp",
                    "--server.port=" + port,
                    "--obs.work-iters=" + iters,
                    "--management.endpoints.web.exposure.include=prometheus",
                    "--spring.main.banner-mode=off",
                    // Tomcat 기본은 연결 하나에 100건을 받으면 끊는다. 부하기를 단순하게 두려고 끄지 않게 한다.
                    "--server.tomcat.max-keep-alive-requests=-1"));
            cmd.addAll(props(cond, zport));
            ProcessBuilder pb = new ProcessBuilder(cmd).redirectErrorStream(true);
            if (cond.endsWith("-null")) {
                Files.writeString(log, "");
                pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
            } else {
                pb.redirectOutput(log.toFile());
            }
            Process p = pb.start();
            try {
                if (!waitReady(port, p, 60)) {
                    String txt = Files.readString(log);
                    if (txt.contains("already in use") && attempt < 3) {
                        continue;
                    }
                    throw new IllegalStateException("앱이 뜨지 않음: " + cond + "\n" + tail(txt));
                }
                return measure(cond, port, warm, open, sat, rate, log, zipBytes, zipPosts);
            } finally {
                p.destroy(); // SIGTERM
                p.waitFor();
                Thread.sleep(1500);
                Files.deleteIfExists(log);
            }
        }
    }

    static String tail(String s) {
        return s.length() > 3000 ? s.substring(s.length() - 3000) : s;
    }

    static boolean waitReady(int port, Process p, int sec) throws InterruptedException {
        long deadline = System.nanoTime() + sec * 1_000_000_000L;
        while (System.nanoTime() < deadline && p.isAlive()) {
            try (Conn c = new Conn(port)) {
                c.get("/stats");
                return true;
            } catch (IOException e) {
                Thread.sleep(100);
            }
        }
        return false;
    }

    static Map<String, Double> measure(
            String cond,
            int port,
            double warm,
            double open,
            double sat,
            int rate,
            Path log,
            AtomicLong zipBytes,
            AtomicLong zipPosts)
            throws Exception {
        Map<String, Double> m = new LinkedHashMap<>();
        closed(port, 16, warm);
        if (open > 0) {
            long logB0 = Files.size(log);
            long zb0 = zipBytes.get();
            Map<String, Long> s0 = stats(port);
            AtomicBoolean scraping = new AtomicBoolean(cond.endsWith("scrape"));
            AtomicLong scrapes = new AtomicLong();
            Thread scraper = Thread.ofPlatform().start(() -> scrapeLoop(port, scraping, scrapes));
            long[] lat;
            long[] late;
            long[][] r = openLoop(port, rate, open, 32);
            lat = r[0];
            late = r[1];
            scraping.set(false);
            scraper.join();
            Map<String, Long> s1 = stats(port);
            double n = lat.length;
            m.put("reqs", n);
            m.put("cpuUs", (s1.get("cpu") - s0.get("cpu")) / 1e3 / n);
            m.put("thrCpuUs", (s1.get("thr") - s0.get("thr")) / 1e3 / n);
            m.put("workUs", (s1.get("work") - s0.get("work")) / 1e3 / n);
            m.put("allocKB", (s1.get("alloc") - s0.get("alloc")) / 1e3 / n);
            m.put("gc", (double) (s1.get("gc") - s0.get("gc")));
            m.put("gcMs", (double) (s1.get("gcMs") - s0.get("gcMs")));
            Arrays.sort(lat);
            Arrays.sort(late);
            m.put("p50", pct(lat, 50) / 1e6);
            m.put("p99", pct(lat, 99) / 1e6);
            m.put("p999", pct(lat, 99.9) / 1e6);
            m.put("max", lat[lat.length - 1] / 1e6);
            long over5 = 0;
            for (long l : lat) {
                if (l > 5_000_000L) {
                    over5++;
                }
            }
            m.put("over5ms", (double) over5);
            m.put("lateMaxMs", late[late.length - 1] / 1e6);
            m.put("lateP99Us", pct(late, 99) / 1e3);
            m.put("logBPerReq", (Files.size(log) - logB0) / n);
            m.put("zipkinBPerReq", (zipBytes.get() - zb0) / n);
            m.put("scrapes", (double) scrapes.get());
        }
        m.put("satRps", closed(port, 16, sat));
        return m;
    }

    static double pct(long[] sorted, double p) {
        int i = (int) Math.ceil(p / 100.0 * sorted.length) - 1;
        return sorted[Math.max(0, Math.min(sorted.length - 1, i))];
    }

    static void scrapeLoop(int port, AtomicBoolean on, AtomicLong count) {
        if (!on.get()) {
            return;
        }
        HttpClient hc = HttpClient.newHttpClient();
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/actuator/prometheus"))
                .build();
        long next = System.nanoTime();
        while (on.get()) {
            next += 1_000_000_000L;
            try {
                hc.send(req, HttpResponse.BodyHandlers.discarding());
                count.incrementAndGet();
            } catch (IOException | InterruptedException e) {
                return;
            }
            long left;
            while ((left = next - System.nanoTime()) > 0 && on.get()) {
                java.util.concurrent.locks.LockSupport.parkNanos(Math.min(left, 50_000_000L));
            }
        }
    }

    static Map<String, Long> stats(int port) throws IOException {
        try (Conn c = new Conn(port)) {
            Map<String, Long> m = new LinkedHashMap<>();
            for (String kv : c.get("/stats").split(";")) {
                String[] p = kv.split("=");
                m.put(p[0], Long.parseLong(p[1].trim()));
            }
            return m;
        }
    }

    /** 닫힌 루프: 연결 conns 개가 응답을 받자마자 다음 요청. 초당 처리 건수를 돌려준다. */
    static double closed(int port, int conns, double sec) throws Exception {
        AtomicBoolean go = new AtomicBoolean(true);
        AtomicLong done = new AtomicLong();
        CountDownLatch end = new CountDownLatch(conns);
        for (int c = 0; c < conns; c++) {
            final int cc = c;
            Thread.ofPlatform().start(() -> {
                try (Conn k = new Conn(port)) {
                    long id = cc * 1_000_000L;
                    while (go.get()) {
                        k.get("/orders/" + (id++));
                        done.incrementAndGet();
                    }
                } catch (IOException e) {
                    throw new RuntimeException(e);
                } finally {
                    end.countDown();
                }
            });
        }
        long t0 = System.nanoTime();
        long d0 = done.get();
        Thread.sleep((long) (sec * 1000));
        long d1 = done.get();
        double el = (System.nanoTime() - t0) / 1e9;
        go.set(false);
        end.await();
        return (d1 - d0) / el;
    }

    /**
     * 열린 루프: 보내는 스레드 하나가 정해진 시각에 연결 conns 개에 돌아가며 요청을 쓴다(응답을 기다리지 않음).
     * 연결마다 읽는 스레드가 응답을 받으면 "보내려던 시각 → 응답 끝" 을 기록한다.
     *
     * @return [0] 지연(ns), [1] 보내기 지각(ns: 실제로 쓴 시각 − 보내려던 시각)
     */
    static long[][] openLoop(int port, int rate, double sec, int conns) throws Exception {
        int total = (int) (rate * sec);
        long gap = 1_000_000_000L / rate;
        Conn[] cs = new Conn[conns];
        @SuppressWarnings("unchecked")
        ConcurrentLinkedQueue<Long>[] intended = new ConcurrentLinkedQueue[conns];
        long[] lat = new long[total];
        long[] late = new long[total];
        AtomicLong got = new AtomicLong();
        List<Thread> readers = new ArrayList<>();
        int[] perConn = new int[conns];
        for (int j = 0; j < total; j++) {
            perConn[j % conns]++;
        }
        AtomicLong idx = new AtomicLong();
        for (int c = 0; c < conns; c++) {
            cs[c] = new Conn(port);
            intended[c] = new ConcurrentLinkedQueue<>();
            final int cc = c;
            readers.add(Thread.ofPlatform().start(() -> {
                try {
                    for (int k = 0; k < perConn[cc]; k++) {
                        cs[cc].readResponse();
                        long now = System.nanoTime();
                        Long t;
                        while ((t = intended[cc].poll()) == null) {
                            Thread.onSpinWait();
                        }
                        lat[(int) idx.getAndIncrement()] = now - t;
                        got.incrementAndGet();
                    }
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
            }));
        }
        long start = System.nanoTime() + 5_000_000L;
        for (int j = 0; j < total; j++) {
            long t = start + j * gap;
            until(t);
            int c = j % conns;
            intended[c].add(t);
            late[j] = System.nanoTime() - t;
            cs[c].send("/orders/" + j);
        }
        for (Thread r : readers) {
            r.join();
        }
        for (Conn c : cs) {
            c.close();
        }
        return new long[][] {lat, late};
    }

    /** 절대 시각까지: 멀면 재우고 가까우면 돈다 (latency 노트 Lat.until 과 같은 방식). */
    static void until(long deadline) {
        while (true) {
            long left = deadline - System.nanoTime();
            if (left <= 0) {
                return;
            }
            if (left > 5_000_000) {
                java.util.concurrent.locks.LockSupport.parkNanos(left - 3_000_000);
            } else {
                Thread.onSpinWait();
            }
        }
    }

    /** 이 맥에서 work(iters) 가 target ns 걸리는 iters (부하기 JVM 에서 한 번 잰다). */
    static long calibrateIters(long targetNs) {
        long iters = 10_000;
        long sink = 0;
        for (int round = 0; round < 6; round++) {
            for (int w = 0; w < 2000; w++) {
                sink ^= ObsApp.OrderController.work(iters, w);
            }
            List<Double> per = new ArrayList<>();
            for (int b = 0; b < 9; b++) {
                long t0 = System.nanoTime();
                for (int k = 0; k < 200; k++) {
                    sink ^= ObsApp.OrderController.work(iters, k);
                }
                per.add((System.nanoTime() - t0) / 200.0);
            }
            iters = Math.max(1000, Math.round(iters * targetNs / Text.median(per)));
        }
        if (sink == 42) {
            OUT.println();
        }
        return iters;
    }

    /** keep-alive 연결 하나. 응답은 Content-Length 로 끝을 안다. */
    static final class Conn implements AutoCloseable {
        final Socket s;
        final OutputStream out;
        final InputStream in;

        Conn(int port) throws IOException {
            s = new Socket("127.0.0.1", port);
            s.setTcpNoDelay(true);
            out = s.getOutputStream();
            in = new BufferedInputStream(s.getInputStream(), 8192);
        }

        void send(String path) throws IOException {
            out.write(("GET " + path + " HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            out.flush();
        }

        String get(String path) throws IOException {
            send(path);
            return readResponse();
        }

        String readResponse() throws IOException {
            StringBuilder head = new StringBuilder();
            int b;
            while ((b = in.read()) >= 0) {
                head.append((char) b);
                int n = head.length();
                if (n >= 4
                        && head.charAt(n - 1) == '\n'
                        && head.charAt(n - 2) == '\r'
                        && head.charAt(n - 3) == '\n'
                        && head.charAt(n - 4) == '\r') {
                    break;
                }
            }
            if (b < 0) {
                throw new IOException("연결이 닫힘");
            }
            String h = head.toString();
            if (!h.startsWith("HTTP/1.1 200")) {
                throw new IOException("200 이 아님: " + h.lines().findFirst().orElse(""));
            }
            int len = -1;
            for (String line : h.split("\r\n")) {
                if (line.regionMatches(true, 0, "Content-Length:", 0, 15)) {
                    len = Integer.parseInt(line.substring(15).trim());
                }
            }
            if (len < 0) {
                throw new IOException("Content-Length 없음:\n" + h);
            }
            byte[] body = in.readNBytes(len);
            return new String(body, StandardCharsets.US_ASCII);
        }

        @Override
        public void close() throws IOException {
            s.close();
        }
    }

    // ------------------------------------------------------------------ 요약

    static final String[] METRICS = {
        "thrCpuUs",
        "cpuUs",
        "allocKB",
        "p50",
        "p99",
        "p999",
        "max",
        "satRps",
        "gc",
        "logBPerReq",
        "zipkinBPerReq",
        "lateP99Us",
        "workUs",
        "over5ms",
        "lateMaxMs"
    };

    static void summarize(List<Map<String, String>> rows, List<String> conds, int reps, int rate) {
        // 라운드별 base: 처음과 끝 두 번. 차이(Δ)는 같은 라운드 base 평균과 비교한다.
        Map<Integer, Map<String, Double>> base = new LinkedHashMap<>();
        Map<String, List<Double>> aa = new LinkedHashMap<>();
        for (int round = 1; round <= reps; round++) {
            List<Map<String, String>> b = new ArrayList<>();
            for (Map<String, String> r : rows) {
                if (r.get("round").equals(String.valueOf(round))
                        && r.get("cond").equals("base")) {
                    b.add(r);
                }
            }
            Map<String, Double> mm = new LinkedHashMap<>();
            for (String k : METRICS) {
                double first = Double.parseDouble(b.get(0).get(k));
                double last = Double.parseDouble(b.get(b.size() - 1).get(k));
                mm.put(k, (first + last) / 2);
                aa.computeIfAbsent(k, x -> new ArrayList<>()).add(last - first);
            }
            base.put(round, mm);
        }
        OUT.println();
        OUT.printf("열린 루프 %,d 건/초 · 라운드 %d · base 는 라운드 처음과 끝%n", rate, reps);
        OUT.println("A/A (라운드마다 base 두 번의 차이)");
        OUT.println("  앱 CPU µs/건 " + fmtList(aa.get("thrCpuUs")) + "  p99 ms " + fmtList(aa.get("p99")));
        OUT.println("  포화 건/초   " + fmtList(aa.get("satRps")));
        List<String> all = new ArrayList<>(List.of("base"));
        all.addAll(conds);
        OUT.println();
        OUT.println("① 요청 하나에 드는 서버 CPU · 할당 (중앙값 [범위], Δ 는 같은 라운드 base 대비)");
        OUT.println(Text.pad("조건", 16)
                + Text.rpad("앱 CPU µs", 20)
                + Text.rpad("Δ", 15)
                + Text.rpad("프로세스", 10)
                + Text.rpad("할당 KB", 9)
                + Text.rpad("GC", 5));
        for (String c : all) {
            Map<String, List<Double>> v = values(rows, c);
            OUT.println(Text.pad(c, 16)
                    + Text.rpad(mmm(v.get("thrCpuUs"), 1), 20)
                    + Text.rpad(delta(rows, c, "thrCpuUs", base, aa, 1), 15)
                    + Text.rpad(String.format("%.0f", Text.median(v.get("cpuUs"))), 10)
                    + Text.rpad(String.format("%.1f", Text.median(v.get("allocKB"))), 9)
                    + Text.rpad(String.format("%.0f", Text.median(v.get("gc"))), 5));
        }
        OUT.println();
        OUT.println("② 지연 (ms, 보내려던 시각부터) · 포화 · 바이트 (중앙값)");
        OUT.println(Text.pad("조건", 16)
                + Text.rpad("p50", 7)
                + Text.rpad("p99", 7)
                + Text.rpad("p99.9", 7)
                + Text.rpad("최대", 7)
                + Text.rpad("포화 건/초", 11)
                + Text.rpad("Δ", 8)
                + Text.rpad("로그 B", 7)
                + Text.rpad("스팬 B", 7));
        for (String c : all) {
            Map<String, List<Double>> v = values(rows, c);
            OUT.println(Text.pad(c, 16)
                    + Text.rpad(String.format("%.3f", Text.median(v.get("p50"))), 7)
                    + Text.rpad(String.format("%.3f", Text.median(v.get("p99"))), 7)
                    + Text.rpad(String.format("%.2f", Text.median(v.get("p999"))), 7)
                    + Text.rpad(String.format("%.1f", Text.median(v.get("max"))), 7)
                    + Text.rpad(String.format("%.0f", Text.median(v.get("satRps"))), 11)
                    + Text.rpad(
                            c.equals("base")
                                    ? ""
                                    : String.format("%+.0f", Text.median(deltas(rows, c, "satRps", base))),
                            8)
                    + Text.rpad(String.format("%.0f", Text.median(v.get("logBPerReq"))), 7)
                    + Text.rpad(String.format("%.0f", Text.median(v.get("zipkinBPerReq"))), 7));
        }
        OUT.println();
        OUT.println("③ 라운드별 (앱 CPU Δ µs · 일 µs/건 · 프로세스−앱 CPU µs · 5ms 넘은 요청 · 지각 최대 ms)");
        for (String c : all) {
            Map<String, List<Double>> v = values(rows, c);
            List<Double> jit = new ArrayList<>();
            for (int k = 0; k < v.get("cpuUs").size(); k++) {
                jit.add(v.get("cpuUs").get(k) - v.get("thrCpuUs").get(k));
            }
            OUT.println(Text.pad(c, 16) + (c.equals("base") ? "" : "Δ " + fmtList(deltas(rows, c, "thrCpuUs", base))));
            OUT.println("    일 " + fmt(v.get("workUs"), "%.1f") + "  JIT 등 " + fmt(jit, "%.0f"));
            OUT.println("    5ms 넘음 " + fmt(v.get("over5ms"), "%.0f") + "  지각 최대 " + fmt(v.get("lateMaxMs"), "%.2f"));
        }
        OUT.println();
        OUT.println("Δ 옆 k/n: 같은 방향인 라운드 수. '?' 는 |Δ| ≤ A/A 최대×2 이거나 방향이 갈림.");
        OUT.println("보내기 지각 p99 (µs, 라운드별): " + values(rows, "base").get("lateP99Us"));
    }

    static Map<String, List<Double>> values(List<Map<String, String>> rows, String c) {
        Map<String, List<Double>> v = new LinkedHashMap<>();
        for (Map<String, String> r : rows) {
            if (r.get("cond").equals(c)) {
                for (String k : METRICS) {
                    v.computeIfAbsent(k, x -> new ArrayList<>()).add(Double.parseDouble(r.get(k)));
                }
            }
        }
        return v;
    }

    static List<Double> deltas(
            List<Map<String, String>> rows, String c, String k, Map<Integer, Map<String, Double>> base) {
        List<Double> d = new ArrayList<>();
        for (Map<String, String> r : rows) {
            if (r.get("cond").equals(c)) {
                d.add(Double.parseDouble(r.get(k))
                        - base.get(Integer.parseInt(r.get("round"))).get(k));
            }
        }
        return d;
    }

    static String delta(
            List<Map<String, String>> rows,
            String c,
            String k,
            Map<Integer, Map<String, Double>> base,
            Map<String, List<Double>> aa,
            int dec) {
        if (c.equals("base")) {
            return "";
        }
        List<Double> d = deltas(rows, c, k, base);
        double md = Text.median(d);
        long same = d.stream().filter(x -> Math.signum(x) == Math.signum(md)).count();
        double aaMax = aa.get(k).stream().mapToDouble(Math::abs).max().orElse(0);
        boolean ok = Math.abs(md) > 2 * aaMax && same == d.size();
        return String.format("%+." + dec + "f %d/%d%s", md, same, d.size(), ok ? "" : "?");
    }

    static String mmm(List<Double> xs, int dec) {
        String f = "%." + dec + "f";
        return String.format(f + " [" + f + "–" + f + "]", Text.median(xs), Text.min(xs), Text.max(xs));
    }

    static String fmt(List<Double> xs, String f) {
        return xs.stream().map(x -> String.format(f, x)).toList().toString();
    }

    static String fmtList(List<Double> xs) {
        return xs.stream().map(x -> String.format("%+.2f", x)).toList().toString();
    }

    static void writeTsv(Path p, List<Map<String, String>> rows) throws IOException {
        List<String> cols = new ArrayList<>(rows.get(0).keySet());
        StringBuilder sb = new StringBuilder(String.join("\t", cols)).append('\n');
        for (Map<String, String> r : rows) {
            List<String> v = new ArrayList<>();
            cols.forEach(c -> v.add(r.getOrDefault(c, "")));
            sb.append(String.join("\t", v)).append('\n');
        }
        Files.writeString(p, sb);
    }
}
