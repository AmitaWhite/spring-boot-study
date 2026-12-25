package com.example.demo.notes.deploy.lab;

import com.example.demo.notes.deploy.common.Hc;
import com.example.demo.notes.deploy.common.Opt;
import com.example.demo.notes.deploy.common.Proc;
import com.example.demo.notes.deploy.common.Raw;
import com.example.demo.notes.deploy.common.Res;
import com.example.demo.notes.deploy.common.Text;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * A2. SIGTERM 뒤에도 앞단(LB)이 잠깐 요청을 보내면? 드레인 지연 D 로 막을 수 있나?
 *
 * 쿠버네티스가 없으므로 LB 를 흉내 낸다 (흉내라는 걸 노트에 밝힌다):
 *   - 1초마다 /actuator/health/readiness 를 보고, 2번 연속 200 이 아니면 대상에서 뺀다.
 *   - 빼기 전까지 클라이언트 다섯 종류가 동시에 요청을 보낸다.
 * SIGTERM 은 LB 확인 시각 기준 [0, 1)초 안의 무작위 위치에 보낸다(위상을 고정하면 결과가 우연에 좌우됨).
 */
public final class LbLab {

    private LbLab() {}

    static final String[] KINDS = {"새 연결 GET", "keep-alive GET", "HttpClient GET", "HttpClient POST", "@Async 등록"};
    static final String[] SHORT = {"새연결", "keep", "HC GET", "HC POST", "등록"};

    record Hit(int kind, long tNanos, Raw.Reply r) {}

    record TL(double t, String s) {}

    public static void run(Opt opt) throws Exception {
        int reps = opt.i("reps", 5);
        String[] drains = opt.str("drains", "0,2,4").split(",");
        int rate = opt.i("rate", 20);
        System.out.println("A2. LB 흉내 — readiness 1초 확인 · 2번 연속 실패면 뺌");
        System.out.println("    종류마다 초당 " + rate + "건 (등록은 5건)");
        System.out.println("    칸 = SIGTERM 뒤 실패 / SIGTERM 뒤 보냄");
        System.out.println();
        System.out.println("D · 회차   위상  LB 뺌  종료   새연결   keep  HC GET  HC POST   등록");
        Map<String, List<Run>> byD = new LinkedHashMap<>();
        for (String d : drains) {
            int dSec = Integer.parseInt(d.trim());
            for (int r = 1; r <= reps; r++) {
                Run run = once(dSec, r, rate);
                byD.computeIfAbsent(d.trim(), k -> new ArrayList<>()).add(run);
                StringBuilder sb = new StringBuilder(Text.pad("D=" + dSec + " #" + r, 9));
                sb.append(Text.rpad(String.format("%.2f", run.phase), 6));
                sb.append(Text.rpad(String.format("%.1f", run.lbOut), 7));
                sb.append(Text.rpad(String.format("%.1f", run.exit), 6));
                int[] w = {9, 6, 8, 9, 7};
                for (int k = 0; k < KINDS.length; k++) {
                    sb.append(Text.rpad(run.failAfter[k] + "/" + run.sentAfter[k], w[k]));
                }
                System.out.println(sb);
                if (!run.okNote.isEmpty()) {
                    System.out.println("    SIGTERM 뒤 성공 (실패가 섞인 종류만, SIGTERM 기준 초)");
                    run.okNote.forEach(x -> System.out.println("      " + x));
                }
                if (r == 1) {
                    run.timeline.forEach(l -> System.out.println("    " + l));
                }
            }
        }
        System.out.println();
        System.out.println("실패 종류 (" + reps + "회 합계)");
        for (var e : byD.entrySet()) {
            for (int k = 0; k < KINDS.length; k++) {
                Map<Res, Integer> m = new EnumMap<>(Res.class);
                int sent = 0;
                for (Run run : e.getValue()) {
                    run.types[k].forEach((t, n) -> m.merge(t, n, Integer::sum));
                    sent += run.sentAfter[k];
                }
                StringBuilder sb = new StringBuilder();
                m.forEach((t, n) -> sb.append(t.ko).append(' ').append(n).append("  "));
                System.out.println("  D=" + e.getKey() + "  " + Text.pad(KINDS[k], 16) + Text.rpad("보냄 " + sent, 8)
                        + "  " + (sb.isEmpty() ? "실패 없음" : sb.toString().trim()));
            }
        }
        System.out.println();
        System.out.println("위상 = 직전 LB 확인부터 SIGTERM 까지(초). LB 뺌 · 종료 = SIGTERM 부터(초).");
        System.out.println("SIGTERM 전 실패는 모든 회차에서 0 인지 확인함 (아니면 위 표 옆에 표시).");
    }

