package com.example.demo.notes.tspeed.app.s4slice;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demo.notes.tspeed.Report;
import com.example.demo.notes.tspeed.app.member.Member;
import com.example.demo.notes.tspeed.app.member.MemberRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** 리포지토리 슬라이스: JPA · DataSource 만. 기본으로 내장 DB로 바꾸고, 테스트마다 트랜잭션 + 롤백. */
@DataJpaTest(showSql = false) // 기본(true)이면 SQL 을 표준 출력에 찍어 결과가 길어진다
class S3DataJpaTest {

    @Autowired
    MemberRepository members;

    @Autowired
    ApplicationContext ctx;

    @Test
    void save() {
        members.save(new Member("s3@x", "n", null));
        assertThat(members.count()).isEqualTo(1);
        Report.note(Probe.describe(ctx));
        Report.note(Probe.db(ctx));
        Report.note("테스트 안 트랜잭션: " + TransactionSynchronizationManager.isActualTransactionActive());
    }
}
