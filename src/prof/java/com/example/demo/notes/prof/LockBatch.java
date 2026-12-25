package com.example.demo.notes.prof;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * 5절 — 스레드를 늘렸는데 안 빨라지는 배치.
 * 3절의 주문 줄을 스레드 8개가 나눠 처리하고, 보고서 한 곳에 모은다.
 * 느린 판: 보고서 객체의 synchronized 메서드 안에서 String.format까지 한다.
 * 고친 판: 문자열은 각자 만들고, 잠금 안에서는 붙이기만 한다.
 */
class LockBatch {

    static final int THREADS = 8;

    static final class Report {
        private long h;
        private long count;

        synchronized void addSlow(String id, long amount, String city) {
            String out = String.format("%s|%,d원|%s", id, amount, city); // 잠금 안에서 무거운 일
            h = h * 31 + out.hashCode();
            count++;
        }

        synchronized void addFast(String out) {
            h = h * 31 + out.hashCode();
            count++;
        }

        synchronized String summary() {
            return count + "줄";
        }
    }

    static String work(List<String> lines, int threads, boolean slow) {
        Report report = new Report();
        int per = (lines.size() + threads - 1) / threads;
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            Future<?>[] fs = new Future<?>[threads];
            for (int t = 0; t < threads; t++) {
                List<String> part =
                        lines.subList(Math.min(lines.size(), t * per), Math.min(lines.size(), (t + 1) * per));
                fs[t] = pool.submit(() -> {
                    for (String line : part) {
                        int a = line.indexOf(','), b = line.indexOf(',', a + 1);
                        String id = line.substring(0, a);
                        long amount = Long.parseLong(line, a + 1, b, 10);
                        String city = line.substring(b + 1);
                        if (slow) report.addSlow(id, amount, city);
                        else report.addFast(String.format("%s|%,d원|%s", id, amount, city));
                    }
                });
            }
            for (Future<?> f : fs) f.get();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        return report.summary();
    }

    static void run(String variant) {
        List<String> lines = CpuBatch.lines();
        // 스레드 덤프를 찍을 땐 -Dprof.rounds=60, 프로파일할 땐 2라운드 예열 뒤 4라운드만 기록
        int rounds = Integer.getInteger("prof.rounds", Recorder.rounds(3, 2, 4));
        System.out.printf("## 5절 · 주문 줄 %,d개를 스레드 1 · %d개로, 보고서 한 곳에 모으기, %d라운드%n", lines.size(), THREADS, rounds);
        ProfLab.header();
        for (int round = 1; round <= rounds; round++) {
            Recorder.round(round, 2);
            if (variant.equals("slow8")) { // 스레드 덤프용: 8스레드 느린 판만
                ProfLab.row("느린 판 " + round, ProfLab.measure(() -> work(lines, THREADS, true)));
                continue;
            }
            if (!variant.equals("fast")) {
                ProfLab.row("1스레드 " + round, ProfLab.measure(() -> work(lines, 1, true)));
                ProfLab.row("느린 판 " + round, ProfLab.measure(() -> work(lines, THREADS, true)));
            }
            if (!variant.equals("slow"))
                ProfLab.row("고친 판 " + round, ProfLab.measure(() -> work(lines, THREADS, false)));
        }
        Recorder.stop();
    }
}