    static final class Run {
        double phase;
        double lbOut;
        double exit;
        int[] sentAfter = new int[KINDS.length];
        int[] failAfter = new int[KINDS.length];

        @SuppressWarnings("unchecked")
        Map<Res, Integer>[] types = new Map[KINDS.length];

        List<TL> tl = new ArrayList<>();
        List<String> timeline = new ArrayList<>();
        List<String> okNote = new ArrayList<>();
    }

    static Run once(int dSec, int rep, int rate) throws Exception {
        Target t = Target.start("a2-d" + dSec + "-" + rep, List.of("--deploy.drain-ms=" + dSec * 1000));
        Hc hc = new Hc();
        ConcurrentLinkedQueue<Hit> hits = new ConcurrentLinkedQueue<>();
        long[] termNanos = {Long.MAX_VALUE};
        long[] outNanos = {0};
        Flag inRot = new Flag();
        Run run = new Run();
        int port = t.port;

        ScheduledExecutorService sch = Executors.newScheduledThreadPool(4);
        ExecutorService vt = Executors.newVirtualThreadPerTaskExecutor();
        long period = 1_000_000_000L / rate;
        List<Supplier<Raw.Reply>> openLoop = List.of(
                () -> Raw.once(port, "GET", "/hello", 3000),
                () -> null,
                () -> hc.send(port, "GET", "/hello", 3000),
                () -> hc.send(port, "POST", "/hello", 3000),
                () -> Raw.once(port, "POST", "/work?n=1&ms=10", 3000));
        for (int k = 0; k < KINDS.length; k++) {
            if (k == 1) {
                continue;
            }
            int kind = k;
            long p = kind == 4 ? 200_000_000L : period;
            sch.scheduleAtFixedRate(
                    () -> {
                        if (!inRot.v) {
                            return;
                        }
                        vt.submit(() -> {
                            long ts = System.nanoTime();
                            hits.add(new Hit(kind, ts, openLoop.get(kind).get()));
                        });
                    },
                    0,
                    p,
                    TimeUnit.NANOSECONDS);
        }
        // keep-alive: 연결 4개, 연결마다 차례로 (4 × 1/0.2초 = 초당 20건)
        List<Thread> ka = new ArrayList<>();
        for (int c = 0; c < 4; c++) {
            Raw.Conn conn = new Raw.Conn(port);
            ka.add(Thread.ofPlatform().daemon().start(() -> {
                long next = System.nanoTime();
                while (inRot.v) {
                    long ts = System.nanoTime();
                    hits.add(new Hit(1, ts, conn.send("GET", "/hello", 3000)));
                    next += 4 * period;
                    long sl = next - System.nanoTime();
                    if (sl > 0) {
                        Proc.sleep(sl / 1_000_000);
                    }
                }
                conn.close();
            }));
            Proc.sleep(period / 1_000_000);
        }
        // LB 흉내: 1초마다 readiness, 2번 연속 실패면 뺀다
        long lb0 = System.nanoTime();
        int[] streak = {0};
        sch.scheduleAtFixedRate(
                () -> {
                    if (!inRot.v) {
                        return;
                    }
                    Raw.Reply r = Raw.once(port, "GET", "/actuator/health/readiness", 500);
                    streak[0] = r.res() == Res.OK ? 0 : streak[0] + 1;
                    if (streak[0] >= 2) {
                        outNanos[0] = System.nanoTime();
                        inRot.v = false;
                    }
                },
                0,
                1_000_000_000L,
                TimeUnit.NANOSECONDS);

        // 3초 데운 뒤, 다음 LB 확인 시각 + 무작위 [0, 1)초에 SIGTERM
        Proc.sleep(3000);
        long now = System.nanoTime();
        long k = (now - lb0) / 1_000_000_000L + 1;
        long tick = lb0 + k * 1_000_000_000L;
        double off = ThreadLocalRandom.current().nextDouble();
        long target = tick + (long) (off * 1e9);
        while (System.nanoTime() < target) {
            Proc.sleep(Math.max(1, (target - System.nanoTime()) / 1_000_000 - 1));
        }
        termNanos[0] = System.nanoTime();
        long termMillis = System.currentTimeMillis();
        t.proc.term();
        run.phase = off;
        // 프로세스가 끝나는 시각은 따로 기다린다 (LB 가 빼기를 기다리는 동안에도 잴 수 있게)
        long[] exitNanos = {0};
        int[] exitCode = {-1};
        Thread ew = Thread.ofPlatform().start(() -> {
            exitCode[0] = t.proc.waitExit(60_000);
            exitNanos[0] = System.nanoTime();
        });

        while (inRot.v && System.nanoTime() - termNanos[0] < 30_000_000_000L) {
            Proc.sleep(20);
        }
        inRot.v = false;
        ew.join(65_000);
        int code = exitCode[0];
        run.exit = (exitNanos[0] - termNanos[0]) / 1e9;
        run.lbOut = outNanos[0] == 0 ? Double.NaN : (outNanos[0] - termNanos[0]) / 1e9;
        sch.shutdownNow();
        Proc.sleep(3500); // 진행 중이던 요청(시간 제한 3초)이 끝나길 기다림
        vt.shutdown();
        vt.awaitTermination(10, TimeUnit.SECONDS);
        for (Thread th : ka) {
            th.join(5000);
        }

        int before = 0;
        double[] firstFail = new double[KINDS.length];
        double[] lastFail = new double[KINDS.length];
        java.util.Arrays.fill(firstFail, Double.NaN);
        java.util.Arrays.fill(lastFail, Double.NaN);
        List<List<Double>> okAfter = new ArrayList<>();
        for (int i = 0; i < KINDS.length; i++) {
            okAfter.add(new ArrayList<>());
        }
        for (int i = 0; i < KINDS.length; i++) {
            run.types[i] = new EnumMap<>(Res.class);
        }
        for (Hit h : hits) {
            boolean after = h.tNanos >= termNanos[0];
            boolean fail = h.r.res().failed();
            if (!after) {
                if (fail) {
                    before++;
                }
                continue;
            }
            run.sentAfter[h.kind]++;
            if (!fail) {
                okAfter.get(h.kind).add((h.tNanos - termNanos[0]) / 1e9);
            }
            if (fail) {
                run.failAfter[h.kind]++;
                run.types[h.kind].merge(h.r.res(), 1, Integer::sum);
                double ts = (h.tNanos - termNanos[0]) / 1e9;
                if (Double.isNaN(firstFail[h.kind]) || ts < firstFail[h.kind]) {
                    firstFail[h.kind] = ts;
                }
                if (Double.isNaN(lastFail[h.kind]) || ts > lastFail[h.kind]) {
                    lastFail[h.kind] = ts;
                }
            }
        }
        // 서버 쪽 시각 (EV 줄 · 로그 시각) — SIGTERM 기준
        for (Proc.Ev e : t.proc.events()) {
            if (e.ms() < termMillis - 50) {
                continue;
            }
            String what = switch (e.name()) {
                case "readiness" -> "readiness → " + e.rest();
                case "context-closed" -> "컨텍스트 닫기 시작";
                case "drain-start" -> "드레인 지연 시작 (" + e.rest() + "ms)";
                case "drain-end" -> "드레인 지연 끝";
                case "destroy" -> "빈 파괴";
                default -> null;
            };
            if (what != null) {
                run.tl.add(new TL((e.ms() - termMillis) / 1000.0, "서버  " + what));
            }
        }
        java.time.LocalDate day = java.time.Instant.ofEpochMilli(termMillis)
                .atZone(java.time.ZoneId.systemDefault())
                .toLocalDate();
        for (String l : t.proc.lines()) {
            String msg = null;
            if (l.contains("Commencing graceful shutdown")) {
                msg = "graceful 시작 (듣는 소켓 닫음)";
            } else if (l.contains("Graceful shutdown complete")) {
                msg = "graceful 완료";
            }
            if (msg != null) {
                long ms = java.time.LocalTime.parse(l.substring(0, 12))
                        .atDate(day)
                        .atZone(java.time.ZoneId.systemDefault())
                        .toInstant()
                        .toEpochMilli();
                run.tl.add(new TL((ms - termMillis) / 1000.0, "서버  " + msg));
            }
        }
        run.tl.add(new TL(run.lbOut, "LB    대상에서 뺌"));
        for (int i = 0; i < KINDS.length; i++) {
            if (!Double.isNaN(firstFail[i])) {
                run.tl.add(new TL(firstFail[i], String.format("실패  %s 첫 실패 (마지막 %+.3f)", KINDS[i], lastFail[i])));
            }
        }
        run.tl.add(new TL(run.exit, "종료  코드 " + code));
        for (int i = 0; i < KINDS.length; i++) {
            if (run.failAfter[i] > 0 && !okAfter.get(i).isEmpty()) {
                StringBuilder sb = new StringBuilder(KINDS[i]);
                okAfter.get(i).stream().sorted().limit(3).forEach(x -> sb.append(String.format(" %+.3f", x)));
                run.okNote.add(sb.toString());
            }
        }
        if (before > 0) {
            System.out.println("    !! SIGTERM 전 실패 " + before + "건");
        }
        run.tl.sort(java.util.Comparator.comparingDouble(TL::t));
        run.tl.forEach(x -> run.timeline.add(String.format("%+.3f  %s", x.t(), x.s())));
        return run;
    }

    /** 람다 안에서 바꾸는 플래그. */
    static final class Flag {
        volatile boolean v = true;
    }
}
