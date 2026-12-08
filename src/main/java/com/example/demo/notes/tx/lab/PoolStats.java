package com.example.demo.notes.tx.lab;

import java.util.concurrent.atomic.AtomicInteger;

import javax.sql.DataSource;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;

/** HikariCP 풀 상태를 읽는다: 사용 중 커넥션 수, 커넥션을 기다리는 스레드 수. */
@Component
@Profile("tx")
public class PoolStats {

    private final HikariDataSource ds;

    public PoolStats(DataSource ds) {
        this.ds = (HikariDataSource) ds;
    }

    private HikariPoolMXBean mx() {
        return ds.getHikariPoolMXBean();
    }

    public int active() {
        return mx().getActiveConnections();
    }

    public int waiting() {
        return mx().getThreadsAwaitingConnection();
    }

    public int maxPool() {
        return ds.getMaximumPoolSize();
    }

    /** 실험 동안 10ms 마다 재서 최댓값을 기록하는 샘플러. close() 로 멈춘다. */
    public Sampler sample() {
        return new Sampler();
    }

    public final class Sampler implements AutoCloseable {
        public final AtomicInteger maxActive = new AtomicInteger();
        public final AtomicInteger maxWaiting = new AtomicInteger();
        private volatile boolean running = true;
        private final Thread thread = Thread.ofPlatform().daemon().start(() -> {
            while (running) {
                maxActive.accumulateAndGet(active(), Math::max);
                maxWaiting.accumulateAndGet(waiting(), Math::max);
                try {
                    Thread.sleep(10);
                } catch (InterruptedException e) {
                    return;
                }
            }
        });

        @Override
        public void close() throws InterruptedException {
            running = false;
            thread.join();
        }
    }
}
