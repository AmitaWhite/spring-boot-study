package com.example.demo.practice.tx;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * 5단계 · study.md 장면 3 ~ 5(자기 호출 · 롤백되는 예외 · 안쪽 실패를 바깥에서 잡기) — 예측을 코드로 적는다.
 *   ./gradlew practiceTest --tests '*tx.Step5*'
 *
 * 할 일: 아래 "예측" 자리(-1L, 예측_필요.class)를 내 답으로 바꾼다. TxRules · PointService · OrderLab 은 고치지 않는다.
 * 답을 바꾸기 전에 대상 메서드를 먼저 읽고, 돌리기 전에 전부 적는다. 틀린 것만 다시 생각해서 고친다.
 * 예외 클래스를 적을 때는 import 도 직접 한다.
 */
@SpringBootTest
class Step5_TxRulesTest {

    /** 아직 예측하지 않았다는 표시. 내 답(예외 클래스)으로 바꾼다. */
    static class 예측_필요 extends RuntimeException {}

    @Autowired
    TxRules rules;

    @Autowired
    OrderLab orders;

    @Autowired
    AuditLogRepository logs;

    @BeforeEach
    void 로그_비우기() {
        logs.deleteAll();
    }

    // ── study.md 장면 3: 같은 클래스 안에서 부르면 ──

    @Test
    void 자기_호출() {
        assertThatThrownBy(() -> rules.outer("자기 호출")).isInstanceOf(IllegalStateException.class);
        assertThat(logs.count()).as("outer() → this.inner() 뒤에 남은 로그 수").isEqualTo(/* 예측 */ -1L);
    }

    @Test
    void 바깥에서_inner를_직접_부르면() {
        assertThatThrownBy(() -> rules.inner("프록시 경유")).isInstanceOf(IllegalStateException.class);
        assertThat(logs.count()).as("프록시를 거쳐 inner() 를 부른 뒤 남은 로그 수").isEqualTo(/* 예측 */ -1L);
    }

    // ── study.md 장면 4: 예외가 났는데 커밋된다? ──

    @Test
    void 언체크_예외() {
        assertThatThrownBy(() -> rules.unchecked()).isInstanceOf(IllegalStateException.class);
        assertThat(logs.count()).as("RuntimeException 뒤 남은 로그 수").isEqualTo(/* 예측 */ -1L);
    }

    @Test
    void 체크_예외() {
        assertThatThrownBy(() -> rules.checked()).isInstanceOf(IOException.class);
        assertThat(logs.count()).as("IOException 뒤 남은 로그 수").isEqualTo(/* 예측 */ -1L);
    }

    @Test
    void 체크_예외_rollbackFor() {
        assertThatThrownBy(() -> rules.checkedWithRollbackFor()).isInstanceOf(IOException.class);
        assertThat(logs.count()).as("rollbackFor = Exception.class 일 때 남은 로그 수").isEqualTo(/* 예측 */ -1L);
    }

    @Test
    void 예외를_삼키면() {
        assertThatCode(() -> rules.swallowed()).doesNotThrowAnyException();
        assertThat(logs.count()).as("catch 로 삼킨 뒤 남은 로그 수").isEqualTo(/* 예측 */ -1L);
    }

    // ── study.md 장면 5: 안쪽 실패를 바깥에서 잡으면 ──

    @Test
    void REQUIRED_안쪽_실패를_바깥이_catch() {
        assertThatThrownBy(() -> orders.placeOrder()).as("호출자가 받는 예외는?").isInstanceOf(/* 예측 */ 예측_필요.class);
        assertThat(logs.count()).as("남은 로그 수 (주문 저장 · 포인트 적립)").isEqualTo(/* 예측 */ -1L);
    }

    @Test
    void REQUIRES_NEW_안쪽_실패를_바깥이_catch() {
        assertThatCode(() -> orders.placeOrderWithNewTxPoint()).doesNotThrowAnyException();
        assertThat(logs.findAll())
                .extracting(AuditLog::getMessage)
                .as("남은 로그의 메시지들 — \"주문 저장\", \"포인트 적립\" 중 무엇이 남나")
                .containsExactly(/* 예측: 남은 메시지를 문자열로 */ "?");
    }
}
