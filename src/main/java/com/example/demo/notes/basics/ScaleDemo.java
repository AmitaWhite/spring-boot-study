package com.example.demo.notes.basics;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 기초 13 — 서버가 한 대가 아닐 때. docs/notes/basics/13-scale.md
 *
 *   ./gradlew -q runMain -Pmain=com.example.demo.notes.basics.ScaleDemo -Pargs=4
 *
 * 3: 앱 두 대(18356 · 18357)를 nginx(18355) 뒤에 두고 메모리 카운터 · 한 대 내리기 (nginx 컨테이너가 먼저 떠 있어야 한다)
 * 4: 순간 요청 1,000개를 동기로 받기 vs 큐에 넣고 바로 답하기, 큐(지우며 읽기)와 로그(남기며 읽기)
 * 6: 키 100만 개를 hash % N과 일관 해싱으로 나눌 때, 서버를 하나 늘리면 옮겨지는 키의 비율
 * 7: RAID 5처럼 디스크 셋 + 패리티(XOR) — 하나 잃으면 되살리기, 둘 잃으면, 쓰기 구멍
 *
 * 5절(복제와 백업)은 MySQL 두 대로 docker 명령만 쓴다. 문서를 본다.
 */
public class ScaleDemo {

    public static void main(String[] args) throws Exception {
        String arg = args.length > 0 ? args[0] : "";
        switch (arg) {
            case "3" -> section3();
            case "4" -> section4();
            case "6" -> section6();
            case "7" -> section7();
            default -> System.out.println("인자: 3 · 4 · 6 · 7 (문서의 절 번호)");
        }
    }

    // ───────────────────────── 3절 ─────────────────────────

    static final int NGINX = 18355;

    /** 앱 한 대. 상태는 이 JVM 메모리에만 있는 카운터 둘. */
    static final class App {
        final String name;
        final int port;
        final AtomicInteger hits = new AtomicInteger();
        final AtomicInteger slowStarted = new AtomicInteger();
        HttpServer server;

        App(String name, int port) {
            this.name = name;
            this.port = port;
        }

        void start() throws IOException {
            hits.set(0);
            slowStarted.set(0);
            server = HttpServer.create(new InetSocketAddress("0.0.0.0", port), 50);
            server.createContext("/hit", ex -> {
                int n = hits.incrementAndGet();
                reply(ex, name + " count=" + n);
            });
            // 받자마자 "일을 시작했다"고 세고, 500ms 뒤에 답한다
            server.createContext("/slow", ex -> {
                slowStarted.incrementAndGet();
                sleep(500);
                try {
                    reply(ex, name + " done");
                } catch (IOException e) {
                    // 내려간 뒤라 답을 못 보낸다
                }
            });
            server.setExecutor(Executors.newFixedThreadPool(8));
            server.start();
        }

        void stop() {
            server.stop(0);
        }

