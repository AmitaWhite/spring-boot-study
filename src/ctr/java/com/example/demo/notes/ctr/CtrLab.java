package com.example.demo.notes.ctr;

import com.example.demo.notes.ctr.common.Opt;
import com.example.demo.notes.ctr.common.Text;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * docs/notes/container-jvm 실험의 지휘자. 호스트(macOS)에서 돌고, docker 로 컨테이너를 띄워 결과를 모은다.
 * <p>
 * 이미지: 받아 둔 eclipse-temurin:21-jdk 에 이 소스 세트의 클래스 · 라이브러리(build/ctr/app)와 레포 앱 jar 를
 * docker cp 로 넣어 ctr-lab:local 을 만든다(docker build 를 쓰지 않으니 네트워크에 묻지 않는다).
 * 컨테이너 이름은 모두 ctr-lab- 으로 시작하고, 실험이 끝나면 지운다. 호스트 포트는 127.0.0.1:18190 만 쓴다.
 * <p>
 * 시나리오: see · watch · oom · native · offheap · touch · burst · gc · startup
 */
public final class CtrLab {

    static final String BASE = "eclipse-temurin:21-jdk";
    static final String IMG = "ctr-lab:local";
    static final String CP = "/app/classes:/app/lib/*";
    static final String PKG = "com.example.demo.notes.ctr.";
    static final int PORT = 18190;
    static final HttpClient HTTP =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    static Opt o;
    static PrintWriter tsv;

