package com.example.demo.notes.threads;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.Map;
import java.util.TreeMap;

/**
 * JVM 안의 플랫폼(OS) 스레드를 이름 접두어별로 센다. MVC 앱과 WebFlux 앱이 같이 쓴다.
 *
 * "http-nio-8081-exec-12" → "http-nio-8081-exec-*" 처럼 끝 번호를 지워 묶는다.
 * 가상 스레드는 ThreadMXBean 이 세지 않으므로 여기 나오는 숫자 = 실제 OS 스레드 수.
 */
public final class ThreadStats {

    private ThreadStats() {}

    public static String snapshot(boolean resetPeak) {
        ThreadMXBean mx = ManagementFactory.getThreadMXBean();
        Map<String, Integer> groups = new TreeMap<>();
        for (Thread t : Thread.getAllStackTraces().keySet()) {
            groups.merge(t.getName().replaceAll("\\d+$", "*"), 1, Integer::sum);
        }
        StringBuilder sb = new StringBuilder();
        sb.append("platformThreads=")
                .append(mx.getThreadCount())
                .append(" peak=")
                .append(mx.getPeakThreadCount())
                .append('\n');
        groups.entrySet().stream()
                .filter(e -> e.getValue() > 1
                        || e.getKey().contains("nio")
                        || e.getKey().contains("worker"))
                .forEach(e -> sb.append(String.format("  %-34s %d%n", e.getKey(), e.getValue())));
        if (resetPeak) {
            mx.resetPeakThreadCount();
        }
        return sb.toString();
    }

    /** 요청을 처리 중인 스레드를 한 줄로: 가상 스레드면 캐리어까지 보인다. */
    public static String current() {
        Thread t = Thread.currentThread();
        return t.isVirtual() ? t.toString() : t.getName();
    }
}
