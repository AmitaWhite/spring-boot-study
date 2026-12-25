package com.example.demo.notes.obs.micro;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.config.MeterFilter;
import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import java.util.concurrent.TimeUnit;

/** 메트릭 한 번 기록의 비용 (E4). 레지스트리는 운영에서 흔한 Prometheus 로 통일한다. */
final class MetricConds {

    private MetricConds() {}

    static final String NAME = "http.server.requests";

    /** Spring MVC 가 붙이는 태그 모양 (uri 는 템플릿이라 값 수가 적다). */
    static String[] tags(String uri) {
        return new String[] {"method", "GET", "uri", uri, "status", "200", "outcome", "SUCCESS", "exception", "none"};
    }

    static long base(long i) {
        return LogConds.base(i);
    }

    /** 기록할 값: 50µs 근처에서 조금씩 다르게 (상수 접기 방지). */
    static long nanos(long i) {
        return 50_000L + (i & 1023) * 100L;
    }

    static Child.Cond make(String cond) {
        PrometheusMeterRegistry reg = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
        String[] t = tags("/orders/{id}");
        switch (cond) {
            case "none":
                return MetricConds::base;
            case "counter": {
                Counter c = Counter.builder("orders.paid").register(reg);
                return i -> {
                    c.increment();
                    return base(i);
                };
            }
            case "timer": {
                Timer tm = Timer.builder(NAME).tags(t).register(reg);
                return i -> {
                    tm.record(nanos(i), TimeUnit.NANOSECONDS);
                    return base(i);
                };
            }
            case "timer-clock": {
                // 실제 사용처럼 시계를 두 번 읽어 잰 값을 기록
                Timer tm = Timer.builder(NAME).tags(t).register(reg);
                return i -> {
                    long t0 = System.nanoTime();
                    long r = base(i);
                    tm.record(System.nanoTime() - t0, TimeUnit.NANOSECONDS);
                    return r;
                };
            }
            case "timer-lookup":
                // 매번 이름 + 태그로 찾아서 기록 (캐시해 두지 않는 코드)
                return i -> {
                    reg.timer(NAME, t).record(nanos(i), TimeUnit.NANOSECONDS);
                    return base(i);
                };
            case "timer-hist": {
                Timer tm =
                        Timer.builder(NAME).tags(t).publishPercentileHistogram().register(reg);
                return i -> {
                    tm.record(nanos(i), TimeUnit.NANOSECONDS);
                    return base(i);
                };
            }
            case "timer-pct": {
                Timer tm = Timer.builder(NAME)
                        .tags(t)
                        .publishPercentiles(0.5, 0.99)
                        .register(reg);
                return i -> {
                    tm.record(nanos(i), TimeUnit.NANOSECONDS);
                    return base(i);
                };
            }
            case "lookup-denied": {
                // uri 태그 값을 100가지까지만 받는 필터. 101번째부터는 거부(no-op 미터)된다.
                reg.config().meterFilter(MeterFilter.maximumAllowableTags(NAME, "uri", 100, MeterFilter.deny()));
                for (int k = 0; k < 100; k++) {
                    reg.timer(NAME, tags("/u/" + k));
                }
                String[][] denied = new String[1024][];
                for (int k = 0; k < denied.length; k++) {
                    denied[k] = tags("/u/" + (1000 + k));
                }
                return i -> {
                    reg.timer(NAME, denied[(int) (i & 1023)]).record(nanos(i), TimeUnit.NANOSECONDS);
                    return base(i);
                };
            }
            case "lookup-allowed": {
                // 같은 필터, 허용된 100가지 안에서 찾기 (대조군)
                reg.config().meterFilter(MeterFilter.maximumAllowableTags(NAME, "uri", 100, MeterFilter.deny()));
                String[][] ok = new String[1024][];
                for (int k = 0; k < ok.length; k++) {
                    ok[k] = tags("/u/" + (k % 100));
                    reg.timer(NAME, ok[k]);
                }
                return i -> {
                    reg.timer(NAME, ok[(int) (i & 1023)]).record(nanos(i), TimeUnit.NANOSECONDS);
                    return base(i);
                };
            }
            default:
                throw new IllegalArgumentException(cond);
        }
    }
}