    public static void main(String[] args) throws Exception {
        o = new Opt(args);
        String sc = o.str("scenario", "see");
        Path out = Path.of(o.str("out", "build/ctr-runs"));
        Files.createDirectories(out);
        tsv = new PrintWriter(Files.newBufferedWriter(out.resolve(sc + ".tsv")), true);
        System.out.println(
                "# " + sc + " · " + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")));
        cleanup();
        image();
        System.out.println("# "
                + sh(
                                30,
                                "docker",
                                "info",
                                "--format",
                                "VM: CPU {{.NCPU}}개 · 메모리 {{.MemTotal}}B · {{.OperatingSystem}} · cgroup v{{.CgroupVersion}}")
                        .out()
                        .trim());
        System.out.println("# 이미지 JDK: "
                + firstLine(
                        sh(60, "docker", "run", "--rm", IMG, "java", "-version").out()));
        long t0 = System.nanoTime();
        switch (sc) {
            case "see" -> see();
            case "watch" -> watch();
            case "oom" -> oom();
            case "native" -> nativeMem();
            case "offheap" -> offheap();
            case "touch" -> touch();
            case "burst" -> burst();
            case "gc" -> gc();
            case "startup" -> startup();
            default -> throw new IllegalArgumentException(sc);
        }
        cleanup();
        System.out.printf("# 걸린 시간 %.1f분%n", (System.nanoTime() - t0) / 6e10);
        tsv.close();
    }

    // ------------------------------------------------------------------ 1. JVM이 보는 것

    static void see() throws Exception {
        String[][] rows = {
            {"-m 256m --cpus=2", ""},
            {"-m 512m --cpus=2", ""},
            {"-m 1g --cpus=2", ""},
            {"-m 1700m --cpus=2", ""},
            {"-m 1800m --cpus=2", ""},
            {"-m 2g --cpus=2", ""},
            {"-m 3g --cpus=2", ""},
            {"--cpus=2", ""},
            {"-m 2g --cpus=0.5", ""},
            {"-m 2g --cpus=1", ""},
            {"-m 2g --cpus=1.5", ""},
            {"-m 2g --cpus=4", ""},
            {"-m 2g --cpuset-cpus=0", ""},
            {"-m 2g --cpuset-cpus=0,2", ""},
            {"-m 2g --cpuset-cpus=0-3", ""},
            {"-m 2g --cpus=4 --cpuset-cpus=0", ""},
            {"-m 2g --cpu-shares=512", ""},
            {"-m 2g", ""},
            {"", ""},
            {"-m 2g --cpus=1", "-XX:ActiveProcessorCount=8"},
            {"-m 2g", "-XX:ActiveProcessorCount=3"},
            {"-m 512m --cpus=2", "-XX:MaxRAMPercentage=75"},
            {"-m 512m --cpus=2", "-XX:-UseContainerSupport"},
        };
        int reps = o.i("reps", 2);
        String[] h = {"조건", "JVM 옵션", "CPU", "힙MB", "GC", "병렬GC", "동시GC", "JIT", "공용풀", "cpu.max", "swap.max"};
        int[] w = {34, 28, 4, 6, 7, 7, 7, 4, 7, 14, 12};
        header(h, w);
        tsv.println(String.join("\t", h) + "\trep");
        for (String[] r : rows) {
            String first = null;
            boolean same = true;
            for (int rep = 0; rep < reps; rep++) {
                List<String> cmd = docker("run", "--rm");
                cmd.addAll(split(r[0]));
                cmd.add(IMG);
                cmd.add("java");
                cmd.addAll(split(r[1]));
                cmd.addAll(List.of("-cp", CP, PKG + "box.Probe"));
                Map<String, String> kv = kv(sh(60, cmd).out());
                String line = String.join(
                        "\t",
                        r[0].isEmpty() ? "(제한 없음)" : r[0],
                        r[1],
                        kv.get("cpus"),
                        kv.get("heapMb"),
                        kv.get("gc"),
                        kv.get("pgc"),
                        kv.get("cgc"),
                        kv.get("cic"),
                        kv.get("fj"),
                        kv.get("cpuMax"),
                        mb(kv.get("swapMax")));
                tsv.println(line + "\t" + rep);
                if (first == null) {
                    first = line;
                } else if (!first.equals(line)) {
                    same = false;
                }
            }
            row(first.split("\t", -1), w);
            if (!same) {
                System.out.println("  ↑ 반복 사이에 값이 달랐다 (tsv 참고)");
            }
        }
        System.out.println("(같은 조건을 " + reps + "번씩 띄웠다. 다르면 표 아래에 적는다. 힙MB는 MaxHeapSize, swap.max는 MB)");
    }

    static String mb(String bytes) {
        if (bytes == null) {
            return "";
        }
        long v = Long.parseLong(bytes);
        return v < 0 ? (v == -1 ? "max" : "-") : String.valueOf(v >> 20);
    }

    // ------------------------------------------------------------------ 1. 실행 중에 제한을 바꾸면

    static void watch() throws Exception {
        int reps = o.i("reps", 3);
        for (int rep = 0; rep < reps; rep++) {
            String name = "ctr-lab-watch";
            sh(30, docker("rm", "-f", name));
            sh(
                    30,
                    list(
                            "docker",
                            "run",
                            "-d",
                            "--name",
                            name,
                            "--cpus=4",
                            "-m",
                            "1g",
                            IMG,
                            "java",
                            "-cp",
                            CP,
                            PKG + "box.Probe",
                            "watch",
                            "12"));
            Follow f = new Follow(name);
            System.out.println(f.await("WATCH start", 30_000));
            Thread.sleep(2000);
            for (String cpus : new String[] {"1", "2.5"}) {
                long a = System.nanoTime();
                sh(30, docker("update", "--cpus=" + cpus, name));
                long b = System.nanoTime();
                String line = f.await("WATCH change", 10_000);
                long c = System.nanoTime();
                System.out.printf(
                        "  #%d --cpus=%s: update 명령 %.0fms, 그 뒤 JVM이 보기까지 %.0fms | %s%n",
                        rep + 1, cpus, (b - a) / 1e6, (c - b) / 1e6, line);
                tsv.println(rep + "\t" + cpus + "\t" + (b - a) / 1e6 + "\t" + (c - b) / 1e6 + "\t" + line);
                Thread.sleep(2000);
            }
            f.close();
            sh(30, docker("rm", "-f", name));
        }
    }

    // ------------------------------------------------------------------ 2. 자바 OOM 과 137

    static void oom() throws Exception {
        String[][] arms = {
            {"25%", "-XX:MaxRAMPercentage=25", "off"},
            {"50%", "-XX:MaxRAMPercentage=50", "off"},
            {"75%", "-XX:MaxRAMPercentage=75", "off"},
            {"90%", "-XX:MaxRAMPercentage=90", "off"},
            {"90% 스왑 기본", "-XX:MaxRAMPercentage=90", "on"},
            {"50% + ExitOnOOM", "-XX:MaxRAMPercentage=50 -XX:+ExitOnOutOfMemoryError", "off"},
        };
        arms = pick(arms);
        int reps = o.i("reps", 3);
        String mem = o.str("mem", "512m");
        String[] h = {"조건", "힙MB", "쌓은MB", "cur MB", "스왑MB", "결말", "종료", "OOMKilled", "health", "oom_kill", "초"};
        int[] w = {18, 5, 7, 7, 7, 26, 5, 10, 7, 9, 5};
        System.out.println("-m " + mem + " --cpus=2, 8MB씩 붙잡다가 응답이 실패하면 멈춘다. 라운드마다 조건 순서를 섞는다.");
        header(h, w);
        tsv.println(String.join("\t", h) + "\trep\toomLine");
        for (int rep = 0; rep < reps; rep++) {
            for (String[] a : shuffled(arms, rep)) {
                String[] r = oomOnce(a, mem);
                row(r, w);
                tsv.println(String.join("\t", r) + "\t" + rep + "\t" + r[r.length - 1]);
            }
        }
    }

    static String[] oomOnce(String[] a, String mem) throws Exception {
        String name = "ctr-lab-oom";
        sh(30, docker("rm", "-f", name));
        List<String> cmd =
                docker("run", "-d", "--name", name, "-m", mem, "--cpus=2", "-p", "127.0.0.1:" + PORT + ":" + PORT);
        if ("off".equals(a[2])) {
            cmd.addAll(List.of("--memory-swap", mem));
        }
        cmd.addAll(List.of(IMG, "java"));
        cmd.addAll(split(a[1]));
        cmd.addAll(List.of(
                "-cp",
                CP,
                PKG + "app.CtrApp",
                "--server.port=" + PORT,
                "--management.endpoints.web.exposure.include=health"));
        sh(60, cmd);
        Follow f = new Follow(name);
        String ready = f.await("READY", 90_000);
        assertSwap(name, a[2]);
        long t0 = System.nanoTime();
        String last = "";
        long maxCur = 0;
        long maxSwap = 0;
        int held = 0;
        for (int step = 0; step < 250; step++) {
            try {
                var res = get("/leak?mb=8", 20);
                if (res.statusCode() != 200) {
                    break;
                }
                last = res.body();
                Map<String, String> kv = kvSpace(last);
                held = Integer.parseInt(kv.get("held"));
                maxCur = Math.max(maxCur, Long.parseLong(kv.get("cur")));
                maxSwap = Math.max(maxSwap, Long.parseLong(kv.get("swap")));
            } catch (IOException e) {
                break; // 연결이 끊겼다(프로세스가 죽었거나 응답을 못 한다)
            }
        }
        double secs = (System.nanoTime() - t0) / 1e9;
        Thread.sleep(1500);
        String[] st = inspect(name);
        String health = "-";
        String oomKill = "-";
        if ("true".equals(st[0])) {
            health = String.valueOf(status("/actuator/health"));
            oomKill = String.valueOf(events(name).getOrDefault("oom_kill", -1L));
        }
        String logs = sh(30, docker("logs", name)).out();
        String oomLine = "";
        for (String l : logs.split("\n")) {
            if (l.contains("OutOfMemoryError")) {
                oomLine = l.trim();
                break;
            }
        }
        String outcome = "true".equals(st[0])
                ? (oomLine.isEmpty() ? "살아 있음, OOM 줄 없음" : "자바 OOM, 프로세스 살아 있음")
                : "true".equals(st[2]) ? "죽음: 커널 OOM kill" : (oomLine.isEmpty() ? "죽음" : "죽음: 자바 OOM 뒤 종료");
        f.close();
        sh(30, docker("rm", "-f", name));
        String heapMb = kvSpace(ready).getOrDefault("heapMb", "?");
        return new String[] {
            a[0],
            heapMb,
            String.valueOf(held),
            String.valueOf(maxCur),
            String.valueOf(maxSwap),
            outcome,
            st[1],
            st[2],
            health,
            oomKill,
            String.format("%.0f", secs),
            oomLine
        };
    }

    // ------------------------------------------------------------------ 3. 힙 밖 메모리는 어디로

    static void nativeMem() throws Exception {
        String[][] arms = {{"Serial (기본)", ""}, {"G1", "-XX:+UseG1GC"}};
        int reps = o.i("reps", 3);
        String mem = o.str("mem", "768m");
        String[] cats = {
            "Java Heap",
            "Class",
            "Thread",
            "Code",
            "GC",
            "Compiler",
            "Internal",
            "Other",
            "Symbol",
            "Native Memory Tracking",
            "Shared class space",
            "Arena Chunk",
            "Metaspace"
        };
        System.out.println(
                "-m " + mem + " --cpus=2 (스왑 끔), -XX:NativeMemoryTracking=summary. /ping 3000번 뒤 3초 쉬고 읽는다.");
        System.out.println("cgroup 파일은 jcmd(그 자체가 JVM) 보다 먼저 읽는다.");
        for (int rep = 0; rep < reps; rep++) {
            for (String[] a : shuffled(arms, rep)) {
                String name = "ctr-lab-native";
                sh(30, docker("rm", "-f", name));
                List<String> cmd = docker(
                        "run",
                        "-d",
                        "--name",
                        name,
                        "-m",
                        mem,
                        "--memory-swap",
                        mem,
                        "--cpus=2",
                        "-p",
                        "127.0.0.1:" + PORT + ":" + PORT,
                        IMG,
                        "java",
                        "-XX:NativeMemoryTracking=summary");
                cmd.addAll(split(a[1]));
                cmd.addAll(List.of("-cp", CP, PKG + "app.CtrApp", "--server.port=" + PORT));
                sh(60, cmd);
                Follow f = new Follow(name);
                f.await("READY", 90_000);
                assertSwap(name, "off");
                for (int k = 0; k < 3000; k++) {
                    get("/ping", 5);
                }
                Thread.sleep(3000);
                String cg = sh(
                                20,
                                docker(
                                        "exec",
                                        name,
                                        "sh",
                                        "-c",
                                        "cat /sys/fs/cgroup/memory.current; grep -E '^(anon|file|kernel|kernel_stack|sock|shmem) ' "
                                                + "/sys/fs/cgroup/memory.stat; grep VmRSS /proc/1/status"))
                        .out();
                String nmt = sh(60, docker("exec", name, "jcmd", "-J-Xmx16m", "1", "VM.native_memory", "summary"))
                        .out();
                Map<String, Long> m = new LinkedHashMap<>();
                String[] cl = cg.trim().split("\n");
                m.put("memory.current", Long.parseLong(cl[0].trim()) >> 20);
                for (String l : cl) {
                    String[] p = l.trim().split("\\s+");
                    if (p.length >= 2 && !l.startsWith("VmRSS")) {
                        m.put("stat." + p[0], Long.parseLong(p[1]) >> 20);
                    } else if (l.startsWith("VmRSS")) {
                        m.put("RSS", Long.parseLong(p[1]) >> 10);
                    }
                }
                Map<String, long[]> nm = parseNmt(nmt);
                // 페이지 캐시: 1GB 파일을 컨테이너 안에 쓴다
                sh(
                        120,
                        docker(
                                "exec",
                                name,
                                "dd",
                                "if=/dev/zero",
                                "of=/tmp/big",
                                "bs=1M",
                                "count=1024",
                                "status=none"));
                String pc = sh(
                                20,
                                docker(
                                        "exec",
                                        name,
                                        "sh",
                                        "-c",
                                        "cat /sys/fs/cgroup/memory.current; grep -E '^(anon|file) ' /sys/fs/cgroup/memory.stat; "
                                                + "grep oom_kill /sys/fs/cgroup/memory.events"))
                        .out();
                int health = status("/actuator/health");
                sh(30, docker("exec", name, "rm", "-f", "/tmp/big"));
                f.close();
                sh(30, docker("rm", "-f", name));
                System.out.printf("%n## %s #%d%n", a[0], rep + 1);
                System.out.println("cgroup · proc (MB): " + m);
                System.out.printf("  %-24s %10s %10s%n", "NMT 범주", "예약 MB", "커밋 MB");
                for (String c : cats) {
                    long[] v = nm.get(c);
                    if (v != null) {
                        System.out.printf("  %-24s %10.1f %10.1f%n", c, v[0] / 1024.0, v[1] / 1024.0);
                        tsv.println(a[0] + "\t" + rep + "\t" + c + "\t" + v[0] + "\t" + v[1]);
                    }
                }
                long[] tot = nm.get("Total");
                if (tot != null) {
                    System.out.printf("  %-24s %10.1f %10.1f%n", "Total", tot[0] / 1024.0, tot[1] / 1024.0);
                    tsv.println(a[0] + "\t" + rep + "\tTotal\t" + tot[0] + "\t" + tot[1]);
                }
                String[] pl = pc.trim().split("\n");
                System.out.println("1GB 파일을 쓴 뒤: memory.current " + (Long.parseLong(pl[0].trim()) >> 20) + "MB · "
                        + String.join(" · ", Arrays.copyOfRange(pl, 1, pl.length)) + " · health " + health);
                tsv.println(a[0] + "\t" + rep + "\tcg\t" + m + "\t" + String.join("|", pl) + "\t" + health);
            }
        }
    }

    /** "-  Java Heap (reserved=…KB, committed=…KB)" 와 "Total: reserved=…KB, committed=…KB" 를 KB 로. */
    static Map<String, long[]> parseNmt(String s) {
        Map<String, long[]> m = new LinkedHashMap<>();
        Pattern cat = Pattern.compile(
                "^-\\s+(.+?) \\(reserved=(\\d+)KB, committed=(\\d+)KB[,)]"); // Shared class space 는 readonly= 가 더 붙는다
        Pattern tot = Pattern.compile("^Total: reserved=(\\d+)KB, committed=(\\d+)KB");
        for (String l : s.split("\n")) {
            String t = l.trim();
            Matcher a = cat.matcher(t);
            if (a.find()) {
                m.put(a.group(1).trim(), new long[] {Long.parseLong(a.group(2)), Long.parseLong(a.group(3))});
            }
            Matcher b = tot.matcher(t);
            if (b.find()) {
                m.put("Total", new long[] {Long.parseLong(b.group(1)), Long.parseLong(b.group(2))});
            }
        }
        return m;
    }

    // ------------------------------------------------------------------ 4. 힙은 멀쩡한데 죽는다

    static void offheap() throws Exception {
        String[][] arms = {
            {"direct 기본", "", "direct"},
            {"direct 상한 1g", "-XX:MaxDirectMemorySize=1g", "direct"},
            {"스레드 2000개", "", "threads 2000"},
        };
        arms = pick(arms);
        int reps = o.i("reps", 3);
        String[] h = {"조건", "마지막 줄", "종료", "OOMKilled"};
        int[] w = {16, 80, 5, 10};
        System.out.println("-m 512m --cpus=2 (스왑 끔)");
        header(h, w);
        for (int rep = 0; rep < reps; rep++) {
            for (String[] a : shuffled(arms, rep)) {
                String name = "ctr-lab-off";
                sh(30, docker("rm", "-f", name));
                List<String> cmd =
                        docker("run", "--name", name, "-m", "512m", "--memory-swap", "512m", "--cpus=2", IMG, "java");
                cmd.addAll(split(a[1]));
                cmd.addAll(List.of("-cp", CP, PKG + "box.Hog"));
                cmd.addAll(split(a[2]));
                String outp = sh(180, cmd).out();
                String[] st = inspect(name);
                sh(30, docker("rm", "-f", name));
                String lastLine = "";
                for (String l : outp.split("\n")) {
                    if (l.startsWith("HELD") || l.startsWith("JAVA_OOM") || l.startsWith("THREADS")) {
                        lastLine = l.trim();
                    }
                }
                row(new String[] {a[0], lastLine, st[1], st[2]}, w);
                tsv.println(a[0] + "\t" + rep + "\t" + lastLine + "\t" + st[1] + "\t" + st[2]);
            }
        }
    }

    // ------------------------------------------------------------------ 5. 예약과 실제로 쓴 것

    static void touch() throws Exception {
        String[][] arms = {
            {"기본", ""},
            {"Xms=Xmx 400m", "-Xms400m -Xmx400m"},
            {"400m + PreTouch", "-Xms400m -Xmx400m -XX:+AlwaysPreTouch"},
            {"480m + PreTouch", "-Xms480m -Xmx480m -XX:+AlwaysPreTouch"},
            {"500m + PreTouch", "-Xms500m -Xmx500m -XX:+AlwaysPreTouch"},
        };
        arms = pick(arms);
        int reps = o.i("reps", 3);
        String[] h = {"조건", "결과", "종료", "OOMKilled"};
        int[] w = {18, 76, 5, 10};
        System.out.println("-m 512m --cpus=2 (스왑 끔), Serial GC. 2초 뒤 memory.current · RSS");
        header(h, w);
        for (int rep = 0; rep < reps; rep++) {
            for (String[] a : shuffled(arms, rep)) {
                String name = "ctr-lab-touch";
                sh(30, docker("rm", "-f", name));
                List<String> cmd =
                        docker("run", "--name", name, "-m", "512m", "--memory-swap", "512m", "--cpus=2", IMG, "java");
                cmd.addAll(split(a[1]));
                cmd.addAll(List.of("-cp", CP, PKG + "box.Hog", "idle"));
                String outp = sh(60, cmd).out();
                String[] st = inspect(name);
                sh(30, docker("rm", "-f", name));
                String line = "";
                for (String l : outp.split("\n")) {
                    if (l.startsWith("IDLE")) {
                        line = l.trim();
                    }
                }
                row(new String[] {a[0], line.isEmpty() ? "(출력 없음)" : line, st[1], st[2]}, w);
                tsv.println(a[0] + "\t" + rep + "\t" + line + "\t" + st[1] + "\t" + st[2]);
            }
        }
    }

    // ------------------------------------------------------------------ 6. 쿼터의 절벽

    static void burst() throws Exception {
        String[][] conds = {
            {"쿼터 2 (주기 100ms)", "--cpus=2"},
            {"cpuset 0,2", "--cpuset-cpus=0,2"},
            {"쿼터 2 (주기 10ms)", "--cpu-period=10000 --cpu-quota=20000"},
        };
        String[] loads = o.str("loads", "2x40,8x20,8x30").split(",");
        int n = o.i("n", 100);
        int reps = o.i("reps", 3);
        String[] h = {"조건", "일", "CPU ms", "p50", "p90", "최대", "막힘/회", "막힌 ms/회"};
        int[] w = {22, 7, 7, 7, 7, 7, 8, 10};
        System.out.println("폭주 하나 = 스레드 k개 × CPU w ms. " + n + "번(그 앞 10번은 데우기로 버림), 사이 300~399ms. -m 1g. 단위 ms");
        header(h, w);
        tsv.println("cond\tload\trep\tkv");
        for (int rep = 0; rep < reps; rep++) {
            List<String[]> cells = new ArrayList<>();
            for (String[] c : conds) {
                for (String l : loads) {
                    cells.add(new String[] {c[0], c[1], l});
                }
            }
            Collections.shuffle(cells, new java.util.Random(new SplittableRandom(91L * 1000 + rep).nextLong()));
            for (String[] c : cells) {
                String[] kw = c[2].split("x");
                List<String> cmd = docker("run", "--rm", "-m", "1g", "--memory-swap", "1g");
                cmd.addAll(split(c[1]));
                cmd.addAll(List.of(IMG, "java", "-cp", CP, PKG + "box.Burst", kw[0], kw[1], String.valueOf(n)));
                Map<String, String> kv = kv(sh(600, cmd).out());
                row(
                        new String[] {
                            c[0],
                            c[2],
                            kv.get("cpuMsPerBurst"),
                            kv.get("p50"),
                            kv.get("p90"),
                            kv.get("max"),
                            String.format("%.2f", Double.parseDouble(kv.get("throttled")) / n),
                            kv.get("throttledMsPerBurst")
                        },
                        w);
                tsv.println(c[0] + "\t" + c[2] + "\t" + rep + "\t" + kv);
            }
        }
    }

    // ------------------------------------------------------------------ 7. CPU 1개에서의 GC

    static void gc() throws Exception {
        String[][] arms = {
            {"Serial (기본)", "--cpus=1", ""},
            {"G1", "--cpus=1", "-XX:+UseG1GC"},
            {"G1 + AP=8", "--cpus=1", "-XX:+UseG1GC -XX:ActiveProcessorCount=8"},
            {"Serial · cpuset 1개", "--cpuset-cpus=2", ""},
            {"G1 · cpuset 1개", "--cpuset-cpus=2", "-XX:+UseG1GC"},
        };
        arms = pick(arms);
        int reps = o.i("reps", 5);
        String gb = o.str("gb", "4");
        String live = o.str("live", "100");
        String[] h = {"조건", "벽시계 s", "CPU s", "멈춤 수", "멈춤 합 ms", "멈춤 최대", "막힌 ms"};
        int[] w = {20, 9, 7, 8, 11, 10, 8};
        System.out.println(
                "-m 512m (스왑 끔) -Xmx256m, 총 " + gb + "GB 할당 · live " + live + "MB. 멈춤은 -Xlog:gc 파일의 Pause 줄");
        header(h, w);
        Pattern pause = Pattern.compile("Pause .* (\\d+\\.\\d+)ms");
        for (int rep = 0; rep < reps; rep++) {
            for (String[] a : shuffled(arms, rep)) {
                List<String> cmd = docker("run", "--rm", "-m", "512m", "--memory-swap", "512m");
                cmd.addAll(split(a[1]));
                // GC 로그는 파일로 뺀다: 표준 출력에 섞이면 결과 줄 한가운데 끼어들 수 있다
                cmd.addAll(List.of(
                        IMG,
                        "sh",
                        "-c",
                        "java -Xmx256m -Xlog:gc:file=/tmp/gc.log " + a[2] + " -cp '" + CP + "' " + PKG + "box.GcWork "
                                + gb + " " + live + " && cat /tmp/gc.log"));
                String outp = sh(600, cmd).out();
                int cnt = 0;
                double sum = 0;
                double max = 0;
                for (String l : outp.split("\n")) {
                    Matcher m = pause.matcher(l);
                    if (m.find()) {
                        double v = Double.parseDouble(m.group(1));
                        cnt++;
                        sum += v;
                        max = Math.max(max, v);
                    }
                }
                Map<String, String> kv = kv(outp);
                row(
                        new String[] {
                            a[0],
                            kv.get("wallS"),
                            kv.get("cpuS"),
                            String.valueOf(cnt),
                            String.format("%.0f", sum),
                            String.format("%.1f", max),
                            kv.get("throttledMs")
                        },
                        w);
                tsv.println(a[0] + "\t" + rep + "\t" + kv + "\tpauses=" + cnt + "\tsum=" + sum + "\tmax=" + max);
            }
        }
    }

    // ------------------------------------------------------------------ 8. CPU 수와 시작 시간

    static void startup() throws Exception {
        String[] cpus = o.str("cpus", "0.5,1,2,4").split(",");
        String[] apps = o.str("apps", "ctr,demo").split(",");
        int reps = o.i("reps", 6);
        Pattern started = Pattern.compile("Started (\\w+) in ([\\d.]+) seconds \\(process running for ([\\d.]+)\\)");
        String[] h = {"앱", "CPU", "회", "Started s", "JVM 뜬 뒤 s", "막힘", "막힌 ms"};
        int[] w = {6, 5, 3, 10, 12, 6, 8};
        System.out.println("-m 1g (스왑 끔). 1라운드는 버린다(디스크 캐시가 차갑다). 라운드마다 순서를 섞는다.");
        header(h, w);
        for (int rep = 0; rep < reps; rep++) {
            List<String[]> cells = new ArrayList<>();
            for (String app : apps) {
                for (String c : cpus) {
                    cells.add(new String[] {app, c});
                }
            }
            Collections.shuffle(cells, new java.util.Random(new SplittableRandom(53L * 1000 + rep).nextLong()));
            for (String[] c : cells) {
                String name = "ctr-lab-start";
                sh(30, docker("rm", "-f", name));
                List<String> cmd = docker(
                        "run", "-d", "--name", name, "-m", "1g", "--memory-swap", "1g", "--cpus=" + c[1], IMG, "java");
                if ("ctr".equals(c[0])) {
                    cmd.addAll(List.of("-cp", CP, PKG + "app.CtrApp", "--server.port=" + PORT));
                } else {
                    cmd.addAll(List.of("-jar", "/app/demo.jar", "--server.port=" + PORT));
                }
                sh(60, cmd);
                Follow f = new Follow(name);
                String line = f.await("Started ", 180_000);
                String cs = sh(20, docker("exec", name, "cat", "/sys/fs/cgroup/cpu.stat"))
                        .out();
                f.close();
                sh(30, docker("rm", "-f", name));
                Matcher m = started.matcher(line);
                Map<String, String> st = kvSpace(cs.replace('\n', ' ').replaceAll("(\\w+) (\\d+)", "$1=$2"));
                boolean ok = m.find();
                String s1 = ok ? m.group(2) : "?";
                String s2 = ok ? m.group(3) : "?";
                String thr = st.getOrDefault("nr_throttled", "?");
                String thrMs = st.containsKey("throttled_usec")
                        ? String.valueOf(Long.parseLong(st.get("throttled_usec")) / 1000)
                        : "?";
                row(new String[] {c[0], c[1], String.valueOf(rep + 1), s1, s2, thr, thrMs}, w);
                tsv.println(c[0] + "\t" + c[1] + "\t" + rep + "\t" + s1 + "\t" + s2 + "\t" + thr + "\t" + thrMs);
            }
        }
    }

    // ------------------------------------------------------------------ 도구

    record Res(int code, String out) {}

    static Res sh(int timeoutS, String... cmd) throws IOException, InterruptedException {
        return sh(timeoutS, List.of(cmd));
    }

    static Res sh(int timeoutS, List<String> cmd) throws IOException, InterruptedException {
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        StringBuilder sb = new StringBuilder();
        Thread t = Thread.ofVirtual().start(() -> {
            try (var r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String l;
                while ((l = r.readLine()) != null) {
                    synchronized (sb) {
                        sb.append(l).append('\n');
                    }
                }
            } catch (IOException ignored) {
                // 끝
            }
        });
        if (!p.waitFor(timeoutS, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            throw new IllegalStateException("시간 초과: " + cmd);
        }
        t.join(2000);
        synchronized (sb) {
            return new Res(p.exitValue(), sb.toString());
        }
    }

    static List<String> docker(String... a) {
        List<String> l = new ArrayList<>();
        l.add("docker");
        l.addAll(List.of(a));
        return l;
    }

    static List<String> list(String... a) {
        return new ArrayList<>(List.of(a));
    }

    static List<String> split(String s) {
        return s.isBlank()
                ? new ArrayList<>()
                : new ArrayList<>(List.of(s.trim().split("\\s+")));
    }

    /** 받아 둔 기본 이미지에 클래스 · 라이브러리 · 레포 앱 jar 를 넣어 ctr-lab:local 로 저장한다. */
    static void image() throws Exception {
        String dist = o.str("dist", "build/ctr/app");
        String demo = o.str("demo", "build/libs/demo-0.0.1-SNAPSHOT.jar");
        sh(30, docker("rm", "-f", "ctr-lab-img"));
        must(sh(60, docker("create", "--name", "ctr-lab-img", BASE, "true")));
        must(sh(120, docker("cp", dist, "ctr-lab-img:/app")));
        if (Files.exists(Path.of(demo))) {
            must(sh(120, docker("cp", demo, "ctr-lab-img:/app/demo.jar")));
        }
        must(sh(120, docker("commit", "ctr-lab-img", IMG)));
        sh(30, docker("rm", "-f", "ctr-lab-img"));
    }

    static void must(Res r) {
        if (r.code() != 0) {
            throw new IllegalStateException(r.out());
        }
    }

    /** 이 실험이 띄운 컨테이너(ctr-lab-*)만 지운다. */
    static void cleanup() throws Exception {
        String ids =
                sh(30, docker("ps", "-aq", "--filter", "name=^ctr-lab-")).out().trim();
        if (!ids.isEmpty()) {
            List<String> cmd = docker("rm", "-f");
            cmd.addAll(List.of(ids.split("\\s+")));
            sh(60, cmd);
        }
    }

    /** {Running, ExitCode, OOMKilled} */
    static String[] inspect(String name) throws Exception {
        String s = sh(30, docker("inspect", "-f", "{{.State.Running}} {{.State.ExitCode}} {{.State.OOMKilled}}", name))
                .out()
                .trim();
        String[] p = s.split("\\s+");
        return p.length == 3 ? p : new String[] {"?", "?", "?"};
    }

    static Map<String, Long> events(String name) throws Exception {
        Map<String, Long> m = new LinkedHashMap<>();
        for (String l : sh(20, docker("exec", name, "cat", "/sys/fs/cgroup/memory.events"))
                .out()
                .split("\n")) {
            String[] p = l.trim().split("\\s+");
            if (p.length == 2) {
                m.put(p[0], Long.parseLong(p[1]));
            }
        }
        return m;
    }

    /** 스왑을 끈 조건(off)은 memory.swap.max 가 0 이어야 한다. 아니면 멈춘다. */
    static void assertSwap(String name, String mode) throws Exception {
        String v = sh(20, docker("exec", name, "cat", "/sys/fs/cgroup/memory.swap.max"))
                .out()
                .trim();
        if ("off".equals(mode) && !"0".equals(v)) {
            throw new IllegalStateException("스왑이 꺼지지 않았다: memory.swap.max=" + v);
        }
    }

    static HttpResponse<String> get(String path, int timeoutS) throws IOException, InterruptedException {
        return HTTP.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + PORT + path))
                        .timeout(Duration.ofSeconds(timeoutS))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    static int status(String path) {
        try {
            return get(path, 5).statusCode();
        } catch (Exception e) {
            return -1;
        }
    }

    /** "KV a=1;b=2" 한 줄을 찾아 맵으로. */
    static Map<String, String> kv(String out) {
        Map<String, String> m = new LinkedHashMap<>();
        for (String l : out.split("\n")) {
            if (l.startsWith("KV ")) {
                for (String p : l.substring(3).trim().split(";")) {
                    int i = p.indexOf('=');
                    if (i > 0) {
                        m.put(p.substring(0, i), p.substring(i + 1));
                    }
                }
            }
        }
        return m;
    }

    /** "a=1 b=2" 꼴. */
    static Map<String, String> kvSpace(String s) {
        Map<String, String> m = new LinkedHashMap<>();
        for (String p : s.trim().split("\\s+")) {
            int i = p.indexOf('=');
            if (i > 0) {
                m.put(p.substring(0, i), p.substring(i + 1));
            }
        }
        return m;
    }

    static String firstLine(String s) {
        return s.trim().split("\n")[0];
    }

    /** --ct.arms=25%,90% 처럼 일부 조건만 고르기. 없으면 전부. */
    static String[][] pick(String[][] arms) {
        if (!o.has("arms")) {
            return arms;
        }
        // 이름 안의 공백은 _ 로 적는다 (-Pargs 는 공백으로 쪼개진다): --ct.arms=480m_+_PreTouch
        List<String> want = Arrays.stream(o.str("arms", "").split(","))
                .map(x -> x.replace('_', ' '))
                .toList();
        return Arrays.stream(arms).filter(a -> want.contains(a[0])).toArray(String[][]::new);
    }

    /** 라운드마다 조건 순서를 섞는다. 씨앗은 SplittableRandom 으로 흩는다(연속된 씨앗의 첫 값이 같아지는 문제를 피한다). */
    static List<String[]> shuffled(String[][] arms, int rep) {
        List<String[]> l = new ArrayList<>(List.of(arms));
        Collections.shuffle(l, new java.util.Random(new SplittableRandom(29L * 1000 + rep).nextLong()));
        return l;
    }

    static void header(String[] h, int[] w) {
        row(h, w);
        int total = Arrays.stream(w).sum() + w.length - 1;
        System.out.println("-".repeat(Math.min(total, 160)));
    }

    static void row(String[] cells, int[] w) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < w.length && i < cells.length; i++) {
            String c = cells[i] == null ? "" : cells[i];
            sb.append(i == 0 || i == 1 && w[1] > 20 ? Text.pad(c, w[i]) : Text.rpad(c, w[i]))
                    .append(' ');
        }
        System.out.println(sb.toString().stripTrailing());
        System.out.flush();
    }

    /** docker logs -f 를 따라가며 줄을 큐에 쌓는다. */
    static final class Follow implements AutoCloseable {
        final Process p;
        final BlockingQueue<String> q = new LinkedBlockingQueue<>();

        Follow(String name) throws IOException {
            p = new ProcessBuilder("docker", "logs", "-f", name)
                    .redirectErrorStream(true)
                    .start();
            Thread.ofVirtual().start(() -> {
                try (var r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                    String l;
                    while ((l = r.readLine()) != null) {
                        q.add(l);
                    }
                } catch (IOException ignored) {
                    // 끝
                }
            });
        }

        String await(String contains, long ms) throws InterruptedException {
            long end = System.currentTimeMillis() + ms;
            while (System.currentTimeMillis() < end) {
                String l = q.poll(200, TimeUnit.MILLISECONDS);
                if (l != null && l.contains(contains)) {
                    return l;
                }
            }
            throw new IllegalStateException("기다린 줄이 안 나왔다: " + contains);
        }

        @Override
        public void close() {
            p.destroy();
        }
    }
}
