package com.example.demo.notes.cache.app;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;

import com.example.demo.notes.cache.common.Box;

/**
 * 실험마다 띄우는 작은 Spring Boot 앱의 뼈대.
 *
 * 자동 설정(DataSource · Hikari · MyBatis · Redis · 캐시)은 Boot 기본값 그대로 쓰고,
 * 실험마다 다른 것은 속성(props)과 추가 설정 클래스(extra)로만 바꾼다. 컴포넌트 스캔은 하지 않는다.
 */
@SpringBootConfiguration
@EnableAutoConfiguration
public class Boot {

    /** 기본 캐시 설정. 실험이 @EnableCaching(order = …)을 따로 주면 이것을 빼고 띄운다. */
    @EnableCaching
    public static class Caching {
    }

    @Bean
    QueryCounter queryCounter() {
        return new QueryCounter();
    }

    /** 공통 속성: MySQL · Redis 주소, 로그 줄이기. */
    public static Map<String, Object> base() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("spring.datasource.url", Box.jdbcUrl());
        p.put("spring.datasource.username", "root");
        p.put("spring.datasource.password", Box.PASSWORD);
        p.put("spring.data.redis.host", "127.0.0.1");
        p.put("spring.data.redis.port", Box.REDIS_PORT);
        p.put("spring.main.banner-mode", "off");
        p.put("logging.level.root", "WARN");
        p.put("logging.level.org.springframework.cache", "WARN");
        p.put("spring.jmx.enabled", "false");
        p.put("mybatis.configuration.map-underscore-to-camel-case", "true");
        return p;
    }

    /** 웹 없이(또는 web=true 면 Tomcat 과 함께) 띄운다. */
    public static ConfigurableApplicationContext start(Map<String, Object> props, boolean web, Class<?>... extra) {
        java.util.List<Class<?>> list = new java.util.ArrayList<>();
        list.add(Boot.class);
        boolean own = java.util.Arrays.stream(extra).anyMatch(c -> c.isAnnotationPresent(EnableCaching.class));
        if (!own) {
            list.add(Caching.class);
        }
        list.addAll(java.util.List.of(extra));
        Class<?>[] sources = list.toArray(Class<?>[]::new);
        return new SpringApplicationBuilder(sources)
                .web(web ? WebApplicationType.SERVLET : WebApplicationType.NONE)
                .properties(props)
                .logStartupInfo(false)
                .run();
    }
}
