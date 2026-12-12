package com.example.demo.notes.writepath.lab.jpa;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.context.annotation.Profile;

/**
 * JPA 실험(3)만 쓰는 작은 Spring 앱. JpaLab 이 MySQL 컨테이너를 띄운 뒤 이 앱을 그 주소로 시작한다.
 * @Profile("writepath"): DemoApplication 의 컴포넌트 스캔이 이 클래스를 주워 가지 않게 막는다.
 */
@Profile("writepath")
@SpringBootApplication
@EntityScan(basePackageClasses = WpEntities.class)
public class WpJpaApp {
}
