package com.example.demo.notes.ddl.common;

import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 앱 흉내 부하: 열린 루프로 읽기(PK 조회)와 쓰기(PK 로 UPDATE 한 행)를 섞어 보낸다.
 *
 * - 요청은 "보내려던 시각"에 나가고, 지연은 그 시각부터 잰다(앞 요청이 막혀도 다음 요청은 제시각에 나간다).
 * - 서버 스레드는 Tomcat 기본처럼 플랫폼 200개, DB 커넥션 풀은 10개(Hikari 기본). 쿼리 타임아웃은 없다.
 * - 정해 둔 시각(ms)에 일(DDL, 긴 트랜잭션 등)을 별도 스레드에서 시작한다.
 * - 100ms 마다 "메타데이터 락을 기다리는 세션 수"와 "커넥션을 기다리는 요청 수"를 본다.
 */
public final class Load {

    public record Sample(long atMs, long latNanos, boolean write, boolean ok, String err) {}

    public record Probe(long atMs, long mdlWaiting, int poolWaiting) {}

    /** 정해 둔 시각에 할 일. 시작 · 끝 시각과 결과를 남긴다. */
    public static final class Event {
        public final String name;
        public final long atMs;
        final Job job;
        public volatile long startMs = -1;
        public volatile long endMs = -1;
        public volatile String result = "";

        Event(String name, long atMs, Job job) {
            this.name = name;
            this.atMs = atMs;
            this.job = job;
        }

        public double tookSec() {
            return (endMs - startMs) / 1000.0;
        }
    }

    public interface Job {
        /** 결과 한 줄을 돌려준다. 예외는 결과로 적는다. */
        String run(Load load) throws Exception;
    }

    private final HikariDataSource ds;
    private final double readRate;
    private final double writeRate;
    private final int rows;
    public final List<Sample> samples = Collections.synchronizedList(new ArrayList<>());
    public final List<Probe> probes = Collections.synchronizedList(new ArrayList<>());
    public final List<Event> events = new ArrayList<>();
    public final Lat sendLag = new Lat();
    public final AtomicLong maxInFlight = new AtomicLong();
    public long incomplete;
    /** 이 시각(ms)이 되면 더 보내지 않는다. 이벤트 안에서 "끝나고 3초 뒤까지"처럼 정한다. */
    public volatile long stopAtMs = Long.MAX_VALUE;
    /** 쓰기 한 번이 고치는 행 수(id 부터 연속). 1 이면 한 행. 배치 작업 흉내는 20 처럼 준다. */
    public int writeSpan = 1;

    private long startNanos;

    public Load(HikariDataSource ds, double readRate, double writeRate, int rows) {
        this.ds = ds;
        this.readRate = readRate;
        this.writeRate = writeRate;
        this.rows = rows;
    }

    public Event at(long ms, String name, Job job) {
        Event e = new Event(name, ms, job);
        events.add(e);
        return e;
    }

    /** 지금이 부하 시작부터 몇 ms 인지. */
    public long nowMs() {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }

