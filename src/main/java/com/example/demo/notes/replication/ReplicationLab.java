package com.example.demo.notes.replication;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Profile;

/**
 * docs/notes/replication 실습 전용 앱.
 *
 * - docs/notes/replication 의 Docker MySQL 두 대(원본 3311 · 레플리카 3312)에 붙는다.
 * - 시나리오는 ReplicationRunner 가 고른다.
 *
 * @Profile("replication"): DemoApplication 의 컴포넌트 스캔이 이 클래스를 주워 가지 않게 막는다.
 *
 *   (cd docs/notes/replication && docker compose up -d)
 *   ./gradlew -q replicationLab -Pscenario=stale
 */
@Profile("replication")
@SpringBootApplication
public class ReplicationLab {

    public static void main(String[] args) {
        SpringApplication app = new SpringApplication(ReplicationLab.class);
        app.setAdditionalProfiles("replication");
        app.run(args);
    }
}
