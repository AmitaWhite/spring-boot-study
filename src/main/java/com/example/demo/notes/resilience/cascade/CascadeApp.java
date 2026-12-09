package com.example.demo.notes.resilience.cascade;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration;
import org.springframework.context.annotation.Profile;

/**
 * 장애 전파 실험용 Spring MVC 앱 (Tomcat). CascadeLab 이 띄우고 끈다.
 *
 * DB 는 안 쓰므로 DataSource · JPA 자동 설정을 끈다.
 * 이 패키지(notes.resilience.cascade)만 스캔한다.
 *
 * @Profile("net"): DemoApplication 의 컴포넌트 스캔이 이 클래스를 주워 가지 않게 막는다.
 */
@Profile("net")
@SpringBootApplication(exclude = {DataSourceAutoConfiguration.class,
    HibernateJpaAutoConfiguration.class})
public class CascadeApp {
}
