package com.example.demo.notes.mb.app;

import com.example.demo.notes.mb.common.Box;
import com.zaxxer.hikari.HikariDataSource;
import java.util.LinkedHashMap;
import java.util.Map;
import org.apache.ibatis.annotations.Mapper;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * 실험마다 띄우는 작은 Spring Boot 앱. 자동 설정(DataSource · Hikari · MyBatis · 트랜잭션)은 기본값 그대로다.
 * 실험마다 다른 것(드라이버 설정 · MyBatis 설정)은 속성으로만 바꾼다. 웹 서버는 띄우지 않는다.
 */
@SpringBootApplication
@MapperScan(basePackages = "com.example.demo.notes.mb.app", annotationClass = Mapper.class)
public class MbApp {

    /** jdbcExtra: 접속 문자열에 더할 드라이버 설정. more: 더 바꿀 속성 (키, 값, 키, 값 …) */
    public static ConfigurableApplicationContext start(String jdbcExtra, String... more) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("spring.datasource.url", Box.jdbcUrl(jdbcExtra));
        p.put("spring.datasource.username", "root");
        p.put("spring.datasource.password", Box.PASSWORD);
        p.put("spring.main.banner-mode", "off");
        p.put("spring.jmx.enabled", "false");
        p.put("logging.level.root", "WARN");
        p.put("mybatis.mapper-locations", "classpath:mb/*.xml");
        p.put("mybatis.configuration.map-underscore-to-camel-case", "true");
        for (int i = 0; i + 1 < more.length; i += 2) {
            p.put(more[i], more[i + 1]);
        }
        ConfigurableApplicationContext ctx = new SpringApplicationBuilder(MbApp.class)
                .web(WebApplicationType.NONE)
                .properties(p)
                .logStartupInfo(false)
                .run();
        // Hikari 는 커넥션 10개를 뒤에서 채운다. 새 커넥션은 접속 때 SELECT 를 보내서 문장 수에 섞이므로,
        // 다 찰 때까지 기다린 뒤 실험을 시작한다.
        HikariDataSource ds = ctx.getBean(HikariDataSource.class);
        try (var c = ds.getConnection()) {
            c.isValid(1);
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException(e);
        }
        long until = System.nanoTime() + 10_000_000_000L;
        while (ds.getHikariPoolMXBean().getTotalConnections() < ds.getMaximumPoolSize() && System.nanoTime() < until) {
            Box.sleep(50);
        }
        Box.sleep(200);
        return ctx;
    }
}
