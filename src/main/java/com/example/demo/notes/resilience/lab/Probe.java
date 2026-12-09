package com.example.demo.notes.resilience.lab;

import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * "이 호출이 언제, 어떻게 끝나나"를 관찰한다.
 *
 * 호출을 가상 스레드에서 돌리고 최대 waitSec 초까지만 지켜본다.
 * 그때까지 안 끝나면 "아직 기다리는 중"으로 기록하고 그대로 내버려 둔다
 * (끊을 방법이 없는 호출도 있어서 — 그게 바로 이 실험이 보여 주려는 것이다).
 */
public final class Probe {

    private Probe() {
    }

    public record Result(String outcome, double ms) {
        public String line(String label) {
            return Stats.pad(label, 34) + " "
                    + Stats.pad(outcome.startsWith("대기 중") ? "-" : Stats.ms(ms), 10) + " "
                    + outcome;
        }
    }

    public static Result watch(int waitSec, Callable<?> call) {
        long t0 = System.nanoTime();
        CompletableFuture<String> f = new CompletableFuture<>();
        Thread th = Thread.ofVirtual().start(() -> {
            try {
                Object r = call.call();
                f.complete("완료: " + summarize(r));
            } catch (Throwable e) {
                f.complete("예외: " + describe(e));
            }
        });
        try {
            String out = f.get(waitSec, TimeUnit.SECONDS);
            return new Result(out, (System.nanoTime() - t0) / 1e6);
        } catch (TimeoutException e) {
            th.interrupt(); // 대부분의 블로킹 소켓 I/O 는 인터럽트로도 안 깨어난다
            return new Result("대기 중 — " + waitSec + "초가 지나도 끝나지 않음", 0);
        } catch (Exception e) {
            return new Result("예외: " + describe(e), (System.nanoTime() - t0) / 1e6);
        }
    }

    static String summarize(Object r) {
        if (r == null) {
            return "null";
        }
        String s = r.toString().replaceAll("\\s+", " ");
        return s.length() > 30 ? s.substring(0, 30) + "…" : s;
    }

    /** 예외 체인에서 가장 안쪽(진짜 원인)의 클래스 이름과 메시지 */
    public static String describe(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        String msg = root.getMessage() == null ? "" : ": " + root.getMessage();
        if (msg.length() > 60) {
            msg = msg.substring(0, 60) + "…";
        }
        return root.getClass().getSimpleName() + msg;
    }
}
