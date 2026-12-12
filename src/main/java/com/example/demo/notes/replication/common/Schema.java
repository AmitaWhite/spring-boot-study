package com.example.demo.notes.replication.common;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 실험 테이블. 언제나 원본에만 만들고, 복제로 레플리카에 건너가게 한다.
 * (레플리카는 super_read_only 라 직접 못 만든다.)
 */
public final class Schema {

    private Schema() {
    }

    public static void create(Rig rig) {
        JdbcTemplate src = rig.src();
        for (String t : new String[] { "probe", "member", "member_nouniq", "rp_product", "big", "noise" }) {
            src.execute("DROP TABLE IF EXISTS " + t);
        }
        // 탐침: 한 줄의 v 를 계속 올리며 레플리카에 언제 보이는지 본다
        src.execute("CREATE TABLE probe (id INT PRIMARY KEY, v BIGINT NOT NULL)");
        // 가입: 이메일 유니크 있음 · 없음
        src.execute("CREATE TABLE member (id BIGINT AUTO_INCREMENT PRIMARY KEY,"
                + " email VARCHAR(64) NOT NULL UNIQUE)");
        src.execute("CREATE TABLE member_nouniq (id BIGINT AUTO_INCREMENT PRIMARY KEY,"
                + " email VARCHAR(64) NOT NULL)");
        // 상품: 재고 + 낙관적 잠금 버전. RoutingLab 의 JPA 엔티티(RpProduct)도 이 표를 쓴다
        src.execute("CREATE TABLE rp_product (id BIGINT PRIMARY KEY, name VARCHAR(64) NOT NULL,"
                + " stock INT NOT NULL, version BIGINT NOT NULL)");
        // 큰 트랜잭션용 (PK 필수: PK 없는 ROW 복제는 레플리카가 행마다 표를 훑을 수 있다)
        src.execute("CREATE TABLE big (id INT PRIMARY KEY, pad INT NOT NULL, filler CHAR(100) NOT NULL)");
        // 배경 쓰기 부하용
        src.execute("CREATE TABLE noise (id BIGINT AUTO_INCREMENT PRIMARY KEY, v INT NOT NULL)");
        src.update("INSERT INTO probe VALUES (1, 0)");
        rig.awaitCaughtUp(30);
    }
}
