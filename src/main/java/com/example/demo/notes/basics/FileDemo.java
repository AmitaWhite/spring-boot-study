package com.example.demo.notes.basics;

import java.io.BufferedWriter;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 기초 09 — 파일과 디스크. 문서의 절마다 실험이 하나씩 있다.
 *
 *   ./gradlew -q runMain -Pmain=com.example.demo.notes.basics.FileDemo -Pargs=1
 *
 * 1 · 5: 맥(또는 리눅스)에서 바로 돈다. 파일은 build/files-demo/ 에 만들고 끝나면 지운다.
 * 2: 문서는 컨테이너의 /data 에서 돌린다(맥에서도 돌지만 빈 공간 숫자가 조금 늦게 바뀐다).
 * 3 · 4: 디스크를 채우거나 열린 파일 한도를 넘기는 실험이라, 크기를 준 /data 와 한도 256 을 준
 *        컨테이너 안에서만 돈다. 그 밖의 곳에서 부르면 아무것도 하지 않는다. 명령은 문서에 있다.
 */
public class FileDemo {

    static final Path DIR = Path.of("build", "files-demo");

    public static void main(String[] args) throws Exception {
        String arg = args.length > 0 ? args[0] : "";
        switch (arg) {
            case "1" -> section1();
            case "2" -> section2();
            case "3" -> section3();
            case "4" -> section4();
            case "5" -> section5();
            case "5-writer" -> slowWriter(Path.of(args[1]), args[2].equals("atomic")); // 5절에서 따로 띄우는 JVM
            default -> System.out.println("인자는 1 ~ 5 중 하나다(그 절만): " + arg);
        }
    }

    // ------------------------------------------------------------------
    // 1절 · 파일 크기는 셋이다 — ls · du · df
    // ------------------------------------------------------------------

    static void section1() throws Exception {
        System.out.println("## 1절 · 같은 파일, 크기 셋");
        Files.createDirectories(DIR);
        Path tiny = DIR.resolve("tiny.txt");
        Path full = DIR.resolve("full.bin");
        Path sparse = DIR.resolve("sparse.bin");
        Files.writeString(tiny, "a"); // 1바이트
        Files.write(full, new byte[100 * 1024 * 1024]); // 0을 100MB 실제로 쓴다
        try (var f = new RandomAccessFile(sparse.toFile(), "rw")) {
            f.setLength(100L * 1024 * 1024); // 길이만 100MB로 늘린다
        }
        System.out.println("  파일          ls 크기(바이트)   du 차지한 공간(KB)");
        for (Path p : List.of(tiny, full, sparse)) {
            System.out.printf("  %-12s %,15d %,20d%n", p.getFileName(), Files.size(p), Long.parseLong(du(p)));
        }
        deleteAll();
        System.out.println();
    }

    // ------------------------------------------------------------------
    // 2절 · 지웠는데 공간이 안 돌아온다
    // ------------------------------------------------------------------

    static void section2() throws Exception {
        boolean linux = Files.isDirectory(Path.of("/proc/self/fd"));
        Path dir = Files.isWritable(Path.of("/data")) ? Path.of("/data") : DIR;
        System.out.println("## 2절 · 300MB 로그 파일을 누가 열어 둔 채 지운다 (" + dir + ")");
        Files.createDirectories(dir);
        FileStore store = Files.getFileStore(dir);
        System.out.printf("  처음 빈 공간               = %,5d MB%n", freeMb(store));
        Path log = dir.resolve("app.log");
        writeMegabytes(log, 300);
        System.out.printf("  300MB 쓴 뒤                = %,5d MB%n", freeMb(store));

        try (InputStream in = new FileInputStream(log.toFile())) { // 누군가 읽는 중
            Files.delete(log);
            System.out.printf("  지운 뒤 (아직 열려 있음)   = %,5d MB   목록에 보이나? %s%n", freeMb(store), Files.exists(log));
            System.out.println("  이 프로세스가 열어 둔 파일 중 지워진 것:");
            if (linux) {
                try (var fds = Files.list(Path.of("/proc/self/fd"))) {
                    for (Path fd : fds.toList()) {
                        try {
                            String target = Files.readSymbolicLink(fd).toString();
                            if (target.contains("(deleted)")) {
                                System.out.println("    /proc/self/fd/" + fd.getFileName() + " -> " + target);
                            }
                        } catch (IOException ignored) {
                            // 목록을 읽는 사이 닫힌 fd
                        }
                    }
                }
            } else {
                for (String line : run("lsof", "-a", "-p", pid(), "+L1")) {
                    String[] c = line.trim().split("\\s+");
                    if (c.length >= 9 && c[3].endsWith("r")) {
                        System.out.printf("    FD=%s 크기=%s 링크 수=%s%n", c[3], c[6], c[7]);
                    }
                }
            }
        }
        System.out.printf("  닫은 뒤                    = %,5d MB%n", freeMb(store));
        if (!linux) { // APFS 는 빈 공간 숫자가 조금 늦게 바뀐다. 10ms 마다 다시 읽는다
            long closed = System.nanoTime();
            long start = freeMb(store);
            // 다른 프로그램의 쓰기로도 숫자는 움직이니, 250MB 넘게 늘 때까지 기다린다
            while (freeMb(store) < start + 250 && System.nanoTime() - closed < 5_000_000_000L) {
                Thread.sleep(10);
            }
            System.out.printf(
                    "  닫고 %,3d ms 뒤             = %,5d MB%n", (System.nanoTime() - closed) / 1_000_000, freeMb(store));
        }
        if (dir == DIR) deleteAll();
        System.out.println();
    }

