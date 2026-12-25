package com.example.demo.notes.deploy.startup;

import com.example.demo.DemoApplication;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.metrics.buffering.BufferingApplicationStartup;
import org.springframework.boot.context.metrics.buffering.StartupTimeline;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.metrics.StartupStep;

/**
 * B1. 레포 앱(DemoApplication)의 시작 시간은 어디에 쓰이나.
 *
 * DemoApplication 을 고치지 않고, 같은 앱을 BufferingApplicationStartup 을 붙여 띄운 뒤
 * 단계별 · 빈별 시간을 찍고 끝낸다. 기록에 드는 비용이 있으니 시간 측정 실행과는 따로 돈다.
 */
public final class StartupBreakdown {

    private StartupBreakdown() {}

    public static void main(String[] args) {
        long jvmStart = ManagementFactory.getRuntimeMXBean().getStartTime();
        long mainAt = System.currentTimeMillis();
        SpringApplication app = new SpringApplication(DemoApplication.class);
        BufferingApplicationStartup st = new BufferingApplicationStartup(50_000);
        app.setApplicationStartup(st);
        ConfigurableApplicationContext ctx = app.run(args);
        long readyAt = System.currentTimeMillis();
        StartupTimeline tl = st.getBufferedTimeline();

        // 단계(이름별 합계, 자기 자신만이 아니라 안에 든 것 포함)
        Map<Long, String> names = new LinkedHashMap<>();
        Map<Long, Long> parent = new LinkedHashMap<>();
        List<String[]> top = new ArrayList<>();
        List<Object[]> beans = new ArrayList<>();
        // 기록은 단계가 끝나는 순서라 자식이 부모보다 먼저 온다 → 이름부터 다 모은다
        for (StartupTimeline.TimelineEvent e : tl.getEvents()) {
            names.put(e.getStartupStep().getId(), e.getStartupStep().getName());
            parent.put(e.getStartupStep().getId(), e.getStartupStep().getParentId());
        }
        for (StartupTimeline.TimelineEvent e : tl.getEvents()) {
            StartupStep s = e.getStartupStep();
            long ms = e.getDuration().toMillis();
            if (s.getParentId() == null) {
                top.add(new String[] {s.getName(), String.valueOf(ms)});
            }
            if (s.getName().equals("spring.beans.instantiate")) {
                String bean = "?";
                for (StartupStep.Tag t : s.getTags()) {
                    if (t.getKey().equals("beanName")) {
                        bean = t.getValue();
                    }
                }
                Long p = s.getParentId();
                boolean nested = p != null && "spring.beans.instantiate".equals(names.get(p));
                if (!nested) {
                    beans.add(new Object[] {bean, ms});
                }
            }
        }
        System.out.println("BD jvm-to-main-ms " + (mainAt - jvmStart));
        System.out.println("BD main-to-ready-ms " + (readyAt - mainAt));
        System.out.println(
                "BD classes " + ManagementFactory.getClassLoadingMXBean().getLoadedClassCount());
        System.out.println("BD beans " + ctx.getBeanDefinitionCount());
        for (String[] t : top) {
            System.out.println("BD top " + t[1] + " " + t[0]);
        }
        beans.sort(Comparator.comparingLong(o -> -(long) o[1]));
        for (int i = 0; i < Math.min(12, beans.size()); i++) {
            System.out.println("BD bean " + beans.get(i)[1] + " " + beans.get(i)[0]);
        }
        long sum = beans.stream().mapToLong(o -> (long) o[1]).sum();
        System.out.println("BD bean-sum " + sum + " " + beans.size());
        ctx.close();
        System.exit(0);
    }
}
