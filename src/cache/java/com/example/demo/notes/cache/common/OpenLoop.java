package com.example.demo.notes.cache.common;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongConsumer;

/**
 * 열린 루프 부하: 정해진 간격(1/rate)으로 요청을 "보내려던 시각"을 미리 정하고,
 * 요청마다 가상 스레드 하나를 띄운다. 지연은 보내려던 시각부터 잰다(조정된 누락을 피함, latency 노트 5절).
 *
 * - 앞 요청이 늦어도 다음 요청은 제시각에 나간다(닫힌 루프와 다름).
 * - 송신이 밀렸는지(보내려던 시각보다 늦게 출발) 따로 잰다. 크면 부하기 자체가 병목이다.
 * - 동시에 진행 중인 요청 수에 상한(maxInFlight)을 둔다. 상한에 걸린 요청은 실패로 센다(dropped).
 */
public final class OpenLoop {

    /** 요청 하나의 결과. */
    public record Sample(long intendedNanos, long latencyNanos, boolean ok, String error) {}

    public interface Call {
        /** 요청 i 를 처리한다. 예외는 실패로 센다. */
        void run(long i) throws Exception;
    }

    public final List<Sample> samples = new ArrayList<>();
    public final Lat sendLag = new Lat();
    public final AtomicLong dropped = new AtomicLong();
    public final AtomicLong maxInFlightSeen = new AtomicLong();
    public long startNanos;

    /** rate 회/초로 durationMs 동안 보낸다. 끝난 뒤 모든 요청이 끝날 때까지 기다린다(최대 waitMs). */
    public static OpenLoop run(double rate, long durationMs, int maxInFlight, long waitMs, Call call) {
        return run(rate, durationMs, maxInFlight, waitMs, call, null);
    }

    public static OpenLoop run(
            double rate, long durationMs, int maxInFlight, long waitMs, Call call, LongConsumer tick) {
        OpenLoop o = new OpenLoop();
        long interval = (long) (1e9 / rate);
        long n = (long) (rate * durationMs / 1000.0);
        Semaphore slots = new Semaphore(maxInFlight);
        AtomicLong inFlight = new AtomicLong();
        java.util.concurrent.atomic.AtomicBoolean closed = new java.util.concurrent.atomic.AtomicBoolean();
        java.util.concurrent.ConcurrentHashMap<Long, Long> pending = new java.util.concurrent.ConcurrentHashMap<>();
        List<Sample> out = java.util.Collections.synchronizedList(new ArrayList<>());
        // 가상 스레드 실행기는 닫지 않는다: shutdownNow 의 interrupt 가 JDBC 소켓을 닫아 커넥션을 깨뜨리기 때문.
        // 창이 끝날 때까지 안 끝난 요청은 "미완료"로 따로 기록한다(표본에서 빠지면 p99 가 작게 나온다).
        ExecutorService ex = threads > 0
                ? Executors.newFixedThreadPool(
                        threads,
                        Thread.ofPlatform().daemon(true).name("load-", 0).factory())
                : Executors.newVirtualThreadPerTaskExecutor();
        o.startNanos = System.nanoTime() + 20_000_000L;
        for (long i = 0; i < n; i++) {
            long intended = o.startNanos + i * interval;
            Lat.until(intended);
            o.sendLag.add(System.nanoTime() - intended);
            if (tick != null) {
                tick.accept(i);
            }
            if (!slots.tryAcquire()) {
                o.dropped.incrementAndGet();
                out.add(new Sample(intended - o.startNanos, -1, false, "dropped"));
                continue;
            }
            long now = inFlight.incrementAndGet();
            o.maxInFlightSeen.accumulateAndGet(now, Math::max);
            final long idx = i;
            pending.put(idx, intended);
            ex.submit(() -> {
                String err = null;
                try {
                    call.run(idx);
                } catch (Throwable t) {
                    err = t.getClass().getSimpleName();
                } finally {
                    long lat = System.nanoTime() - intended;
                    inFlight.decrementAndGet();
                    slots.release();
                    synchronized (out) {
                        if (!closed.get() && pending.remove(idx) != null) {
                            out.add(new Sample(intended - o.startNanos, lat, err == null, err));
                        }
                    }
                }
            });
        }
        long deadline = System.nanoTime() + waitMs * 1_000_000L;
        while (!pending.isEmpty() && System.nanoTime() < deadline) {
            Lat.sleep(10_000_000L);
        }
        synchronized (out) {
            closed.set(true);
            long end = System.nanoTime();
            for (var e : pending.entrySet()) {
                out.add(new Sample(e.getValue() - o.startNanos, end - e.getValue(), false, "incomplete"));
                o.incomplete++;
            }
            o.samples.addAll(out);
        }
        ex.shutdown();
        o.samples.sort((x, y) -> Long.compare(x.intendedNanos, y.intendedNanos));
        return o;
    }

    public long incomplete;

    /**
     * 0 이면 요청마다 가상 스레드, 양수면 그 크기의 플랫폼 스레드 풀(Tomcat 기본 최대 200 처럼 서버 스레드를 흉내).
     * 플랫폼 풀이면 스레드가 모자랄 때 요청이 큐에서 기다리고, 그 시간도 지연에 들어간다.
     * synchronized 안에서 I/O 를 하는 코드(ConcurrentHashMap.computeIfAbsent 등)는 JDK 21 가상 스레드를
     * 캐리어에 묶어(pinning) 실험과 상관없는 요청까지 멈출 수 있어서, 서버 흉내에는 플랫폼 풀을 쓴다.
     */
    public static volatile int threads = 0;

    /** 송신이 밀렸으면(p99 > 1ms 또는 최대 > 간격 × 5) 이 실행은 믿지 않는다. */
    public String sendCheck(double rate) {
        long interval = (long) (1e9 / rate);
        boolean bad = sendLag.pct(99) > 1_000_000 || sendLag.max() > interval * 5;
        return String.format(
                "송신 지연 p99 %s · 최대 %s%s",
                Lat.ms(sendLag.pct(99)), Lat.ms(sendLag.max()), bad ? " ← 부하기가 밀림, 이 실행은 버린다" : "");
    }

    /** 성공 · 실패를 모두 포함한 지연(드롭 제외). */
    public Lat latency() {
        Lat l = new Lat();
        for (Sample s : samples) {
            if (s.latencyNanos >= 0) {
                l.add(s.latencyNanos);
            }
        }
        return l;
    }

    /** 실패(예외) 수. 드롭 · 미완료는 따로 센다. */
    public long errors() {
        return samples.stream()
                .filter(s -> !s.ok && !"dropped".equals(s.error) && !"incomplete".equals(s.error))
                .count();
    }
}
