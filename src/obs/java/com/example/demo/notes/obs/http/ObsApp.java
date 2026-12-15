package com.example.demo.notes.obs.http;

import java.lang.management.ManagementFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * 관측 비용 HTTP 실험(E7)의 대상 앱. web + actuator + brave + prometheus 만 있는 작은 Boot 앱.
 * 조건은 모두 실행 인자(--logging... --management...)로 바꾼다. HttpLab 이 띄운다.
 */
@SpringBootApplication
public class ObsApp {

    public static void main(String[] args) {
        SpringApplication.run(ObsApp.class, args);
    }

    @RestController
    static class OrderController {

        private static final Logger log = LoggerFactory.getLogger("com.example.shop.order.OrderService");

        private final long iters;
        private final int lines;

        OrderController(@Value("${obs.work-iters}") long iters, @Value("${obs.log-lines:0}") int lines) {
            this.iters = iters;
            this.lines = lines;
        }

        /** 정해진 횟수만큼 계산하는 일 (시간 기준 spin 이 아니다: 선점당해도 일의 양이 같다). */
        static long work(long iters, long seed) {
            long x = seed | 1;
            for (long k = 0; k < iters; k++) {
                x ^= x << 13;
                x ^= x >>> 7;
                x ^= x << 17;
            }
            return x;
        }

        /** 요청의 일(work)에만 쓴 벽시계 ns 누적. 조건에 따라 일 자체가 느려졌는지(코어 경쟁 등) 대조한다. */
        static final java.util.concurrent.atomic.LongAdder WORK_NS = new java.util.concurrent.atomic.LongAdder();

        @GetMapping("/orders/{id}")
        String order(@PathVariable long id) {
            long w0 = System.nanoTime();
            long r = work(iters, id);
            WORK_NS.add(System.nanoTime() - w0);
            for (int k = 0; k < lines; k++) {
                log.info("order {} step {} paid r={}", id, k, r & 0xff);
            }
            return "ok " + (r & 0xffff);
        }

        /**
         * 서버 쪽 누적값: 프로세스 CPU ns, 자바 스레드 CPU 합 ns(JIT 컴파일러 · GC 스레드는 빠진다),
         * JVM 전체 할당 바이트, GC 횟수 · 시간.
         */
        @GetMapping("/stats")
        String stats() {
            var os = (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
            var tm = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
            long gc = 0;
            long gcMs = 0;
            for (var g : ManagementFactory.getGarbageCollectorMXBeans()) {
                gc += Math.max(0, g.getCollectionCount());
                gcMs += Math.max(0, g.getCollectionTime());
            }
            long thr = 0;
            for (long id : tm.getAllThreadIds()) {
                thr += Math.max(0, tm.getThreadCpuTime(id));
            }
            return "cpu=" + os.getProcessCpuTime() + ";thr=" + thr + ";alloc=" + tm.getTotalThreadAllocatedBytes() + ";gc=" + gc
                    + ";gcMs=" + gcMs + ";work=" + WORK_NS.sum();
        }
    }
}
