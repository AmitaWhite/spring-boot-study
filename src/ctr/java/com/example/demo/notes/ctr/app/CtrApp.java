package com.example.demo.notes.ctr.app;

import com.example.demo.notes.ctr.common.Cg;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 컨테이너 실험(2 · 3 · 8절)의 대상 앱. web + actuator 만 있는 작은 Boot 앱.
 * <ul>
 * <li>/leak?mb=8 — 1MB 짜리 byte[]를 mb개 만들어 static 목록에 붙잡는다(메모리 누수 흉내).</li>
 * <li>/ping — 아무 일도 안 하는 정상 요청.</li>
 * </ul>
 * 준비가 끝나면 READY 줄을 찍는다(JVM이 뜬 뒤 ms, 그동안 쓴 CPU, 그동안 쿼터에 막힌 횟수).
 */
@SpringBootApplication
public class CtrApp {

    public static void main(String[] args) {
        SpringApplication.run(CtrApp.class, args);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void ready() {
        var os = (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
        var st = Cg.kv("cpu.stat");
        var hs = ManagementFactory.getPlatformMXBean(com.sun.management.HotSpotDiagnosticMXBean.class);
        System.out.println(
                "READY heapMb=" + (Long.parseLong(hs.getVMOption("MaxHeapSize").getValue()) >> 20)
                        + " uptimeMs=" + ManagementFactory.getRuntimeMXBean().getUptime()
                        + " cpuMs=" + os.getProcessCpuTime() / 1_000_000
                        + " throttled=" + st.getOrDefault("nr_throttled", -1L)
                        + " throttledMs=" + st.getOrDefault("throttled_usec", -1000L) / 1000
                        + " cur=" + Cg.memMb());
        System.out.flush();
    }

    @RestController
    static class LeakController {

        private static final List<byte[]> HELD = new ArrayList<>();

        @GetMapping("/leak")
        String leak(@RequestParam(defaultValue = "8") int mb) {
            synchronized (HELD) {
                for (int k = 0; k < mb; k++) {
                    HELD.add(new byte[1 << 20]);
                }
                return "held=" + HELD.size() + " cur=" + Cg.memMb() + " swap=" + (Cg.num("memory.swap.current") >> 20)
                        + " rss=" + Cg.rssMb();
            }
        }

        @GetMapping("/ping")
        String ping() {
            return "ok";
        }
    }
}
