package com.example.demo.notes.obs.micro;

import brave.Tracing;
import brave.context.slf4j.MDCScopeDecorator;
import brave.propagation.CurrentTraceContext;
import brave.propagation.ThreadLocalCurrentTraceContext;
import brave.sampler.Sampler;
import io.micrometer.core.instrument.observation.DefaultMeterObservationHandler;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import io.micrometer.tracing.brave.bridge.BraveBaggageManager;
import io.micrometer.tracing.brave.bridge.BraveCurrentTraceContext;
import io.micrometer.tracing.brave.bridge.BraveTracer;
import io.micrometer.tracing.handler.DefaultTracingObservationHandler;
import java.io.IOException;
import java.net.ConnectException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import zipkin2.reporter.BytesMessageSender;
import zipkin2.reporter.Encoding;
import zipkin2.reporter.InMemoryReporterMetrics;
import zipkin2.reporter.brave.AsyncZipkinSpanHandler;

/**
 * 요청 하나 = Observation 하나 (E6). Spring Boot 가 http.server.requests 에 하는 일을 손으로 짠다.
 *
 * <ul>
 * <li>obs-meter: 트레이싱 없이 메트릭 핸들러만 (actuator 만 있을 때 Boot 의 모양)</li>
 * <li>tr-*: 메트릭 + 트레이싱 핸들러. Boot 처럼 128비트 trace id, MDC 에 traceId · spanId 를 넣는 장식</li>
 * <li>리포터: 같은 JVM 의 "받아서 바이트만 세는" 가짜 전송기 (네트워크 없음). down 은 매번 연결 거부를 던진다.</li>
 * </ul>
 */
final class TraceConds {

    private TraceConds() {}

    static final AtomicLong SENT_BYTES = new AtomicLong();

    /** 인코딩까지는 진짜로 하고, 보내지는 않고 바이트만 센다. */
    static final class CountingSender extends BytesMessageSender.Base {
        final boolean down;

        CountingSender(boolean down) {
            super(Encoding.JSON);
            this.down = down;
        }

        @Override
        public int messageMaxBytes() {
            return 500_000;
        }

        @Override
        public void send(List<byte[]> spans) throws IOException {
            if (down) {
                throw new ConnectException("Connection refused (가짜 수집기 꺼짐)");
            }
            long b = 0;
            for (byte[] s : spans) {
                b += s.length;
            }
            SENT_BYTES.addAndGet(b);
        }

        @Override
        public void close() {}
    }

    static long[] holder = new long[1];

    static Child.Cond make(String cond) {
        if (cond.equals("none")) {
            return LogConds::base;
        }
        if (cond.equals("obs-noop")) {
            ObservationRegistry noop = ObservationRegistry.NOOP;
            return i -> observe(noop, i, 1);
        }
        PrometheusMeterRegistry meters = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
        ObservationRegistry reg = ObservationRegistry.create();
        reg.observationConfig().observationHandler(new DefaultMeterObservationHandler(meters));
        if (cond.equals("obs-meter")) {
            return i -> observe(reg, i, 1);
        }
        boolean mdc = !cond.contains("nomdc");
        boolean always = cond.startsWith("tr-always");
        boolean down = cond.contains("down");
        int spans = cond.endsWith("x5") ? 5 : 1;
        CurrentTraceContext ctc = mdc
                ? ThreadLocalCurrentTraceContext.newBuilder()
                        .addScopeDecorator(MDCScopeDecorator.newBuilder().build())
                        .build()
                : ThreadLocalCurrentTraceContext.newBuilder().build();
        InMemoryReporterMetrics rm = new InMemoryReporterMetrics();
        AsyncZipkinSpanHandler zipkin = AsyncZipkinSpanHandler.newBuilder(new CountingSender(down))
                .metrics(rm)
                .build();
        Tracing tracing = Tracing.newBuilder()
                .localServiceName("obs")
                .traceId128Bit(true)
                .supportsJoin(false)
                .currentTraceContext(ctc)
                .sampler(always ? Sampler.ALWAYS_SAMPLE : Sampler.NEVER_SAMPLE)
                .addSpanHandler(zipkin)
                .build();
        BraveTracer tracer =
                new BraveTracer(tracing.tracer(), new BraveCurrentTraceContext(ctc), new BraveBaggageManager());
        reg.observationConfig().observationHandler(new DefaultTracingObservationHandler(tracer));
        return new Child.Cond() {
            @Override
            public long run(long i) {
                return observe(reg, i, spans);
            }

            @Override
            public void settle() {
                zipkin.flush();
            }

            @Override
            public void after(Map<String, String> kv) {
                zipkin.flush();
                kv.put("spansReported", String.valueOf(rm.spans()));
                kv.put("spansDropped", String.valueOf(rm.spansDropped()));
                kv.put("messagesDropped", String.valueOf(rm.messagesDropped()));
                kv.put("sentBytes", String.valueOf(SENT_BYTES.get()));
            }
        };
    }

    /** 바깥 Observation 하나 안에 자식 (spans-1)개. 각 Observation 은 낮은 카디널리티 태그 하나를 단다. */
    static long observe(ObservationRegistry reg, long i, int spans) {
        Observation outer =
                Observation.createNotStarted("http.server.requests", reg).lowCardinalityKeyValue("uri", "/orders/{id}");
        outer.observe(() -> {
            long r = LogConds.base(i);
            for (int k = 1; k < spans; k++) {
                final int kk = k;
                Observation.createNotStarted("child", reg)
                        .lowCardinalityKeyValue("step", "s")
                        .observe(() -> {
                            holder[0] ^= kk;
                        });
            }
            holder[0] ^= r;
        });
        return holder[0];
    }
}