        static void reply(com.sun.net.httpserver.HttpExchange ex, String body) throws IOException {
            byte[] b = body.getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, b.length);
            try (OutputStream o = ex.getResponseBody()) {
                o.write(b);
            }
        }
    }

    static void section3() throws Exception {
        App a = new App("A", 18356);
        App b = new App("B", 18357);
        a.start();
        b.start();
        try {
            if (call("GET", "/hit").status() < 0) {
                System.out.println("nginx(" + NGINX + ")에 닿지 않는다. 문서 3-2절의 docker run 을 먼저 한다.");
                return;
            }
            a.hits.set(0);
            b.hits.set(0);

            System.out.println("## 3-2 (1) nginx 를 거쳐 GET /hit 10번 — 각 서버의 메모리 카운터");
            StringBuilder got = new StringBuilder();
            for (int i = 1; i <= 10; i++) {
                got.append(call("GET", "/hit").body().replace(" count=", "")).append(' ');
            }
            System.out.println("  받은 답(서버와 그 서버의 카운터): " + got.toString().trim());
            System.out.printf("  요청 합계 10, A 의 카운터 %d, B 의 카운터 %d%n", a.hits.get(), b.hits.get());

            System.out.println();
            System.out.println("## 3-2 (2) B 를 내린다(소켓을 닫는다). 그 뒤 GET /hit 10번");
            b.stop();
            int fail = 0;
            StringBuilder who = new StringBuilder();
            long first = 0;
            for (int i = 1; i <= 10; i++) {
                long t0 = System.nanoTime();
                Res r = call("GET", "/hit");
                if (i == 1) first = (System.nanoTime() - t0) / 1_000_000;
                if (r.status() != 200) fail++;
                who.append(r.status() == 200 ? r.body().substring(0, 1) : "×").append(' ');
            }
            System.out.println("  받은 서버: " + who.toString().trim());
            System.out.println("  실패(200 아님) " + fail + "개, 첫 요청 " + first + "ms");

            System.out.println();
            System.out.println("## 3-2 (3) B 를 다시 올린다 — 카운터는?");
            b.start();
            System.out.println("  B 의 카운터 " + b.hits.get() + " (메모리에 있던 값은 프로세스와 함께 사라진다)");
            System.out.println("  nginx 가 B 를 다시 쓰기까지 11초 기다린다(fail_timeout 10s)");
            sleep(11_000);

            for (String method : List.of("GET", "POST")) {
                System.out.println();
                System.out.println("## 3-3 " + method + " /slow 두 개를 동시에 보내고, 200ms 뒤 B 를 내린다");
                // nginx(무료판)는 실패한 서버의 effective_weight 를 낮췄다가, 고를 때마다 1씩 되돌린다.
                // 그래서 돌아온 B 는 처음 한두 번 덜 받는다(상용판의 slow_start 와는 다른 동작).
                // 번갈아 가는지 먼저 본다
                StringBuilder warm = new StringBuilder();
                for (int i = 0; i < 6; i++)
                    warm.append(call("GET", "/hit").body().charAt(0)).append(' ');
                System.out.println("  (먼저 GET /hit 6번이 간 곳: " + warm.toString().trim() + ")");
                a.slowStarted.set(0);
                b.slowStarted.set(0);
                ExecutorService pool = Executors.newFixedThreadPool(2);
                List<Future<Res>> fs = new ArrayList<>();
                for (int i = 0; i < 2; i++) {
                    fs.add(pool.submit(() -> call(method, "/slow")));
                    sleep(20); // 순서대로 A, B 에 가게
                }
                sleep(200);
                b.stop();
                for (Future<Res> f : fs) {
                    Res r = f.get();
                    System.out.println("  응답: " + r.status() + " " + r.body());
                }
                pool.shutdown();
                System.out.printf("  일을 시작한 횟수: A %d번, B %d번 (요청은 2개)%n", a.slowStarted.get(), b.slowStarted.get());
                b.start();
                sleep(11_000);
            }
        } finally {
            a.stop();
            b.stop();
            System.exit(0);
        }
    }

    record Res(int status, String body) {}

    static Res call(String method, String path) {
        try {
            HttpURLConnection c = (HttpURLConnection)
                    URI.create("http://127.0.0.1:" + NGINX + path).toURL().openConnection();
            c.setRequestMethod(method);
            c.setConnectTimeout(2000);
            c.setReadTimeout(5000);
            if (method.equals("POST")) {
                c.setDoOutput(true);
                c.getOutputStream().write("x".getBytes(StandardCharsets.UTF_8));
            }
            int s = c.getResponseCode();
            InputStream in = s < 400 ? c.getInputStream() : c.getErrorStream();
            String body = in == null ? "" : new String(in.readAllBytes(), StandardCharsets.UTF_8);
            if (s >= 400) {
                // nginx 오류 페이지에서 제목만(앞의 상태 코드는 뺀다)
                int i = body.indexOf("<title>");
                String title = i < 0 ? "" : body.substring(i + 7, body.indexOf("</title>"));
                body = "(nginx 오류 페이지: " + title.replaceFirst("^\\d+ ", "") + ")";
            }
            return new Res(s, body);
        } catch (IOException e) {
            return new Res(-1, e.getClass().getSimpleName());
        }
    }

    // ───────────────────────── 4절 ─────────────────────────

    static void section4() throws Exception {
        int n = 1000;
        int workers = 10;
        int workMs = 5;
        System.out.printf("## 4-2 요청 %d개가 한꺼번에 온다. 일 하나 %dms, 일하는 스레드 %d개%n", n, workMs, workers);
        System.out.println("        응답 중앙값   가장 늦은 응답   일이 다 끝난 때");

        // 동기: 요청 하나 = 일이 끝나야 응답
        {
            ExecutorService pool = Executors.newFixedThreadPool(workers);
            long[] resp = new long[n];
            CountDownLatch done = new CountDownLatch(n);
            long t0 = System.nanoTime();
            for (int i = 0; i < n; i++) {
                int id = i;
                pool.submit(() -> {
                    sleep(workMs);
                    resp[id] = System.nanoTime() - t0; // 응답 = 일이 끝난 때
                    done.countDown();
                });
            }
            done.await();
            long end = System.nanoTime() - t0;
            pool.shutdown();
            printResp("동기", resp, end);
        }

        // 큐: 넣자마자 응답, 일은 뒤에서
        {
            BlockingQueue<Long> queue = new LinkedBlockingQueue<>();
            long[] resp = new long[n];
            CountDownLatch done = new CountDownLatch(n);
            AtomicInteger maxLen = new AtomicInteger();
            ExecutorService consumers = Executors.newFixedThreadPool(workers);
            for (int w = 0; w < workers; w++) {
                consumers.submit(() -> {
                    try {
                        while (true) {
                            queue.take();
                            sleep(workMs);
                            done.countDown();
                        }
                    } catch (InterruptedException e) {
                        // 끝
                    }
                });
            }
            long t0 = System.nanoTime();
            for (int i = 0; i < n; i++) {
                queue.add((long) i);
                maxLen.accumulateAndGet(queue.size(), Math::max);
                resp[i] = System.nanoTime() - t0; // 응답 = 큐에 넣은 때
            }
            done.await();
            long end = System.nanoTime() - t0;
            consumers.shutdownNow();
            printResp("큐  ", resp, end);
            System.out.println("  큐에 한꺼번에 쌓인 최대 길이 " + maxLen.get());
        }

        System.out.println();
        System.out.println("## 4-3 주문 메시지 5개, 읽는 쪽 둘(포인트 · 알림)");
        List<String> msgs = List.of("주문1", "주문2", "주문3", "주문4", "주문5");

        BlockingQueue<String> q = new ArrayBlockingQueue<>(10);
        q.addAll(msgs);
        List<String> point = new ArrayList<>();
        q.drainTo(point);
        List<String> notify = new ArrayList<>();
        q.drainTo(notify);
        System.out.println("  큐   포인트가 읽음 " + point);
        System.out.println("       그다음 알림이 읽음 " + notify);

        List<String> log = new ArrayList<>(msgs); // 지우지 않는다. 자리 번호(오프셋) 0 ~ 4
        Map<String, Integer> offsets = new HashMap<>(Map.of("포인트", 0, "알림", 0));
        System.out.println("  로그 포인트가 읽음 " + read(log, offsets, "포인트"));
        System.out.println("       그다음 알림이 읽음 " + read(log, offsets, "알림"));
        System.out.println("       읽은 자리(오프셋) " + new TreeMap<>(offsets));
        offsets.put("포인트", 2);
        System.out.println("  로그 포인트의 자리를 2로 되돌리면 " + read(log, offsets, "포인트"));

        // 처리는 했는데 자리를 적기 전에 죽으면
        List<String> handled = new ArrayList<>();
        int committed = 0;
        for (int i = committed; i < 3; i++) handled.add(log.get(i)); // 주문1 ~ 3 처리, 커밋 전에 죽음
        for (int i = committed; i < log.size(); i++) handled.add(log.get(i)); // 다시 뜨면 커밋한 자리부터
        System.out.println("  로그 주문1 ~ 3을 처리하고 자리를 적기 전에 죽었다가 다시 뜨면");
        System.out.println("       처리한 것 " + handled);
    }

    static List<String> read(List<String> log, Map<String, Integer> offsets, String group) {
        int from = offsets.get(group);
        List<String> got = new ArrayList<>(log.subList(from, log.size()));
        offsets.put(group, log.size());
        return got;
    }

    static void printResp(String label, long[] respNanos, long endNanos) {
        long[] s = respNanos.clone();
        Arrays.sort(s);
        System.out.printf(
                "  %s  %8.1fms  %13.1fms  %14.1fms%n",
                label, s[s.length / 2] / 1e6, s[s.length - 1] / 1e6, endNanos / 1e6);
    }

    // ───────────────────────── 6절 ─────────────────────────

    static void section6() throws Exception {
        int keys = 1_000_000;
        long[] h = new long[keys];
        for (int i = 0; i < keys; i++) h[i] = hash("user:" + i);

        System.out.println("## 6-3 키 " + String.format("%,d", keys) + "개 — 서버를 늘리면 옮겨지는 키의 비율");
        System.out.println("  방식                    4→5대          4→8대   5대일 때 많은 ÷ 적은 서버");
        System.out.printf(
                "  hash %% N        %13s  %13s   %s%n",
                String.format("%.1f%%", moved(h, k -> mod(k, 4), k -> mod(k, 5))),
                String.format("%.1f%%", moved(h, k -> mod(k, 4), k -> mod(k, 8))),
                String.format("%.1f배", spread(h, k -> mod(k, 5), 5)));
        // 일관 해싱은 점이 원 위 어디에 찍히느냐에 달렸다. 서버 이름표만 바꿔 여러 번 돌리고 범위를 본다
        System.out.println("  일관 해싱 — 서버 이름표 " + LABELS.length + "가지로 돌린 범위(최소 ~ 최대)");
        for (int v : new int[] {1, 100}) {
            double[] m45 = new double[LABELS.length];
            double[] m48 = new double[LABELS.length];
            double[] sp = new double[LABELS.length];
            for (int i = 0; i < LABELS.length; i++) {
                Ring r4 = new Ring(4, v, LABELS[i]);
                Ring r5 = new Ring(5, v, LABELS[i]);
                Ring r8 = new Ring(8, v, LABELS[i]);
                m45[i] = moved(h, r4::node, r5::node);
                m48[i] = moved(h, r4::node, r8::node);
                sp[i] = spread(h, r5::node, 5);
            }
            System.out.printf(
                    "    점 %3d개       %13s  %13s   %s%n",
                    v,
                    String.format("%.1f ~ %.1f%%", min(m45), max(m45)),
                    String.format("%.1f ~ %.1f%%", min(m48), max(m48)),
                    String.format("%.1f ~ %.1f배", min(sp), max(sp)));
        }
    }

    /** 원 위에 찍는 점의 이름. 서버 s 의 v 번째 점. 이름표만 다르고 하는 일은 같다. */
    static final String[] LABELS = {"server-%d#%d", "node-%d#%d", "srv%d-%d", "s%d.%d", "host-%d:%d", "app%d#%d"};

    static double min(double[] a) {
        return Arrays.stream(a).min().getAsDouble();
    }

    static double max(double[] a) {
        return Arrays.stream(a).max().getAsDouble();
    }

    interface Placer {
        int node(long keyHash);
    }

    static int mod(long k, int n) {
        return (int) Math.floorMod(k, (long) n);
    }

    static double moved(long[] h, Placer before, Placer after) {
        long m = 0;
        for (long k : h) if (before.node(k) != after.node(k)) m++;
        return 100.0 * m / h.length;
    }

    /** 키가 가장 많은 서버가 가장 적은 서버의 몇 배를 받나. */
    static double spread(long[] h, Placer p, int n) {
        long[] c = new long[n];
        for (long k : h) c[p.node(k)]++;
        long max = Arrays.stream(c).max().getAsLong();
        long min = Arrays.stream(c).min().getAsLong();
        return (double) max / min;
    }

    /** 서버마다 원 위의 점 v개. 키는 시계 방향으로 처음 만나는 점의 서버로 간다. */
    static final class Ring {
        final TreeMap<Long, Integer> points = new TreeMap<>();

        Ring(int servers, int vnodes, String label) {
            for (int s = 0; s < servers; s++) {
                for (int v = 0; v < vnodes; v++) points.put(hash(String.format(label, s, v)), s);
            }
        }

        public int node(long k) {
            Map.Entry<Long, Integer> e = points.ceilingEntry(k);
            return (e != null ? e : points.firstEntry()).getValue();
        }
    }

    static final ThreadLocal<MessageDigest> MD5 = ThreadLocal.withInitial(() -> {
        try {
            return MessageDigest.getInstance("MD5");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    });

    /** MD5 앞 8바이트를 long 으로. 키가 원 위에 고르게 흩어지게 하려고 쓴다(보안용이 아니다). */
    static long hash(String s) {
        byte[] d = MD5.get().digest(s.getBytes(StandardCharsets.UTF_8));
        long x = 0;
        for (int i = 0; i < 8; i++) x = (x << 8) | (d[i] & 0xff);
        return x;
    }

    // ───────────────────────── 7절 ─────────────────────────

    static void section7() {
        byte[][] disk = {bytes("ORDER-01"), bytes("ORDER-02"), bytes("ORDER-03")};
        byte[] parity = xor(disk[0], disk[1], disk[2]);
        System.out.println("## 7-3 디스크 셋에 한 칸씩, 넷째 디스크에 패리티 = 셋의 XOR");
        for (int i = 0; i < 3; i++) System.out.printf("  디스크 %d  %s  \"%s\"%n", i, hex(disk[i]), text(disk[i]));
        System.out.printf("  패리티   %s%n", hex(parity));

        System.out.println();
        System.out.println("## (1) 디스크 1이 죽었다 — 남은 둘과 패리티를 XOR 하면");
        byte[] rebuilt = xor(disk[0], disk[2], parity);
        System.out.printf(
                "  되살린 값 %s  \"%s\"  원래와 같나 %b%n", hex(rebuilt), text(rebuilt), Arrays.equals(rebuilt, disk[1]));

        System.out.println();
        System.out.println("## (2) 디스크 1과 2가 함께 죽었다 — 남은 것: 디스크 0, 패리티");
        byte[] d1xd2 = xor(disk[0], parity);
        System.out.printf("  디스크0 XOR 패리티 = 디스크1 XOR 디스크2 = %s%n", hex(d1xd2));
        System.out.println("  이 값 하나로 두 칸을 풀 수 없다. 아래 두 쌍이 모두 이 값을 만든다");
        byte[] fake1 = bytes("AAAAAAAA");
        byte[] fake2 = xor(d1xd2, fake1);
        System.out.printf("    진짜  \"%s\" + \"%s\"%n", text(disk[1]), text(disk[2]));
        System.out.printf(
                "    가짜  \"%s\" + \"%s\"  → XOR 같나 %b%n",
                text(fake1), text(fake2), Arrays.equals(xor(fake1, fake2), d1xd2));

        System.out.println();
        System.out.println("## (3) 디스크 1에 새 값을 쓰고, 패리티를 고치기 전에 전원이 나갔다");
        byte[] d1new = bytes("ORDER-99");
        byte[][] after = {disk[0], d1new, disk[2]}; // 패리티는 옛것 그대로
        System.out.println("  다시 켠 뒤 디스크 0이 죽었다. 디스크 1 · 2 · (옛) 패리티로 되살리면");
        byte[] wrong = xor(after[1], after[2], parity);
        System.out.printf("  되살린 디스크 0  \"%s\"  (원래 \"%s\")%n", text(wrong), text(disk[0]));
    }

    static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.US_ASCII);
    }

    static byte[] xor(byte[]... arrays) {
        byte[] r = new byte[arrays[0].length];
        for (byte[] a : arrays) for (int i = 0; i < r.length; i++) r[i] ^= a[i];
        return r;
    }

    static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    static String text(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(x >= 0x20 && x < 0x7f ? (char) x : '.');
        return sb.toString();
    }

    static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
