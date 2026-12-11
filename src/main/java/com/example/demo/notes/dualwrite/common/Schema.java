package com.example.demo.notes.dualwrite.common;

import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;

/** 실험에 쓰는 테이블. H2 · MySQL 둘 다에서 도는 문법만 쓴다. */
public final class Schema {

    private Schema() {
    }

    private static final List<String> DDL = List.of(
            "DROP TABLE IF EXISTS orders",
            "DROP TABLE IF EXISTS outbox",
            "DROP TABLE IF EXISTS points",
            "DROP TABLE IF EXISTS processed_message",
            "DROP TABLE IF EXISTS processed_log",
            "DROP TABLE IF EXISTS idempotency_key",
            "DROP TABLE IF EXISTS idem_loose",
            "DROP TABLE IF EXISTS payments",
            // 주문. id 는 생산자가 1, 2, 3 … 으로 정한다
            """
            CREATE TABLE orders (
              id BIGINT PRIMARY KEY,
              item VARCHAR(40) NOT NULL,
              created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP)""",
            // 아웃박스: 주문과 같은 트랜잭션에서 "보낼 메시지"를 적어 두는 표
            """
            CREATE TABLE outbox (
              id BIGINT AUTO_INCREMENT PRIMARY KEY,
              aggregate_id BIGINT NOT NULL,
              payload VARCHAR(100) NOT NULL,
              status VARCHAR(10) NOT NULL,
              created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP)""",
            "CREATE INDEX outbox_status_id ON outbox (status, id)",
            // 소비자: 포인트 잔액 + 처리한 메시지 기록 (유니크 / 유니크 없음)
            "CREATE TABLE points (user_id BIGINT PRIMARY KEY, balance BIGINT NOT NULL)",
            "CREATE TABLE processed_message (message_id VARCHAR(40) PRIMARY KEY)",
            "CREATE TABLE processed_log (message_id VARCHAR(40) NOT NULL)",
            // API 멱등 키: 유니크 키로 먼저 "찜"하는 표 / 유니크 없이 나중에 적는 표
            """
            CREATE TABLE idempotency_key (
              idem_key VARCHAR(64) PRIMARY KEY,
              request_hash VARCHAR(64) NOT NULL,
              status VARCHAR(12) NOT NULL,
              response VARCHAR(200),
              locked_at TIMESTAMP(3) NOT NULL)""",
            "CREATE TABLE idem_loose (idem_key VARCHAR(64) NOT NULL, response VARCHAR(200))",
            """
            CREATE TABLE payments (
              id BIGINT AUTO_INCREMENT PRIMARY KEY,
              idem_key VARCHAR(64),
              amount INT NOT NULL)""");

    public static void create(JdbcTemplate jdbc) {
        DDL.forEach(jdbc::execute);
    }

    public static void truncate(JdbcTemplate jdbc, String... tables) {
        for (String t : tables) {
            jdbc.execute("TRUNCATE TABLE " + t);
        }
    }
}
