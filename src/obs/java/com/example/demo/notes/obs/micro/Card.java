package com.example.demo.notes.obs.micro;

import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.config.MeterFilter;
import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 카디널리티와 긁기 (E5). 태그에 사용자 id 를 넣으면 시계열이 사용자 수만큼 생긴다.
 *
 * <pre>
 *   card-N    : 사용자 N 명 (히스토그램 없음)
 *   card-N-h  : 사용자 N 명 + publishPercentileHistogram
 *   cap-N     : 사용자 N 명을 시도하지만 maximumAllowableTags 로 100 명까지만 받음
 * </pre>
 *
 * 미터 수 · 시계열 줄 수 · 긁기 바이트는 산수로 정해진다. 잰 값은 상주 힙과 긁기 시간뿐이다.
 */
final class Card {

    private Card() {}

    static void run(String cond, Map<String, String> kv) throws InterruptedException {
        String[] p = cond.split("-");
        int n = Integer.parseInt(p[1]);
        boolean hist = p.length > 2 && p[2].equals("h");
        boolean cap = p[0].equals("cap");
        long heap0 = usedAfterGc();
        PrometheusMeterRegistry reg = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
        if (cap) {
            reg.config()
                    .meterFilter(
                            MeterFilter.maximumAllowableTags("http.server.requests", "user", 100, MeterFilter.deny()));
        }
        String[] base = MetricConds.tags("/orders/{id}");
        for (int u = 0; u < n; u++) {
            Timer.Builder b = Timer.builder("http.server.requests").tags(base).tag("user", "u" + u);
            if (hist) {
                b.publishPercentileHistogram();
            }
            Timer t = b.register(reg);
            for (int r = 0; r < 3; r++) {
                t.record(1_000_000L * (1 + (u + r) % 50), TimeUnit.NANOSECONDS);
            }
        }
        // 첫 긁기는 차가운 경로라 따로 적고 버린다
        long c0 = System.nanoTime();
        String first = reg.scrape();
        long coldNs = System.nanoTime() - c0;
        long heap1 = usedAfterGc();
        var tm = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        List<Double> ms = new ArrayList<>();
        long allocB = 0;
        int len = first.length();
        for (int k = 0; k < 10; k++) {
            long a0 = tm.getCurrentThreadAllocatedBytes();
            long t0 = System.nanoTime();
            String s = reg.scrape();
            ms.add((System.nanoTime() - t0) / 1e6);
            allocB += tm.getCurrentThreadAllocatedBytes() - a0;
            len = s.length();
        }
        kv.put("meters", String.valueOf(reg.getMeters().size()));
        kv.put("lines", String.valueOf(first.chars().filter(ch -> ch == '\n').count()));
        kv.put("scrapeBytes", String.valueOf(len));
        kv.put("scrapeColdMs", Child.f(coldNs / 1e6));
        kv.put("scrapeMs", Child.f(com.example.demo.notes.obs.common.Text.median(ms)));
        kv.put("scrapeAllocMB", Child.f(allocB / 10.0 / 1e6));
        kv.put("heapMB", Child.f((heap1 - heap0) / 1e6));
        kv.put(
                "heapPerSeriesB",
                Child.f((heap1 - heap0) / (double) Math.max(1, reg.getMeters().size())));
    }

    static long usedAfterGc() throws InterruptedException {
        for (int k = 0; k < 3; k++) {
            System.gc();
            Thread.sleep(100);
        }
        return ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed();
    }
}
