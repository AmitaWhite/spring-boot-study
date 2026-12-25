package com.example.demo.notes.page.app;

import com.example.demo.notes.page.common.Box;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * 8절 뒷부분에서 띄우는 작은 Spring Boot 앱. DataSource · Hikari · JPA(Hibernate) · Spring Data 는 자동 설정 기본값이다.
 * 테이블은 만들지도 고치지도 않는다(ddl-auto=none). 웹 서버는 띄우지 않는다.
 */
@SpringBootApplication
public class PageApp {

    public static ConfigurableApplicationContext start() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("spring.datasource.url", Box.jdbcUrl());
        p.put("spring.datasource.username", "root");
        p.put("spring.datasource.password", Box.PASSWORD);
        p.put("spring.jpa.hibernate.ddl-auto", "none");
        p.put("spring.main.banner-mode", "off");
        p.put("spring.jmx.enabled", "false");
        p.put("logging.level.root", "WARN");
        return new SpringApplicationBuilder(PageApp.class)
                .web(WebApplicationType.NONE)
                .properties(p)
                .logStartupInfo(false)
                .run();
    }
}