    /**
     * durationMs 동안 보낸다. 다 보낸 뒤 진행 중인 요청을 최대 waitMs 기다린다.
     * 이벤트는 끝날 때까지 기다린다(최대 waitMs).
     */
    public Load run(long durationMs, long waitMs) {
        double rate = readRate + writeRate;
        long interval = (long) (1e9 / rate);
        long n = (long) (rate * durationMs / 1000.0);
        int every = writeRate > 0 ? (int) Math.round(rate / writeRate) : Integer.MAX_VALUE;
        ExecutorService ex = Executors.newFixedThreadPool(
                200, Thread.ofPlatform().daemon(true).name("load-", 0).factory());
        AtomicLong inFlight = new AtomicLong();
        Map<Long, Long> pending = new ConcurrentHashMap<>();
        AtomicBoolean closed = new AtomicBoolean();
        AtomicBoolean done = new AtomicBoolean();
        startNanos = System.nanoTime() + 50_000_000L;

        Thread sampler = Thread.ofPlatform().daemon(true).start(() -> {
            try (Connection c = Box.connect();
                    PreparedStatement ps = c.prepareStatement(
                            "SELECT COUNT(*) FROM information_schema.processlist WHERE state = 'Waiting for table metadata lock'")) {
                while (!done.get()) {
                    long m;
                    try (ResultSet rs = ps.executeQuery()) {
                        rs.next();
                        m = rs.getLong(1);
                    }
                    int w = ds.getHikariPoolMXBean().getThreadsAwaitingConnection();
                    probes.add(new Probe(nowMs(), m, w));
                    Lat.sleep(100_000_000L);
                }
            } catch (Exception e) {
                System.out.println("  (감시 중단: " + e + ")");
            }
        });

        List<Thread> eventThreads = new ArrayList<>();
        List<Event> todo = new ArrayList<>(events);
        todo.sort((a, b) -> Long.compare(a.atMs, b.atMs));
        int nextEvent = 0;
        SplittableRandom rnd = new SplittableRandom(42);

        for (long i = 0; i < n; i++) {
            long intended = startNanos + i * interval;
            Lat.until(intended);
            sendLag.add(System.nanoTime() - intended);
            long atMs = (intended - startNanos) / 1_000_000;
            if (atMs >= stopAtMs) {
                break;
            }
            while (nextEvent < todo.size() && todo.get(nextEvent).atMs <= atMs) {
                Event e = todo.get(nextEvent++);
                eventThreads.add(Thread.ofPlatform().start(() -> {
                    e.startMs = nowMs();
                    try {
                        e.result = e.job.run(this);
                    } catch (Exception x) {
                        e.result = "실패: " + oneLine(x);
                    }
                    e.endMs = nowMs();
                }));
            }
            boolean write = i % every == 0;
            long id = 1 + rnd.nextInt(rows);
            long now = inFlight.incrementAndGet();
            maxInFlight.accumulateAndGet(now, Math::max);
            final long idx = i;
            pending.put(idx, intended);
            ex.submit(() -> {
                String err = null;
                try (Connection c = ds.getConnection()) {
                    if (write) {
                        try (PreparedStatement ps =
                                c.prepareStatement("UPDATE orders SET amount = amount + 1 WHERE id >= ? AND id < ?")) {
                            ps.setLong(1, id);
                            ps.setLong(2, id + writeSpan);
                            ps.executeUpdate();
                        }
                    } else {
                        try (PreparedStatement ps =
                                c.prepareStatement("SELECT id, amount, memo FROM orders WHERE id = ?")) {
                            ps.setLong(1, id);
                            try (ResultSet rs = ps.executeQuery()) {
                                rs.next();
                            }
                        }
                    }
                } catch (Throwable t) {
                    err = t.getClass().getSimpleName();
                } finally {
                    long lat = System.nanoTime() - intended;
                    inFlight.decrementAndGet();
                    synchronized (samples) {
                        if (!closed.get() && pending.remove(idx) != null) {
                            samples.add(new Sample(atMs, lat, write, err == null, err));
                        }
                    }
                }
            });
        }
        long deadline = System.nanoTime() + waitMs * 1_000_000L;
        while (!pending.isEmpty() && System.nanoTime() < deadline) {
            Lat.sleep(10_000_000L);
        }
        synchronized (samples) {
            closed.set(true);
            long end = System.nanoTime();
            for (var e : pending.entrySet()) {
                samples.add(new Sample(
                        (e.getValue() - startNanos) / 1_000_000, end - e.getValue(), false, false, "incomplete"));
                incomplete++;
            }
        }
        for (Thread t : eventThreads) {
            try {
                t.join(Math.max(1, (deadline - System.nanoTime()) / 1_000_000));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        done.set(true);
        try {
            sampler.join(2000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        ex.shutdown();
        samples.sort((a, b) -> Long.compare(a.atMs, b.atMs));
        return this;
    }

    public static String oneLine(Throwable x) {
        String m = x.getMessage() == null ? "" : x.getMessage().replace('\n', ' ');
        if (m.length() > 90) {
            m = m.substring(0, 90) + "…";
        }
        return x.getClass().getSimpleName() + ": " + m;
    }

    /** [fromMs, toMs) 에 보내기로 한 요청들. */
    public Stat stat(long fromMs, long toMs) {
        Stat s = new Stat();
        synchronized (samples) {
            for (Sample x : samples) {
                if (x.atMs >= fromMs && x.atMs < toMs) {
                    s.add(x);
                }
            }
        }
        return s;
    }

    public long mdlMax(long fromMs, long toMs) {
        synchronized (probes) {
            return probes.stream()
                    .filter(p -> p.atMs >= fromMs && p.atMs < toMs)
                    .mapToLong(Probe::mdlWaiting)
                    .max()
                    .orElse(0);
        }
    }

    public int poolMax(long fromMs, long toMs) {
        synchronized (probes) {
            return probes.stream()
                    .filter(p -> p.atMs >= fromMs && p.atMs < toMs)
                    .mapToInt(Probe::poolWaiting)
                    .max()
                    .orElse(0);
        }
    }

    /** 요청 묶음의 통계. */
    public static final class Stat {
        public final Lat all = new Lat();
        public final Lat reads = new Lat();
        public final Lat writes = new Lat();
        public long ok;
        public long fail;
        public final Map<String, Long> errs = new TreeMap<>();

        void add(Sample x) {
            all.add(x.latNanos);
            (x.write ? writes : reads).add(x.latNanos);
            if (x.ok) {
                ok++;
            } else {
                fail++;
                errs.merge(x.err, 1L, Long::sum);
            }
        }

        public long count() {
            return ok + fail;
        }

        public String okPct() {
            return count() == 0 ? "-" : String.format("%.0f%%", 100.0 * ok / count());
        }
    }

    /** 창(windowMs)마다 한 줄: 시각 · 성공% · p99 · 최대 · MDL 대기 · 풀 대기. ■ 는 표시한 구간. */
    public void timeline(long windowMs, long endMs, long markFrom, long markTo) {
        System.out.println("  " + Text.pad("초", 9) + Text.rpad("요청", 6) + Text.rpad("성공", 6) + Text.rpad("p99", 10)
                + Text.rpad("최대", 10) + Text.rpad("MDL 대기", 10) + Text.rpad("풀 대기", 9));
        for (long t = 0; t < endMs; t += windowMs) {
            Stat s = stat(t, t + windowMs);
            boolean mark = t < markTo && t + windowMs > markFrom;
            String label = String.format("%3d~%-3d", t / 1000, (t + windowMs) / 1000) + (mark ? "■" : " ");
            System.out.println("  " + Text.pad(label, 9) + Text.rpad(String.valueOf(s.count()), 6)
                    + Text.rpad(s.okPct(), 6)
                    + Text.rpad(s.count() == 0 ? "-" : Lat.ms(s.all.pct(99)), 10)
                    + Text.rpad(s.count() == 0 ? "-" : Lat.ms(s.all.max()), 10)
                    + Text.rpad(String.valueOf(mdlMax(t, t + windowMs)), 10)
                    + Text.rpad(String.valueOf(poolMax(t, t + windowMs)), 9));
        }
    }

    public String sendCheck() {
        double rate = readRate + writeRate;
        long interval = (long) (1e9 / rate);
        boolean bad = sendLag.pct(99) > 1_000_000 || sendLag.max() > Math.max(interval * 5, 5_000_000);
        return String.format(
                "송신 지연 p99 %s · 최대 %s%s",
                Lat.ms(sendLag.pct(99)), Lat.ms(sendLag.max()), bad ? " ← 부하기가 밀림, 이 실행은 버린다" : "");
    }
}
