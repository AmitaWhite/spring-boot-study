package com.example.demo.practice.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * 1단계 · 유틸 안에 이음매 넣기 — 부르는 쪽 수백 곳은 그대로 두고 유틸 한 곳만 고친다.
 *   ./gradlew practiceTest --tests '*session.Step1*'
 *
 * 할 일: SessionUtility (TODO 1-1, 1-2). 이 테스트는 고치지 않는다.
 * 첫 테스트는 처음부터 초록이다. 고치기 전의 동작을 고정해 두는 테스트이고, 다 고친 뒤에도 초록이어야 한다.
 */
class Step1_SessionOverrideTest {

    Requests.CountingSession session;
    Requests.Worker otherTab; // 같은 세션의 다른 요청을 받을 풀 스레드

    @BeforeEach
    void 사용자_1로_로그인한_요청() {
        session = Requests.login(1L);
        Requests.bind(session);
        otherTab = new Requests.Worker("옆-탭-요청");
    }

    @AfterEach
    void 요청_끝() {
        Requests.end();
        otherTab.close();
    }

    @Test
    void 덮어쓰지_않으면_세션_값_그대로() {
        assertThat(SessionUtility.getUserId()).isEqualTo(1L);
    }

    @Test
    void runAs_안에서는_덮어쓴_값() {
        Long inside = SessionUtility.runAs(999L, SessionUtility::getUserId);

        assertThat(inside).isEqualTo(999L);
    }

    @Test
    void runAs가_끝나면_세션_값으로_돌아온다_안에서_예외가_나도() {
        SessionUtility.runAs(999L, () -> "저장 성공");
        assertThat(SessionUtility.getUserId()).as("정상으로 끝난 뒤").isEqualTo(1L);

        assertThatThrownBy(() -> SessionUtility.runAs(999L, () -> {
                    throw new IllegalStateException("저장 실패");
                }))
                .hasMessage("저장 실패");
        assertThat(SessionUtility.getUserId()).as("예외로 끝난 뒤").isEqualTo(1L);
    }

    @Test
    void runAs를_겹쳐_불러도_한_겹씩_돌아온다() {
        String trace = SessionUtility.runAs(999L, () -> {
            Long before = SessionUtility.getUserId();
            Long inner = SessionUtility.runAs(500L, SessionUtility::getUserId);
            Long after = SessionUtility.getUserId();
            return before + " → " + inner + " → " + after;
        });

        assertThat(trace).isEqualTo("999 → 500 → 999");
        assertThat(SessionUtility.getUserId()).isEqualTo(1L);
    }

    @Test
    void 같은_세션의_다른_요청은_덮어쓴_값을_보지_않는다() {
        Long seenByOther = SessionUtility.runAs(999L, () -> otherTab.handle(session, SessionUtility::getUserId));

        assertThat(seenByOther).as("옆 탭 요청이 본 사용자 id").isEqualTo(1L);
    }

    @Test
    void 같은_스레드가_받는_다음_요청에_값이_남지_않는다() {
        try (var pooled = new Requests.Worker("풀-스레드")) {
            pooled.handle(
                    session,
                    () -> { // 요청 A: runAs 안에서 예외
                        try {
                            return SessionUtility.runAs(999L, () -> {
                                throw new IllegalStateException("저장 실패");
                            });
                        } catch (IllegalStateException e) {
                            return null;
                        }
                    });

            Long next = pooled.handle(Requests.login(2L), SessionUtility::getUserId);

            assertThat(next).as("같은 스레드의 다음 요청(사용자 2)이 본 id").isEqualTo(2L);
        }
    }

    @Test
    void 요청이_없는_스레드에서도_runAs_안에서는_덮어쓴_값() {
        try (var batch = new Requests.Worker("배치-스레드")) {
            Long inside = batch.withoutRequest(() -> SessionUtility.runAs(999L, SessionUtility::getUserId));

            assertThat(inside).isEqualTo(999L);
        }
    }
}
