package com.example.demo.notes.durability;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

/**
 * 같은 "4KiB 쓰고 디스크에 내려라"를 자바 API 6가지로 해 보고 지연을 잰다.
 *
 * <pre>
 * ./gradlew -q runMain -Pmain=com.example.demo.notes.durability.FsyncBench \
 *     -Pargs='build/fsync overwrite 1000'
 * ./gradlew -q runMain -Pmain=com.example.demo.notes.durability.FsyncBench \
 *     -Pargs='build/fsync append 200 fd-sync force-true'
 * </pre>
 *
 * 인자: [디렉터리] [overwrite|append] [N] [방식...]
 * <ul>
 *   <li>none        : write 만 (OS 페이지 캐시까지)</li>
 *   <li>fd-sync     : FileDescriptor.sync()          — JDK 소스상 fsync(2)</li>
 *   <li>force-false : FileChannel.force(false)       — macOS: F_FULLFSYNC, Linux: fdatasync</li>
 *   <li>force-true  : FileChannel.force(true)        — macOS: F_FULLFSYNC, Linux: fsync</li>
 *   <li>rwd         : new RandomAccessFile(f, "rwd") — O_DSYNC 로 열기, write 마다 동기</li>
 *   <li>rws         : new RandomAccessFile(f, "rws") — O_SYNC 로 열기</li>
 * </ul>
 * overwrite 는 미리 4KiB 를 써 둔 파일의 오프셋 0 을 계속 덮어쓰고(크기 불변),
 * append 는 빈 파일 끝에 4KiB 씩 붙인다(매번 크기가 바뀐다).
 * 처음 50회는 JIT·캐시 워밍업으로 버린다. Spring 과 무관한 순수 main.
 */
public class FsyncBench {

    static final int BS = 4096;
    static final int WARMUP = 50;
    static final List<String> ALL = List.of("none", "fd-sync", "force-false", "force-true", "rwd", "rws");

    public static void main(String[] args) throws IOException {
        Path dir = Path.of(args.length > 0 ? args[0] : "build/fsync");
        boolean append = args.length > 1 && args[1].equals("append");
        int n = args.length > 2 ? Integer.parseInt(args[2]) : 1000;
        List<String> methods = args.length > 3 ? Arrays.asList(args).subList(3, args.length) : ALL;
        Files.createDirectories(dir);

        System.out.printf(
                "# FsyncBench  %s  %s  N=%d  워밍업 %d  4KiB  java %s%n",
                System.getProperty("os.name"),
                append ? "append" : "overwrite",
                n,
                WARMUP,
                System.getProperty("java.version"));
        System.out.println("방식         p50(µs)   p90(µs)   p99(µs)   max(µs)    초당 횟수");
        System.out.println("-".repeat(66));
        for (String m : methods) {
            if (!ALL.contains(m)) {
                System.out.println(m + " : 모르는 방식 (가능: " + ALL + ")");
                continue;
            }
            long[] lat = run(dir, m, append, n);
            print(m, lat);
        }
    }

    static long[] run(Path dir, String method, boolean append, int n) throws IOException {
        File f = dir.resolve("fsyncbench_" + method + ".dat").toFile();
        Files.deleteIfExists(f.toPath());
        byte[] buf = new byte[BS];
        Arrays.fill(buf, (byte) 'x');

        if (!append) { // 미리 할당: 블록을 확정해 두고 시작
            try (RandomAccessFile pre = new RandomAccessFile(f, "rw")) {
                pre.write(buf);
                pre.getFD().sync();
            }
        }

        String mode = switch (method) {
            case "rwd" -> "rwd";
            case "rws" -> "rws";
            default -> "rw";
        };
        long[] lat = new long[n];
        try (RandomAccessFile raf = new RandomAccessFile(f, mode)) {
            FileChannel ch = raf.getChannel();
            ByteBuffer bb = ByteBuffer.wrap(buf);
            long off = 0;
            for (int i = 0; i < WARMUP + n; i++) {
                buf[i % BS] ^= 1; // 내용이 매번 조금씩 다르게
                bb.clear();
                long t0 = System.nanoTime();
                while (bb.hasRemaining()) {
                    ch.write(bb, (append ? off : 0) + bb.position());
                }
                switch (method) {
                    case "fd-sync" -> raf.getFD().sync();
                    case "force-false" -> ch.force(false);
                    case "force-true" -> ch.force(true);
                    default -> {} // none, rwd, rws : 추가 호출 없음
                }
                long t1 = System.nanoTime();
                if (append) off += BS;
                if (i >= WARMUP) lat[i - WARMUP] = t1 - t0;
            }
        }
        Files.deleteIfExists(f.toPath());
        return lat;
    }

    static void print(String method, long[] lat) {
        long[] s = lat.clone();
        Arrays.sort(s);
        int n = s.length;
        double sumNs = 0;
        for (long v : s) sumNs += v;
        double perSec = n / (sumNs / 1e9);
        System.out.printf(
                "%-11s %9.1f %9.1f %9.1f %9.1f %12.0f%n",
                method, s[n / 2] / 1e3, s[(int) (n * 0.90)] / 1e3, s[(int) (n * 0.99)] / 1e3, s[n - 1] / 1e3, perSec);
    }
}