    // ------------------------------------------------------------------
    // 3절 · 디스크가 꽉 차면 (컨테이너의 20MB 디스크 /data 에서만)
    // ------------------------------------------------------------------

    static void section3() throws Exception {
        Path data = Path.of("/data");
        if (!Files.isWritable(data) || Files.getFileStore(data).getTotalSpace() > 64L << 20) {
            System.out.println("3절은 크기를 제한한 디스크(/data, 64MB 이하)에서만 돈다. 문서 3절의 docker 명령으로 부른다.");
            return;
        }
        System.out.println("## 3절 · 20MB 디스크에 로그를 계속 쓴다 (1MB씩, 안 들어가면 4KB씩, 그다음 1바이트씩)");
        Path log = data.resolve("app.log");
        long written = 0;
        IOException last = null;
        try (var out = Files.newOutputStream(log)) {
            for (int chunk : new int[] {1024 * 1024, 4096, 1}) {
                byte[] buf = new byte[chunk];
                try {
                    while (true) {
                        out.write(buf);
                        out.flush();
                        written += chunk;
                    }
                } catch (IOException e) {
                    last = e; // 이 크기로는 더 안 들어간다 → 더 작게
                }
            }
        } catch (IOException e) {
            last = e; // 닫을 때도 같은 예외가 날 수 있다
        }
        System.out.printf("  %,d 바이트 쓴 뒤 → %s: %s%n", written, last.getClass().getName(), last.getMessage());
        FileStore st = Files.getFileStore(data);
        System.out.printf("  app.log 크기 = %,d 바이트, 남은 공간 = %,d 바이트%n", Files.size(log), st.getUsableSpace());

        System.out.println("  이제 다른 파일에 한 줄 쓰기:");
        try {
            Files.writeString(data.resolve("settings.properties"), "mode=on\n");
            System.out.println("    성공");
        } catch (IOException e) {
            System.out.println("    " + e.getClass().getName() + ": " + e.getMessage());
            System.out.println("    settings.properties 는 생겼나? " + Files.exists(data.resolve("settings.properties"))
                    + ", 크기 = "
                    + (Files.exists(data.resolve("settings.properties"))
                            ? Files.size(data.resolve("settings.properties"))
                            : -1));
        }
        Files.delete(log);
        System.out.println("  app.log 를 지운 뒤 다시 쓰기:");
        Files.writeString(data.resolve("settings.properties"), "mode=on\n");
        System.out.println("    성공, 크기 = " + Files.size(data.resolve("settings.properties")));
        System.out.println();
    }

    // ------------------------------------------------------------------
    // 4절 · Too many open files (한도 256 컨테이너에서만)
    // ------------------------------------------------------------------

