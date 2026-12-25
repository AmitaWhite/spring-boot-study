package com.example.demo.notes.threads.web;

import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.apache.coyote.AbstractProtocol;
import org.apache.tomcat.util.threads.ThreadPoolExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.web.context.WebServerInitializedEvent;
import org.springframework.boot.web.embedded.tomcat.TomcatWebServer;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Tomcat 내부 상태를 200ms 마다 들여다보고, 바뀌었을 때만 한 줄 남긴다.
 *
 * <pre>
 * [pool] busy=2/2  queued=3  connections=5/8192
 * </pre>
 *
 * busy        : 지금 요청을 처리 중인 워커 스레드 / server.tomcat.threads.max
 * queued      : 연결은 받았지만 놀고 있는 워커가 없어 executor 큐에서 기다리는 요청 (acceptCount 가 아니다!)
 * connections : Tomcat 이 accept() 해서 들고 있는 연결 / server.tomcat.max-connections
 * acceptCount(OS 대기열)는 Tomcat 이 아직 accept() 하지 않은 연결이라 여기 안 보인다 → netstat -Lan 으로 본다.
 */
@Profile("threads")
@Component
public class TomcatPoolMonitor implements ApplicationListener<WebServerInitializedEvent> {

    private static final Logger log = LoggerFactory.getLogger(TomcatPoolMonitor.class);

    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "pool-monitor");
        t.setDaemon(true);
        return t;
    });

    private String last = "";

    @Override
    public void onApplicationEvent(WebServerInitializedEvent event) {
        if (!(event.getWebServer() instanceof TomcatWebServer tomcat)) {
            return;
        }
        AbstractProtocol<?> protocol =
                (AbstractProtocol<?>) tomcat.getTomcat().getConnector().getProtocolHandler();
        scheduler.scheduleAtFixedRate(() -> report(protocol), 0, 200, TimeUnit.MILLISECONDS);
    }

    private void report(AbstractProtocol<?> protocol) {
        Executor executor = protocol.getExecutor();
        String pool;
        if (executor instanceof ThreadPoolExecutor tpe) {
            pool = String.format(
                    "busy=%d/%d  queued=%d",
                    tpe.getActiveCount(),
                    tpe.getMaximumPoolSize(),
                    tpe.getQueue().size());
        } else {
            // spring.threads.virtual.enabled=true 면 요청마다 가상 스레드를 새로 만드는 executor 라 "풀"이 없다
            pool = "virtual-threads(풀 없음)";
        }
        String now = String.format(
                "%s  connections=%d/%d", pool, protocol.getConnectionCount(), protocol.getMaxConnections());
        if (!now.equals(last)) {
            last = now;
            log.info("[pool] {}", now);
        }
    }
}
