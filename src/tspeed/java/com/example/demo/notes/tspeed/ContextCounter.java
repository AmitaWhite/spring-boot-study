package com.example.demo.notes.tspeed;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.ContextRefreshedEvent;

/**
 * 컨텍스트가 새로 뜰 때마다 불린다(META-INF/spring.factories 로 등록).
 * 스프링 부트는 컨텍스트를 만들 때 spring.factories 의 ApplicationContextInitializer 를 모두 부른다.
 * 테스트 컨텍스트 캐시에서 꺼내 쓸 때는 불리지 않는다. 그래서 "불린 횟수 = 새로 뜬 횟수"다.
 */
public class ContextCounter implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    public static final class Info {
        public final int id;
        final long startNanos;
        public long loadMs = -1;
        public int beans = -1;
        public boolean closed;
        public final ConfigurableApplicationContext ctx;

        Info(int id, ConfigurableApplicationContext ctx) {
            this.id = id;
            this.ctx = ctx;
            this.startNanos = System.nanoTime();
        }
    }

    private static final List<Info> all = new ArrayList<>();
    private static final Map<Object, Info> byContext = new IdentityHashMap<>();
    private static int closes;

    @Override
    public void initialize(ConfigurableApplicationContext ctx) {
        Info info;
        synchronized (ContextCounter.class) {
            info = new Info(all.size() + 1, ctx);
            all.add(info);
            byContext.put(ctx, info);
        }
        ctx.addApplicationListener(event -> {
            if (event instanceof ContextRefreshedEvent e && e.getApplicationContext() == ctx) {
                info.loadMs = (System.nanoTime() - info.startNanos) / 1_000_000;
                info.beans = ctx.getBeanFactory().getBeanDefinitionCount();
            } else if (event instanceof ContextClosedEvent e && e.getApplicationContext() == ctx) {
                synchronized (ContextCounter.class) {
                    if (!info.closed) {
                        info.closed = true;
                        closes++;
                    }
                }
            }
        });
    }

    public static synchronized int loads() {
        return all.size();
    }

    public static synchronized int closes() {
        return closes;
    }

    public static synchronized List<Info> since(int fromLoads) {
        return new ArrayList<>(all.subList(fromLoads, all.size()));
    }

    public static synchronized List<Info> all() {
        return new ArrayList<>(all);
    }

    public static synchronized Info of(Object ctx) {
        return byContext.get(ctx);
    }
}