    static void section4() throws Exception {
        var os = (com.sun.management.UnixOperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
        long max = os.getMaxFileDescriptorCount();
        if (max > 4096) {
            System.out.println("4절은 열린 파일 한도가 작은 곳에서만 돈다(지금 한도 " + max + "). 문서 4절의 docker 명령으로 부른다.");
            return;
        }
        System.out.println("## 4절 · 파일을 열기만 하고 닫지 않는다 (한도 " + max + ")");
        Files.createDirectories(DIR);
        Path f = DIR.resolve("config.txt");
        Files.writeString(f, "x");
        // 실제 앱처럼 소켓을 한 번 써 본 상태에서 시작한다. 처음 쓰는 소켓은 클래스 초기화에
        // fd 를 하나 써서, 한도에 걸린 뒤 처음 만들면 Error(ExceptionInInitializerError)가 난다
        connectOnce();
        System.out.println("  시작할 때 이미 열려 있는 수 = " + os.getOpenFileDescriptorCount() + " (/proc/self/fd):");
        try (var fds = Files.list(Path.of("/proc/self/fd"))) {
            for (Path fd : fds.sorted().toList()) {
                try {
                    String target = Files.readSymbolicLink(fd).toString();
                    if (target.equals("/proc/" + pid() + "/fd")) continue; // 목록을 읽느라 연 것
                    System.out.println("    " + fd.getFileName() + " -> " + target);
                } catch (IOException ignored) {
                    // 목록을 읽는 사이 닫힌 fd
                }
            }
        }

        List<InputStream> leaked = new ArrayList<>();
        try {
            while (true) {
                leaked.add(new FileInputStream(f.toFile())); // close() 를 잊었다
            }
        } catch (IOException e) {
            System.out.println(
                    "  " + leaked.size() + "개 열고, 그다음 번 → " + e.getClass().getName() + ": " + e.getMessage());
        }
        System.out.println("  같은 상태에서 NIO(Files.newInputStream)로 열기:");
        try (InputStream in = Files.newInputStream(f)) {
            System.out.println("    열림");
        } catch (IOException e) {
            System.out.println("    " + e.getClass().getName() + ": " + e.getMessage());
        }
        System.out.println("  이 상태에서 소켓 하나 열기:");
        System.out.println("    " + connectOnce());
        for (InputStream in : leaked) in.close();
        System.out.println("  전부 닫은 뒤 열린 수 = " + os.getOpenFileDescriptorCount());

        int ok = 0;
        for (int i = 0; i < 10_000; i++) {
            try (InputStream in = new FileInputStream(f.toFile())) { // 쓰고 바로 닫는다
                in.read();
                ok++;
            }
        }
        System.out.println("  try-with-resources 로 10,000번 열고 닫기 = " + ok + "번 성공");

        System.out.println("  비교 — 같은 FileNotFoundException, 괄호 안이 다르다:");
        Path locked = DIR.resolve("locked.txt");
        Files.writeString(locked, "x");
        Files.setPosixFilePermissions(locked, java.util.Set.of()); // 권한 000
        for (Path p : List.of(DIR.resolve("no-such.txt"), locked)) {
            try (InputStream in = new FileInputStream(p.toFile())) {
                System.out.println("    " + p + " 열림 (root 로 돌리면 권한을 무시한다)");
            } catch (IOException e) {
                System.out.println("    " + e.getClass().getSimpleName() + ": " + e.getMessage());
            }
        }
        deleteAll();
        System.out.println();
    }

    // ------------------------------------------------------------------
    // 5절 · 반쯤 쓴 파일 — 그 자리에 덮어쓰기 vs 임시 파일 + 이름 바꾸기
    // ------------------------------------------------------------------

    static final int LINES = 2000;

    static void section5() throws Exception {
        Files.createDirectories(DIR);
        // 먼저 도는 쪽이 JIT 예열 전이라 덜 읽는다. 한 번씩 돌려 데운 뒤 잰다
        replaceWhileReading(false, false);
        replaceWhileReading(true, false);
        System.out.println("## 5절 · 설정 파일(" + LINES + "줄)을 새 버전으로 바꾸는 동안 다른 스레드가 읽는다");
        replaceWhileReading(false, true);
        replaceWhileReading(true, true);
        killWhileWriting();
        deleteAll();
        System.out.println();
    }

    static void replaceWhileReading(boolean atomic, boolean print) throws Exception {
        {
            Path conf = DIR.resolve("app.properties");
            writeConfig(conf, 1);
            AtomicBoolean done = new AtomicBoolean();
            int[] seen = new int[4]; // [옛 버전 온전, 새 버전 온전, 반쪽(앞부분만), 빈 파일]
            Thread reader = new Thread(() -> {
                while (!done.get()) {
                    try {
                        List<String> lines = Files.readAllLines(conf);
                        boolean whole =
                                lines.size() == LINES && lines.get(LINES - 1).startsWith("end=");
                        if (lines.isEmpty()) seen[3]++;
                        else if (!whole) seen[2]++;
                        else if (lines.get(0).equals("version=1")) seen[0]++;
                        else seen[1]++;
                    } catch (IOException e) {
                        seen[2]++;
                    }
                }
            });
            reader.start();
            Thread.sleep(50);
            for (int v = 2; v <= 21; v++) {
                if (atomic) {
                    Path tmp = DIR.resolve("app.properties.tmp");
                    writeConfig(tmp, v);
                    Files.move(tmp, conf, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } else {
                    writeConfig(conf, v); // 그 자리에서 비우고 다시 쓴다
                }
                Thread.sleep(5);
            }
            done.set(true);
            reader.join();
            if (print) {
                System.out.printf(
                        "  %s 읽기 %,6d번 · 온전 %,6d · 반쪽 %,4d (빈 파일 %,d)%n",
                        atomic ? "임시 파일 + 이름 바꾸기" : "그 자리에 덮어쓰기     ",
                        seen[0] + seen[1] + seen[2] + seen[3],
                        seen[0] + seen[1],
                        seen[2] + seen[3],
                        seen[3]);
            }
        }
    }

    static void killWhileWriting() throws Exception {
        System.out.println();
        System.out.println("## 5절 · 덮어쓰는 도중에 프로세스가 죽으면 (kill -9, 다른 JVM)");
        for (boolean atomic : new boolean[] {false, true}) {
            Path conf = DIR.resolve(atomic ? "b.properties" : "a.properties");
            writeConfig(conf, 1);
            String java = ProcessHandle.current().info().command().orElse("java");
            String mode = atomic ? "atomic" : "inplace";
            Process p = new ProcessBuilder(
                            java,
                            "-cp",
                            System.getProperty("java.class.path"),
                            FileDemo.class.getName(),
                            "5-writer",
                            conf.toString(),
                            mode)
                    .inheritIO()
                    .start();
            // 새 버전을 1,000줄쯤(약 20KB) 쓸 때까지 기다렸다가 죽인다. 기계 속도와 상관없게
            Path writing = atomic ? conf.resolveSibling(conf.getFileName() + ".tmp") : conf;
            while (!(Files.exists(writing)
                    && Files.size(writing) > 20_000
                    && Files.readString(writing).startsWith("version=2"))) {
                Thread.sleep(5);
            }
            p.destroyForcibly().waitFor(); // kill -9
            List<String> lines = Files.readAllLines(conf);
            String first = lines.isEmpty() ? "(빈 파일)" : lines.get(0);
            boolean whole = lines.size() == LINES && lines.get(LINES - 1).startsWith("end=");
            System.out.printf(
                    "  %s 남은 줄 %,5d · 첫 줄 %-9s · %s%n",
                    atomic ? "임시 파일 + 이름 바꾸기" : "그 자리에 덮어쓰기     ", lines.size(), first, whole ? "온전함" : "반쪽");
        }
    }

    /** 5절의 죽는 쪽: 새 버전을 한 줄에 1ms씩 천천히 쓴다(2,000줄이면 2초 넘게). 쓰는 도중에 죽는다 */
    static void slowWriter(Path conf, boolean atomic) throws Exception {
        Path target = atomic ? conf.resolveSibling(conf.getFileName() + ".tmp") : conf;
        try (BufferedWriter w = Files.newBufferedWriter(target, StandardCharsets.UTF_8)) {
            w.write("version=2\n");
            for (int i = 1; i < LINES - 1; i++) {
                w.write("key" + i + "=value" + i + "\n");
                w.flush();
                Thread.sleep(1);
            }
            w.write("end=2\n");
        }
        if (atomic) {
            Files.move(target, conf, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    static void writeConfig(Path p, int version) throws IOException {
        StringBuilder sb = new StringBuilder("version=" + version + "\n");
        for (int i = 1; i < LINES - 1; i++)
            sb.append("key").append(i).append("=value").append(i).append('\n');
        sb.append("end=").append(version).append('\n');
        try (BufferedWriter w = Files.newBufferedWriter(p, StandardCharsets.UTF_8)) {
            // 실제 코드처럼 조금씩 나눠 쓴다(8KB 버퍼)
            w.write(sb.toString());
        }
    }

    // ------------------------------------------------------------------

    /** 아무도 안 듣는 포트에 붙어 본다. 정상이면 "연결 거부"가 돌아온다 */
    static String connectOnce() {
        try (var s = new java.net.Socket()) {
            s.connect(new java.net.InetSocketAddress("127.0.0.1", 9), 200);
            return "연결됨";
        } catch (IOException e) {
            return e.getClass().getName() + ": " + e.getMessage();
        }
    }

    static void writeMegabytes(Path p, int mb) throws IOException {
        byte[] buf = new byte[1024 * 1024];
        java.util.Arrays.fill(buf, (byte) 'x');
        try (var out = Files.newOutputStream(p)) {
            for (int i = 0; i < mb; i++) out.write(buf);
        }
    }

    static long freeMb(FileStore s) throws IOException {
        return s.getUnallocatedSpace() / (1024 * 1024);
    }

    static String du(Path p) throws Exception {
        List<String> out = run("du", "-k", p.toString());
        return out.isEmpty() ? "?" : out.get(0).split("\\s+")[0];
    }

    static String pid() {
        return String.valueOf(ProcessHandle.current().pid());
    }

    static List<String> run(String... cmd) throws Exception {
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        List<String> lines = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8)
                .lines()
                .toList();
        p.waitFor();
        return lines;
    }

    static void deleteAll() throws IOException {
        if (!Files.exists(DIR)) return;
        try (var walk = Files.walk(DIR)) {
            for (Path p : walk.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }
}
