package com.example.demo.notes.obs;

import com.example.demo.notes.obs.common.Opt;
import com.example.demo.notes.obs.common.Text;
import com.example.demo.notes.obs.http.HttpLab;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.concurrent.atomic.AtomicLong;

/**
 * docs/notes/observability 실험의 지휘자. 조건마다 자식 JVM(micro.Child)을 새로 띄운다.
 *
 * <pre>
 *   ./gradlew -q obsLab -Pscenario=log     로그 한 줄 (E1)
 *   ./gradlew -q obsLab -Pscenario=err     예외 로그 (E3)
 *   ./gradlew -q obsLab -Pscenario=metric  메트릭 기록 (E4)
 *   ./gradlew -q obsLab -Pscenario=card    카디널리티 · 긁기 (E5)
 *   ./gradlew -q obsLab -Pscenario=trace   Observation · 트레이싱 (E6)
 *   ./gradlew -q obsLab -Pscenario=queue   비동기 큐가 찰 때 (E2)
 *   ./gradlew -q obsLab -Pscenario=http    실제 Spring 앱에 부하 (E7)
 *   ./gradlew -q obsLab -Pscenario=stall   확인: 동기 로그 한 줄이 가끔 오래 막히나
 * </pre>
 *
 * 시간을 재는 실험(log · err · metric · trace)은 라운드마다 순서를 섞고(고정 시드), 라운드의 처음과 끝에
 * 기준(none)을 둔다. 차이는 "같은 라운드 기준과의 차이"로 낸다. 기준 두 번의 차이(A/A)가 잡음 바닥이다.
 */
public final class ObsLab {

    /** --ob.batches 를 주면 ③에 묶음 평균 · 느린 묶음 비율을 같이 찍는다 */
    static boolean BATCH_DETAIL;

    private ObsLab() {}

    static final PrintStream OUT = new PrintStream(System.out, true, StandardCharsets.UTF_8);

    record Fork(String cond, int threads) {
        String key() {
            return threads == 1 ? cond : cond + "@" + threads;
        }
    }

