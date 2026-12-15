package com.example.demo.notes.obs.micro;

import ch.qos.logback.classic.AsyncAppender;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;

/**
 * 비동기 어펜더의 큐가 차면 (E2). 뒤쪽 어펜더를 일부러 느리게 만든다 (한 줄에 consumerUs µs, 바쁜 대기).
 *
 * <pre>
 *   몰아치기: q256-dflt · q256-thr0 · q256-never · q8192-dflt
 *     초당 rate 줄을 sec 초 동안 (10줄에 1줄은 WARN, 나머지 INFO), 소비자는 초당 1e6/consumerUs 줄
 *   종료:     stop-8192 (Boot 처럼 stop() 을 부름) · exit-8192 (아무도 stop() 을 안 부름)
 *     큐 8192 칸을 단숨에 채우고 바로 종료, 소비자는 한 줄에 500µs
 * </pre>
 *
 * 버려지는 줄 수 · 남는 줄 수는 속도와 큐 크기로 정해지는 산수다. 실측은 그 산수가 맞는지 확인하는 용도.
 */
final class Queue {

    private Queue() {
    }

    /** 일부러 느린 어펜더. sleep 이 아니라 바쁜 대기 (stop() 의 interrupt 에 일찍 깨지 않게). */
    static final class Slow extends AppenderBase<ILoggingEvent> {
        final long costNs;
        final AtomicLong info = new AtomicLong();
        final AtomicLong warn = new AtomicLong();

        Slow(long costNs) {
            this.costNs = costNs;
        }

        @Override
        protected void append(ILoggingEvent e) {
            long until = System.nanoTime() + costNs;
            while (System.nanoTime() < until) {
                Thread.onSpinWait();
            }
            (e.getLevel() == Level.WARN ? warn : info).incrementAndGet();
        }
    }

    static void run(String cond, Map<String, String> kv) throws InterruptedException {
        LoggerContext ctx = Logs.reset();
        boolean shutdown = cond.startsWith("stop") || cond.startsWith("exit");
        long consumerUs = shutdown ? 500 : 20;
        Slow slow = new Slow(consumerUs * 1000);
        slow.setContext(ctx);
        slow.setName("SLOW");
        slow.start();
        int q = cond.contains("8192") ? 8192 : 256;
        int thr = cond.contains("thr0") || shutdown ? 0 : -1;
        boolean never = cond.contains("never");
        AsyncAppender a = Logs.async(ctx, slow, q, thr, never);
        Logs.root(ctx, a, Level.INFO);
        Logger log = ctx.getLogger("com.example.shop.order.OrderService");
        kv.put("queue", String.valueOf(q));
        kv.put("discardingThreshold", String.valueOf(a.getDiscardingThreshold()));
        kv.put("neverBlock", String.valueOf(never));
        kv.put("consumerUs", String.valueOf(consumerUs));
        if (shutdown) {
            for (int k = 0; k < q; k++) {
                log.info("line {}", k);
            }
            long t0 = System.nanoTime();
            if (cond.startsWith("stop")) {
                ctx.stop(); // Boot 는 logging.register-shutdown-hook=true(기본)로 종료 때 이걸 부른다
            }
            kv.put("stopMs", Child.f((System.nanoTime() - t0) / 1e6));
            kv.put("sent", String.valueOf(q));
            kv.put("written", String.valueOf(slow.info.get() + slow.warn.get()));
            return; // Child.main 이 System.exit(0) — 남은 큐는 데몬 일꾼과 함께 사라진다
        }
        int rate = 100_000;
        double sec = 1.0;
        int total = (int) (rate * sec);
        long[] lat = new long[total];
        // late = 보내려던 시각부터 호출이 끝날 때까지. 앞 호출이 막혀 늦게 시작한 몫까지 센다 (조정된 누락 방지)
        long[] late = new long[total];
        long gap = 1_000_000_000L / rate;
        // 워밍업: 느린 소비자가 따라올 수 있는 속도로 2만 줄 (JIT)
        for (int k = 0; k < 20_000; k++) {
            log.info("warm {}", k);
            long until = System.nanoTime() + consumerUs * 1000 + 2_000;
            while (System.nanoTime() < until) {
                Thread.onSpinWait();
            }
        }
        LogConds.waitDrained(a);
        slow.info.set(0);
        slow.warn.set(0);
        long start = System.nanoTime();
        int warns = 0;
        for (int k = 0; k < total; k++) {
            long intended = start + k * gap;
            while (System.nanoTime() < intended) {
                Thread.onSpinWait();
            }
            long t0 = System.nanoTime();
            if (k % 10 == 9) {
                log.warn("line {}", k);
                warns++;
            } else {
                log.info("line {}", k);
            }
            long t1 = System.nanoTime();
            lat[k] = t1 - t0;
            late[k] = t1 - intended;
        }
        long prodNs = System.nanoTime() - start;
        LogConds.waitDrained(a);
        ctx.stop();
        Arrays.sort(lat);
        Arrays.sort(late);
        long sum = 0;
        for (long l : lat) {
            sum += l;
        }
        kv.put("rate", String.valueOf(rate));
        kv.put("sentInfo", String.valueOf(total - warns));
        kv.put("sentWarn", String.valueOf(warns));
        kv.put("writtenInfo", String.valueOf(slow.info.get()));
        kv.put("writtenWarn", String.valueOf(slow.warn.get()));
        kv.put("producerSec", Child.f(prodNs / 1e9));
        kv.put("callP50us", Child.f(lat[total / 2] / 1e3));
        kv.put("callP99us", Child.f(lat[(int) (total * 0.99)] / 1e3));
        kv.put("callP999us", Child.f(lat[(int) (total * 0.999)] / 1e3));
        kv.put("callMaxUs", Child.f(lat[total - 1] / 1e3));
        kv.put("lateP50us", Child.f(late[total / 2] / 1e3));
        kv.put("lateP99us", Child.f(late[(int) (total * 0.99)] / 1e3));
        kv.put("lateP999us", Child.f(late[(int) (total * 0.999)] / 1e3));
        kv.put("lateMaxMs", Child.f(late[total - 1] / 1e6));
        long over1ms = 0;
        for (long l : lat) {
            if (l >= 1_000_000L) {
                over1ms++;
            }
        }
        // 일꾼은 큐를 한꺼번에 비우고(drainTo) 한 묶음을 다 쓴 뒤에야 칸이 빈다 → 막힘이 드물고 길다
        kv.put("callsOver1ms", String.valueOf(over1ms));
        kv.put("callSumSec", Child.f(sum / 1e9)); // 호출 10만 번에 걸린 시간의 합 (막힘 포함)
    }
}
