package com.example.demo.notes.deploy.target;

import jakarta.annotation.PostConstruct;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

/** @Async 작업: ms 잠든 뒤 jobs 표에 행 하나. 행 수 = 끝까지 간 작업 수. */
@Profile("deploy")
@Component
class TargetJobs {

    private final JdbcTemplate jdbc;

    TargetJobs(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @PostConstruct
    void schema() {
        jdbc.execute("create table if not exists jobs(id bigint primary key)");
        jdbc.execute("create table if not exists tx_rows(id varchar(64) primary key)");
    }

    @Async
    public void run(long id, long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            DeployTargetApp.ev("job-interrupted " + id);
            return;
        }
        try {
            jdbc.update("insert into jobs(id) values (?)", id);
        } catch (RuntimeException e) {
            DeployTargetApp.ev("job-failed " + id + " " + e.getClass().getSimpleName() + ": "
                    + String.valueOf(e.getMessage()).lines().findFirst().orElse(""));
        }
    }
}
