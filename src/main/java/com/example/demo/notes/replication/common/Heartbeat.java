package com.example.demo.notes.replication.common;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 원본에 periodMs 마다 "지금 시각"을 한 줄 쓰는 스레드. 레플리카에서 그 줄을 읽어 지연을 잰다.
 * pt-heartbeat 같은 도구가 하는 일을 직접 만든 것. 지연은 최대 periodMs 만큼 크게 나온다.
 */
public final class Heartbeat implements AutoCloseable {

    private final Thread thread;
    private volatile boolean running = true;

    public Heartbeat(JdbcTemplate src, int periodMs) {
        src.execute("CREATE TABLE IF NOT EXISTS heartbeat (id INT PRIMARY KEY, ts DATETIME(6) NOT NULL)");
        src.update("INSERT INTO heartbeat VALUES (1, NOW(6)) ON DUPLICATE KEY UPDATE ts = NOW(6)");
        thread = Thread.ofPlatform().daemon().name("heartbeat").start(() -> {
            while (running) {
                src.update("UPDATE heartbeat SET ts = NOW(6) WHERE id = 1");
                try {
                    Thread.sleep(periodMs);
                } catch (InterruptedException e) {
                    return;
                }
            }
        });
    }

    @Override
    public void close() throws InterruptedException {
        running = false;
        thread.interrupt();
        thread.join();
    }
}
