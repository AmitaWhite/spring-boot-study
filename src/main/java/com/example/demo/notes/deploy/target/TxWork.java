package com.example.demo.notes.deploy.target;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** INSERT → 잠듦 → 커밋. 잠든 사이에 앱이 내려가면 이 행이 남는가? */
@Profile("deploy")
@Service
class TxWork {

    private final JdbcTemplate jdbc;

    TxWork(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public void run(String id, long ms) {
        jdbc.update("insert into tx_rows(id) values (?)", id);
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("잠든 중에 인터럽트됨", e);
        }
    }
}
