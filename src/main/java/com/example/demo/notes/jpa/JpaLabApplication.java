package com.example.demo.notes.jpa;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Profile;

/**
 * docs/notes/jpa 실습 전용 앱.
 *
 * DemoApplication 은 com.example.demo 전체를 스캔해서 커피 DataLoader 등이 같이 뜬다.
 * SQL 수를 세는 실험이라 다른 빈이 쿼리를 섞으면 안 되므로, 이 패키지(notes.jpa)만 스캔한다.
 *
 * @Profile("jpa"): DemoApplication 의 컴포넌트 스캔이 이 클래스를 설정 클래스로 주워 가지 않게 막는다.
 *
 *   ./gradlew -q jpaLab -Pscenario=nplus1
 */
@Profile("jpa")
@SpringBootApplication
public class JpaLabApplication {

    public static void main(String[] args) {
        SpringApplication app = new SpringApplication(JpaLabApplication.class);
        app.setAdditionalProfiles("jpa");
        app.run(args);
    }
}
