package com.example.demo.notes.deploy.target;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.data.jpa.JpaRepositoriesAutoConfiguration;
import org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableAsync;

/**
 * docs/notes/deploy 의 셧다운 실험 대상 앱. DeployLab 이 java 자식 프로세스로 띄우고 SIGTERM 을 보낸다.
 *
 * - 이 패키지(notes.deploy.target)만 스캔한다. JPA 는 끄고 JdbcTemplate + H2 파일 DB 만 쓴다.
 * - 설정은 deploy-lab.properties (--spring.config.name=deploy-lab). 레포의 application.properties 는 안 읽는다.
 * - @Profile("deploy"): DemoApplication 의 컴포넌트 스캔이 이 패키지의 빈(@EnableAsync 포함)을 주워 가지 않게 막는다.
 */
@Profile("deploy")
@EnableAsync
@SpringBootApplication(exclude = {HibernateJpaAutoConfiguration.class, JpaRepositoriesAutoConfiguration.class})
public class DeployTargetApp {

    public static void main(String[] args) {
        SpringApplication app = new SpringApplication(DeployTargetApp.class);
        app.setAdditionalProfiles("deploy");
        app.run(args);
    }

    /** "EV <epoch ms> <이름> <나머지>" — 랩이 이 줄로 시각을 맞춘다. */
    static void ev(String s) {
        System.out.println("EV " + System.currentTimeMillis() + " " + s);
    }
}
