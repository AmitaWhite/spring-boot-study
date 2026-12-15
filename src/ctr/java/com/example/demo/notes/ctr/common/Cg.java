package com.example.demo.notes.ctr.common;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 컨테이너 안에서 자기 cgroup(v2) 파일을 읽는다. 컨테이너 안에서는 /sys/fs/cgroup 이 곧 자기 cgroup 이다.
 * 파일이 없으면(호스트 macOS 등) 빈 값.
 */
public final class Cg {

    private static final Path ROOT = Path.of("/sys/fs/cgroup");

    private Cg() {
    }

    public static String read(String file) {
        try {
            return Files.readString(ROOT.resolve(file)).trim();
        } catch (IOException e) {
            return "";
        }
    }

    /** 숫자 하나짜리 파일. "max" 는 -1, 없으면 -2. */
    public static long num(String file) {
        String s = read(file);
        if (s.isEmpty()) {
            return -2;
        }
        return "max".equals(s) ? -1 : Long.parseLong(s.split("\\s+")[0]);
    }

    /** "키 값" 줄이 여러 개인 파일 (memory.stat · memory.events · cpu.stat). */
    public static Map<String, Long> kv(String file) {
        Map<String, Long> m = new LinkedHashMap<>();
        for (String line : read(file).split("\n")) {
            String[] p = line.trim().split("\\s+");
            if (p.length == 2) {
                try {
                    m.put(p[0], Long.parseLong(p[1]));
                } catch (NumberFormatException ignored) {
                    // 숫자가 아닌 줄은 건너뛴다
                }
            }
        }
        return m;
    }

    public static long memMb() {
        return num("memory.current") >> 20;
    }

    /** /proc/self/status 의 VmRSS (MB). */
    public static long rssMb() {
        try {
            for (String line : Files.readAllLines(Path.of("/proc/self/status"))) {
                if (line.startsWith("VmRSS:")) {
                    return Long.parseLong(line.replaceAll("\\D+", "")) >> 10;
                }
            }
        } catch (IOException ignored) {
            // macOS 등
        }
        return -1;
    }
}
