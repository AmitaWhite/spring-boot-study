package com.example.demo.notes.obs.micro;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import java.util.Arrays;
import java.util.Map;
import org.slf4j.Logger;

/**
 * 확인 실험: 동기 로그 한 번이 가끔 오래 막히나 (HTTP 실험의 p99.9 가 로그 조건에서만 튄 까닭 찾기).
 *
 * <pre>
 *   file : Boot 패턴 · 동기 FileAppender (immediateFlush) — 파일에 쓴다
 *   null : 같은 설정, 파일만 /dev/null — 포맷 · 시스템 콜은 같고 디스크 쪽만 빠진다
 * </pre>
 *
 * 초당 10,000 줄(HTTP 실험의 5,000 건/초 × 2줄과 같은 속도)을 30초 동안 정해진 시각에 찍고, 한 줄마다 걸린 시간을 잰다.
 */
final class Stall {

    private Stall() {}

    static void run(String cond, String file, Map<String, String> kv) {
        LoggerContext ctx = Logs.reset();
        String path = cond.equals("null") ? "/dev/null" : file;
        Logs.root(ctx, Logs.file(ctx, path, Logs.bootFilePattern(), true), Level.INFO);
        Logger log = ctx.getLogger("com.example.shop.order.OrderService");
        int rate = 10_000;
        int sec = 30;
        // 워밍업 3초 (같은 속도)
        pace(log, rate, 3, null);
        long[] lat = new long[rate * sec];
        pace(log, rate, sec, lat);
        ctx.stop();
        Arrays.sort(lat);
        int n = lat.length;
        kv.put("lines", String.valueOf(n));
        kv.put("p50us", Child.f(lat[n / 2] / 1e3));
        kv.put("p99us", Child.f(lat[(int) (n * 0.99)] / 1e3));
        kv.put("p999us", Child.f(lat[(int) (n * 0.999)] / 1e3));
        kv.put("p9999us", Child.f(lat[(int) (n * 0.9999)] / 1e3));
        kv.put("maxMs", Child.f(lat[n - 1] / 1e6));
        kv.put(
                "over1ms",
                String.valueOf(Arrays.stream(lat).filter(l -> l >= 1_000_000L).count()));
        kv.put(
                "over10ms",
                String.valueOf(Arrays.stream(lat).filter(l -> l >= 10_000_000L).count()));
    }

    static void pace(Logger log, int rate, int sec, long[] lat) {
        long gap = 1_000_000_000L / rate;
        long start = System.nanoTime();
        int total = rate * sec;
        for (int k = 0; k < total; k++) {
            long t = start + k * gap;
            while (System.nanoTime() < t) {
                Thread.onSpinWait();
            }
            long t0 = System.nanoTime();
            log.info("order {} paid, qty={} cents={}", 100_000L + (k & 1023), 1 + k % 9, 1_000L * (k % 97));
            if (lat != null) {
                lat[k] = System.nanoTime() - t0;
            }
        }
    }
}
