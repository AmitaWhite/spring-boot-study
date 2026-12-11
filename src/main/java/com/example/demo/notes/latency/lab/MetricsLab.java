package com.example.demo.notes.latency.lab;

import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.distribution.CountAtBucket;
import io.micrometer.core.instrument.distribution.HistogramSnapshot;
import io.micrometer.core.instrument.distribution.ValueAtPercentile;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import java.time.Duration;
import java.util.Random;
import java.util.concurrent.TimeUnit;

/**
 * 6. 운영 지표 — 서버 여러 대의 p99 를 평균 내면 안 되는 이유.
 *
 * 서버 4대가 같은 API 를 나눠 받는다. 3대는 건강하고(2~4ms), 1대는 10% 요청이 200ms.
 * 각 서버는 Micrometer Timer 로 지연을 기록한다(Spring Boot Actuator 가 쓰는 그 라이브러리).
 *
 *  (가) 서버마다 계산해 둔 p99(클라이언트 쪽 백분위수)를 4개 평균
 *  (나) 서버마다 히스토그램 칸(bucket)별 개수를 보내고, 칸끼리 더한 뒤 p99 를 계산
 *       (Prometheus 의 histogram_quantile 이 하는 일)
 *  (다) 모든 요청을 한곳에 모아 정확히 계산한 p99 (정답)
 *
 * 외부로 아무것도 보내지 않는다. SimpleMeterRegistry 는 메모리 안에서만 센다.
 */
public final class MetricsLab {

    /**
     * 칸 경계: Prometheus 클라이언트 라이브러리들의 기본 칸(5ms ~ 10s)과 같다.
     * Spring Boot 에서는 management.metrics.distribution.slo 로 지정한다.
     * (publishPercentileHistogram 의 자동 칸은 Prometheus 같은 레지스트리에서만 나가고,
     *  메모리 전용 SimpleMeterRegistry 에서는 나가지 않는다.)
     */
    static final Duration[] BUCKETS = {
        Duration.ofMillis(5), Duration.ofMillis(10), Duration.ofMillis(25), Duration.ofMillis(50),
        Duration.ofMillis(100), Duration.ofMillis(250), Duration.ofMillis(500), Duration.ofSeconds(1),
        Duration.ofMillis(2500), Duration.ofSeconds(5), Duration.ofSeconds(10),
    };

    public static void run() {
        Random rnd = new Random(1);
        int servers = 4;
        int perServer = 25_000;
        SimpleMeterRegistry[] regs = new SimpleMeterRegistry[servers];
        Timer[] timers = new Timer[servers];
        Lat exact = new Lat(servers * perServer);
        Lat[] each = new Lat[servers];
        for (int s = 0; s < servers; s++) {
            regs[s] = new SimpleMeterRegistry();
            timers[s] = Timer.builder("http.server.requests")
                    .publishPercentiles(0.5, 0.99)          // 서버 안에서 계산한 백분위수
                    .serviceLevelObjectives(BUCKETS)        // 미리 정한 칸 경계별 개수
                    .register(regs[s]);
            each[s] = new Lat(perServer);
        }
        for (int s = 0; s < servers; s++) {
            boolean sick = s == servers - 1;
            for (int i = 0; i < perServer; i++) {
                long nanos = sick && rnd.nextDouble() < 0.10
                        ? 200_000_000L
                        : 2_000_000L + (long) (rnd.nextDouble() * 2_000_000);
                timers[s].record(Duration.ofNanos(nanos));
                exact.add(nanos);
                each[s].add(nanos);
            }
        }

        System.out.println("서버 4대 × 요청 25,000건 · 3대는 2~4ms · 1대는 10%가 200ms");
        System.out.println();
        System.out.println(Lat.pad("서버", 8) + Lat.lpad("Micrometer p99", 16) + Lat.lpad("정확한 p99", 13));
        double sum = 0;
        HistogramSnapshot[] snaps = new HistogramSnapshot[servers];
        for (int s = 0; s < servers; s++) {
            snaps[s] = timers[s].takeSnapshot();
            double p99 = 0;
            for (ValueAtPercentile v : snaps[s].percentileValues()) {
                if (v.percentile() == 0.99) {
                    p99 = v.value(TimeUnit.NANOSECONDS);
                }
            }
            sum += p99;
            System.out.printf("%s%16s %12s%n", Lat.pad("서버 " + (s + 1), 8),
                    Lat.ms(p99), Lat.ms(each[s].pct(99)));
        }
        double merged = mergedP99(snaps, servers * perServer);
        System.out.println();
        System.out.println("전체 p99를 구하는 세 가지 방법");
        System.out.printf("  (가) 서버별 p99 평균          %9s%n", Lat.ms(sum / servers));
        System.out.printf("  (나) 칸 개수를 더해서 계산     %9s%n", Lat.ms(merged));
        System.out.printf("  (다) 모든 요청으로 정확히      %9s%n", Lat.ms(exact.pct(99)));
        System.out.printf("  (참고) 200ms 요청 비율         %8.2f%%%n",
                exact.fractionAtLeast(200_000_000L) * 100);
        System.out.printf("  칸 경계(%d개): 5 · 10 · 25 · 50 · 100 · 250 · 500ms · 1 · 2.5 · 5 · 10s%n",
                snaps[0].histogramCounts().length);
    }

    /**
     * 서버들의 칸 개수를 더한 뒤 p99 가 들어 있는 칸을 찾고, 칸 안에서는 직선으로 나눠 짐작한다.
     * Prometheus histogram_quantile 과 같은 방식(칸 안이 고르게 퍼져 있다고 가정).
     * Micrometer 의 칸 개수는 "그 칸 경계 이하" 누적 개수다.
     */
    static double mergedP99(HistogramSnapshot[] snaps, long total) {
        CountAtBucket[] first = snaps[0].histogramCounts();
        int k = first.length;
        double[] bound = new double[k];
        double[] cum = new double[k];
        for (int b = 0; b < k; b++) {
            bound[b] = first[b].bucket(TimeUnit.NANOSECONDS);
            for (HistogramSnapshot snap : snaps) {
                cum[b] += snap.histogramCounts()[b].count();
            }
        }
        double rank = 0.99 * total;
        double prevBound = 0;
        double prevCum = 0;
        for (int b = 0; b < k; b++) {
            if (cum[b] >= rank) {
                double inBucket = cum[b] - prevCum;
                double frac = inBucket == 0 ? 0 : (rank - prevCum) / inBucket;
                return prevBound + (bound[b] - prevBound) * frac;
            }
            prevBound = bound[b];
            prevCum = cum[b];
        }
        return bound[k - 1];
    }

    private MetricsLab() {
    }
}