    public static void main(String[] args) throws Exception {
        Opt o = new Opt(args);
        BATCH_DETAIL = o.has("batches");
        String sc = o.str("scenario", "log");
        Path out = Path.of(o.str(
                "out",
                "build/obs-runs/" + sc + "-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("MMdd-HHmmss"))));
        Files.createDirectories(out);
        env(out, "before");
        if (sc.equals("http")) {
            HttpLab.run(o, out);
            env(out, "after");
            return;
        }
        List<String> c1;
        List<String> c4 = List.of();
        int reps;
        String warmMax = "10";
        boolean timed = true;
        switch (sc) {
            case "log" -> {
                c1 = List.of(
                        "off-param",
                        "off-concat",
                        "file-sync",
                        "file-buf",
                        "file-async",
                        "file-async-dflt",
                        "caller",
                        "caller-async",
                        "stdout-pipe");
                c4 = List.of("none", "file-sync", "file-async");
                reps = 5;
                warmMax = "3";
            }
            case "err" -> {
                c1 = List.of("ex-new", "ex-msg", "ex-stack");
                reps = 5;
                warmMax = "3";
            }
            case "metric" -> {
                c1 = List.of(
                        "counter",
                        "timer",
                        "timer-clock",
                        "timer-lookup",
                        "timer-hist",
                        "timer-pct",
                        "lookup-allowed",
                        "lookup-denied");
                c4 = List.of("none", "timer", "timer-hist", "timer-pct", "lookup-denied");
                reps = 5;
            }
            case "trace" -> {
                c1 = List.of(
                        "obs-noop",
                        "obs-meter",
                        "tr-never",
                        "tr-never-nomdc",
                        "tr-always",
                        "tr-always-nomdc",
                        "tr-always-x5",
                        "tr-always-down");
                reps = 5;
            }
            case "card" -> {
                c1 = List.of(
                        "card-10", "card-1000", "card-10000", "card-10-h", "card-1000-h", "card-10000-h", "cap-10000");
                reps = 3;
                timed = false;
            }
            case "queue" -> {
                c1 = List.of("q256-dflt", "q256-thr0", "q256-never", "q8192-dflt", "stop-8192", "exit-8192");
                reps = 3;
                timed = false;
            }
            case "stall" -> {
                c1 = List.of("file", "null");
                reps = 3;
                timed = false;
            }
            default -> throw new IllegalArgumentException(sc);
        }
        Map<String, String> pairsDefault = Map.of(
                "log",
                        "file-sync:file-buf,file-sync:file-async,file-sync:caller,file-async:caller-async,"
                                + "off-param:off-concat,file-sync:stdout-pipe,file-sync@4:file-async@4",
                "err", "ex-new:ex-msg,ex-msg:ex-stack",
                "metric",
                        "counter:timer,timer:timer-clock,timer:timer-hist,timer:timer-pct,timer:timer-lookup,"
                                + "lookup-allowed:lookup-denied,timer@4:timer-hist@4,timer@4:timer-pct@4",
                "trace",
                        "obs-noop:obs-meter,obs-meter:tr-never,tr-never-nomdc:tr-never,tr-never:tr-always,"
                                + "tr-always-nomdc:tr-always,tr-always:tr-always-x5,tr-always:tr-always-down");
        String pairs = o.str("pairs", pairsDefault.getOrDefault(sc, ""));
        if (o.has("conds")) {
            c1 = List.of(o.str("conds", "").split(","));
            c4 = List.of();
        }
        if (o.has("conds4")) {
            c4 = List.of(o.str("conds4", "").split(","));
        }
        reps = o.i("reps", reps);
        String exp = sc;
        OUT.printf("시나리오 %s · 라운드 %d · 조건 %d개(1스레드) + %d개(4스레드) · 결과 %s%n", sc, reps, c1.size(), c4.size(), out);
        List<Map<String, String>> rows = new ArrayList<>();
        int forkNo = 0;
        for (int round = 1; round <= reps; round++) {
            List<Fork> mid = new ArrayList<>();
            c1.forEach(c -> mid.add(new Fork(c, 1)));
            c4.forEach(c -> mid.add(new Fork(c, 4)));
            // java.util.Random 은 이어진 시드(1, 2, 3 …)의 첫 값이 비슷하다. 원소 2개면
            // 모든 라운드가 같은 순서가 된다. SplittableRandom 으로 시드를 한 번 섞는다.
            Collections.shuffle(mid, new Random(new SplittableRandom(29L * 1000 + round).nextLong()));
            List<Fork> order = new ArrayList<>();
            if (timed) {
                order.add(new Fork("none", 1));
            }
            order.addAll(mid);
            if (timed) {
                order.add(new Fork("none", 1));
            }
            for (int k = 0; k < order.size(); k++) {
                Fork f = order.get(k);
                Map<String, String> kv = fork(exp, f, out, warmMax, ++forkNo, o);
                kv.put("round", String.valueOf(round));
                kv.put("pos", String.valueOf(k));
                kv.put("prev", k == 0 ? "-" : order.get(k - 1).key());
                rows.add(kv);
                OUT.printf("  라운드 %d  %-18s %s%n", round, f.key(), brief(kv));
            }
        }
        writeTsv(out.resolve("runs.tsv"), rows);
        env(out, "after");
        if (timed) {
            summarizeTimed(rows, c1, c4, reps);
            summarizePairs(rows, pairs);
        } else {
            summarizeKv(rows, c1);
        }
    }

    static String brief(Map<String, String> kv) {
        if (kv.containsKey("ns")) {
            return String.format(
                    "%10s ns/op  %8s B/op(전체)%s",
                    kv.get("ns"), kv.get("allB"), "true".equals(kv.get("warmCapped")) ? "  (워밍업 미수렴)" : "");
        }
        StringBuilder sb = new StringBuilder();
        kv.forEach((k, v) -> {
            if (!Set.of("exp", "cond", "threads", "round", "pos", "prev").contains(k)) {
                sb.append(k).append('=').append(v).append(' ');
            }
        });
        return sb.toString();
    }

    /** 자식 JVM 하나를 띄워 조건 하나를 잰다. */
    static Map<String, String> fork(String exp, Fork f, Path out, String warmMax, int n, Opt o)
            throws IOException, InterruptedException {
        Path file = out.resolve("obs-" + n + ".log").toAbsolutePath();
        String java = ProcessHandle.current().info().command().orElse("java");
        List<String> cmd = new ArrayList<>(List.of(
                java,
                "-Xms512m",
                "-Xmx512m",
                "-XX:+UseG1GC",
                "-Dob.warmMax=" + warmMax,
                "-Dob.batches=" + o.str("batches", "10"),
                "-cp",
                System.getProperty("java.class.path"),
                "com.example.demo.notes.obs.micro.Child",
                "--ob.exp=" + exp,
                "--ob.cond=" + f.cond(),
                "--ob.threads=" + f.threads(),
                "--ob.file=" + file,
                "--ob.sec=" + o.str("sec", "2")));
        ProcessBuilder pb = new ProcessBuilder(cmd);
        boolean pipe = f.cond().equals("stdout-pipe");
        pb.redirectOutput(pipe ? ProcessBuilder.Redirect.PIPE : ProcessBuilder.Redirect.DISCARD);
        Process p = pb.start();
        AtomicLong piped = new AtomicLong();
        Thread drain = null;
        if (pipe) {
            // 컨테이너의 stdout 을 읽어 가는 수집기 흉내: 읽기만 하고 버린다
            drain = Thread.ofPlatform().start(() -> {
                byte[] buf = new byte[1 << 16];
                try (InputStream in = p.getInputStream()) {
                    int r;
                    while ((r = in.read(buf)) > 0) {
                        piped.addAndGet(r);
                    }
                } catch (IOException ignored) {
                    // 자식이 끝나면 닫힌다
                }
            });
        }
        Map<String, String> kv = new LinkedHashMap<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getErrorStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.startsWith("KV\t")) {
                    for (String part : line.substring(3).split("\t")) {
                        int i = part.indexOf('=');
                        kv.put(part.substring(0, i), part.substring(i + 1));
                    }
                } else {
                    System.err.println("    [자식] " + line);
                }
            }
        }
        int code = p.waitFor();
        if (drain != null) {
            drain.join();
            kv.put("pipedMB", String.format("%.1f", piped.get() / 1e6));
        }
        if (code != 0 || !kv.containsKey("cond")) {
            throw new IllegalStateException("자식 실패: " + f + " 종료 코드 " + code);
        }
        if (Files.exists(file)) {
            // 파일을 쓴 조건 뒤: 지우고 sync 하고 2초 쉰다 (다음 조건으로 디스크 기록이 넘어가지 않게)
            Files.delete(file);
            new ProcessBuilder("sync").inheritIO().start().waitFor();
            Thread.sleep(2000);
        }
        return kv;
    }

    // ------------------------------------------------------------------ 요약

    static double d(Map<String, String> kv, String k) {
        String v = kv.get(k);
        return v == null ? Double.NaN : Double.parseDouble(v);
    }

    static void summarizeTimed(List<Map<String, String>> rows, List<String> c1, List<String> c4, int reps) {
        // 라운드별 기준: 1스레드는 처음 · 끝 none 의 평균, 4스레드는 그 라운드의 none@4
        Map<Integer, double[]> base1 = new LinkedHashMap<>();
        Map<Integer, Double> base4 = new LinkedHashMap<>();
        List<Double> aa = new ArrayList<>();
        for (int round = 1; round <= reps; round++) {
            List<Double> b = new ArrayList<>();
            for (Map<String, String> kv : rows) {
                if (kv.get("round").equals(String.valueOf(round))
                        && kv.get("cond").equals("none")) {
                    if (kv.get("threads").equals("1")) {
                        b.add(d(kv, "ns"));
                    } else {
                        base4.put(round, d(kv, "ns"));
                    }
                }
            }
            base1.put(round, new double[] {b.get(0), b.get(b.size() - 1)});
            aa.add(b.get(b.size() - 1) - b.get(0));
        }
        double aaMax = aa.stream().mapToDouble(Math::abs).max().orElse(0);
        OUT.println();
        OUT.printf(
                "A/A (같은 라운드 기준 두 번의 차이, ns): %s → 잡음 바닥 |최대| %.2f ns%n",
                aa.stream().map(x -> String.format("%+.2f", x)).toList(), aaMax);
        OUT.println();
        List<String> keys = new ArrayList<>();
        keys.add("none");
        keys.addAll(c1);
        c4.forEach(c -> keys.add(c + "@4"));
        List<String> t1 = new ArrayList<>();
        List<String> t2 = new ArrayList<>();
        for (String key : keys) {
            List<Double> ns = new ArrayList<>();
            List<Double> thrB = new ArrayList<>();
            List<Double> allB = new ArrayList<>();
            List<Double> thrCpu = new ArrayList<>();
            List<Double> cpu = new ArrayList<>();
            List<Double> gc = new ArrayList<>();
            List<Double> delta = new ArrayList<>();
            boolean capped = false;
            for (Map<String, String> kv : rows) {
                String k = kv.get("threads").equals("1") ? kv.get("cond") : kv.get("cond") + "@" + kv.get("threads");
                if (!k.equals(key)) {
                    continue;
                }
                int round = Integer.parseInt(kv.get("round"));
                double v = d(kv, "ns");
                ns.add(v);
                thrB.add(d(kv, "thrB"));
                allB.add(d(kv, "allB"));
                thrCpu.add(d(kv, "thrCpu"));
                cpu.add(d(kv, "procCpu"));
                gc.add(d(kv, "gcPerMop"));
                capped |= "true".equals(kv.get("warmCapped"));
                if (key.equals("none") || key.equals("none@4")) {
                    continue;
                }
                double b = kv.get("threads").equals("1")
                        ? (base1.get(round)[0] + base1.get(round)[1]) / 2
                        : base4.getOrDefault(round, Double.NaN);
                delta.add(v - b);
            }
            if (ns.isEmpty()) {
                continue;
            }
            String dl = "";
            String dir = "";
            String verdict = "";
            if (!delta.isEmpty()) {
                double md = Text.median(delta);
                long pos = delta.stream().filter(x -> x > 0).count();
                long same = md >= 0 ? pos : delta.size() - pos;
                dl = String.format("%+.1f", md);
                dir = same + "/" + delta.size();
                verdict = Math.abs(md) > 2 * aaMax && same == delta.size() ? "차이" : "구분 못 함";
            }
            t1.add(Text.pad(key, 18)
                    + Text.rpad(
                            String.format("%s [%s–%s]", fmt(Text.median(ns)), fmt(Text.min(ns)), fmt(Text.max(ns))), 24)
                    + Text.rpad(dl, 11) + Text.rpad(dir, 6) + "  " + verdict + (capped ? " (워밍업 미수렴)" : ""));
            t2.add(Text.pad(key, 18)
                    + Text.rpad(fmt(Text.median(thrB)), 10)
                    + Text.rpad(fmt(Text.median(allB)), 10)
                    + Text.rpad(fmt(Text.median(thrCpu)), 10)
                    + Text.rpad(fmt(Text.median(cpu)), 10)
                    + Text.rpad(fmt(Text.median(gc)), 8));
        }
        OUT.println("① 시간 (ns/op, 라운드 중앙값 [범위]) · Δ = 같은 라운드 기준 대비");
        OUT.println(Text.pad("조건", 18) + Text.rpad("ns/op", 24) + Text.rpad("Δ", 11) + Text.rpad("방향", 6) + "  판정");
        t1.forEach(OUT::println);
        OUT.println("판정 '차이' = |Δ 중앙값| > A/A 최대×2 이고 모든 라운드가 같은 방향."
                + (c4.isEmpty() ? "" : " @4 는 none@4 대비, 판정은 1스레드 A/A 로."));
        OUT.println();
        OUT.println("② 할당 · CPU (op 하나당, 라운드 중앙값)");
        OUT.println(Text.pad("조건", 18)
                + Text.rpad("B 호출", 10)
                + Text.rpad("B 전체", 10)
                + Text.rpad("CPU 호출", 10)
                + Text.rpad("CPU 전체", 10)
                + Text.rpad("GC/백만", 8));
        t2.forEach(OUT::println);
        OUT.println("호출 = 부른 스레드만, 전체 = JVM 모든 스레드(비동기 일꾼 포함) · CPU 는 ns · @4 는 호출 칸이 없다.");
        // 조건별 덧붙임 값 (쓴 줄 / 보낸 줄, 버린 스팬 등)
        Set<String> extra = new LinkedHashSet<>(List.of(
                "written",
                "sent",
                "bytesPerLine",
                "spansReported",
                "spansDropped",
                "messagesDropped",
                "sentBytes",
                "pipedMB"));
        if (BATCH_DETAIL) {
            extra.addAll(List.of("nsMean", "slowFrac"));
        }
        OUT.println();
        OUT.println("③ 덧붙임 (라운드별 값)");
        for (String key : keys) {
            Map<String, List<String>> vals = new LinkedHashMap<>();
            for (Map<String, String> kv : rows) {
                String k = kv.get("threads").equals("1") ? kv.get("cond") : kv.get("cond") + "@" + kv.get("threads");
                if (k.equals(key)) {
                    for (String e : extra) {
                        if (kv.containsKey(e)) {
                            vals.computeIfAbsent(e, x -> new ArrayList<>()).add(kv.get(e));
                        }
                    }
                }
            }
            if (!vals.isEmpty()) {
                OUT.println("  " + Text.pad(key, 18) + vals);
            }
        }
    }

    /**
     * 같은 라운드 안에서 b − a. "차이" = 모든 라운드가 같은 방향이고, |차이 중앙값| 이 두 조건 각각의
     * 라운드 간 폭(최대−최소)보다 크다. 기준(none)이 2ns 라 A/A 잡음 바닥은 무거운 조건에 맞지 않아서 둔 판정.
     */
    static void summarizePairs(List<Map<String, String>> rows, String pairs) {
        if (pairs.isBlank()) {
            return;
        }
        OUT.println();
        OUT.println("④ 짝 비교 (같은 라운드의 b − a, ns/op)");
        OUT.println(Text.pad("a → b", 34) + Text.rpad("차이 중앙 [범위]", 26) + Text.rpad("방향", 6) + "  판정");
        for (String pr : pairs.split(",")) {
            String[] ab = pr.split(":");
            Map<String, Double> a = byRound(rows, ab[0]);
            Map<String, Double> b = byRound(rows, ab[1]);
            List<Double> d = new ArrayList<>();
            for (String r : a.keySet()) {
                if (b.containsKey(r)) {
                    d.add(b.get(r) - a.get(r));
                }
            }
            if (d.isEmpty()) {
                continue;
            }
            double md = Text.median(d);
            long same =
                    d.stream().filter(x -> Math.signum(x) == Math.signum(md)).count();
            List<Double> av = new ArrayList<>(a.values());
            List<Double> bv = new ArrayList<>(b.values());
            double spread = Math.max(Text.max(av) - Text.min(av), Text.max(bv) - Text.min(bv));
            String verdict = same == d.size() && Math.abs(md) > spread ? "차이" : "구분 못 함";
            OUT.println(Text.pad(ab[0] + " → " + ab[1], 34)
                    + Text.rpad(String.format("%+.1f [%+.1f, %+.1f]", md, Text.min(d), Text.max(d)), 26)
                    + Text.rpad(same + "/" + d.size(), 6) + "  " + verdict);
        }
        OUT.println("판정 '차이' = 모든 라운드가 같은 방향이고 |차이 중앙값| > 두 조건 중 큰 라운드 간 폭.");
    }

    static Map<String, Double> byRound(List<Map<String, String>> rows, String key) {
        Map<String, Double> m = new LinkedHashMap<>();
        for (Map<String, String> kv : rows) {
            String k = kv.get("threads").equals("1") ? kv.get("cond") : kv.get("cond") + "@" + kv.get("threads");
            if (k.equals(key)) {
                m.put(kv.get("round"), d(kv, "ns"));
            }
        }
        return m;
    }

    static String fmt(double v) {
        return Double.isNaN(v) ? "-" : v >= 100 ? String.format("%.0f", v) : String.format("%.1f", v);
    }

    static void summarizeKv(List<Map<String, String>> rows, List<String> conds) {
        OUT.println();
        for (String c : conds) {
            Map<String, List<String>> vals = new LinkedHashMap<>();
            for (Map<String, String> kv : rows) {
                if (kv.get("cond").equals(c)) {
                    kv.forEach((k, v) -> {
                        if (!Set.of("exp", "cond", "threads", "round", "pos", "prev")
                                .contains(k)) {
                            vals.computeIfAbsent(k, x -> new ArrayList<>()).add(v);
                        }
                    });
                }
            }
            OUT.println(c);
            vals.forEach((k, v) -> OUT.println("    " + Text.pad(k, 22) + String.join("  ", v)));
        }
    }

    static void writeTsv(Path p, List<Map<String, String>> rows) throws IOException {
        Set<String> cols = new LinkedHashSet<>();
        rows.forEach(r -> cols.addAll(r.keySet()));
        StringBuilder sb = new StringBuilder(String.join("\t", cols)).append('\n');
        for (Map<String, String> r : rows) {
            List<String> v = new ArrayList<>();
            cols.forEach(c -> v.add(r.getOrDefault(c, "")));
            sb.append(String.join("\t", v)).append('\n');
        }
        Files.writeString(p, sb);
    }

    /** 발열 · 메모리 상태를 남긴다 (지난 노트와 같은 방식). */
    static void env(Path out, String when) throws IOException, InterruptedException {
        StringBuilder sb = new StringBuilder("== " + when + " " + LocalDateTime.now() + "\n");
        for (String[] c : List.of(new String[] {"pmset", "-g", "therm"}, new String[] {"sysctl", "vm.swapusage"})) {
            Process p = new ProcessBuilder(c).redirectErrorStream(true).start();
            sb.append(new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
            p.waitFor();
        }
        Files.writeString(
                out.resolve("env.txt"),
                sb,
                java.nio.file.StandardOpenOption.CREATE,
                java.nio.file.StandardOpenOption.APPEND);
    }
}
