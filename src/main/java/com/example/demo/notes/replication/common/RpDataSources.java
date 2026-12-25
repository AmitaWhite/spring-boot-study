package com.example.demo.notes.replication.common;

import com.zaxxer.hikari.HikariDataSource;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 원본 · 레플리카 커넥션 풀을 하나씩 만든다.
 * 라우팅 실험(RoutingLab)은 이 두 풀을 감싸는 DataSource 를 따로 조립한다.
 */
@Configuration
@Profile("replication")
public class RpDataSources {

    @Bean
    @Primary
    public HikariDataSource source(
            @Value("${rp.source.url}") String url,
            @Value("${rp.user}") String user,
            @Value("${rp.password}") String pw) {
        return pool("rp-source", url, user, pw);
    }

    @Bean
    public HikariDataSource replica(
            @Value("${rp.replica.url}") String url,
            @Value("${rp.user}") String user,
            @Value("${rp.password}") String pw) {
        return pool("rp-replica", url, user, pw);
    }

    @Bean
    @Primary
    public JdbcTemplate sourceJdbc(@Qualifier("source") DataSource ds) {
        return new JdbcTemplate(ds);
    }

    @Bean
    public JdbcTemplate replicaJdbc(@Qualifier("replica") DataSource ds) {
        return new JdbcTemplate(ds);
    }

    static HikariDataSource pool(String name, String url, String user, String pw) {
        HikariDataSource ds = new HikariDataSource();
        ds.setPoolName(name);
        ds.setJdbcUrl(url);
        ds.setUsername(user);
        ds.setPassword(pw);
        ds.setMaximumPoolSize(32);
        ds.setMinimumIdle(4);
        ds.setConnectionTimeout(5_000);
        return ds;
    }
}
