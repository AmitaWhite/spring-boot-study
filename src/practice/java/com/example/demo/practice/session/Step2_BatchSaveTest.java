package com.example.demo.practice.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * 2단계 · 묶음 저장을 runAs 로 — 옛 방식이 왜 불안했는지 보고, 바꾼다.
 *   ./gradlew practiceTest --tests '*session.Step2*'
 *
 * 할 일: BatchSaveService.saveAll (TODO 2). 1단계가 먼저 있어야 한다. 이 테스트는 고치지 않는다.
 * 첫 테스트는 처음부터 초록이다. 옛 방식의 위험을 그대로 보여 주는 테스트다.
 */
class Step2_BatchSaveTest {

    Requests.CountingSession session;
    BatchSaveService batch = new BatchSaveService();
    Long[] seenByOther = new Long[1];
    Requests.Worker otherTab;

    @BeforeEach
    void 사용자_1로_로그인한_요청() {
        session = Requests.login(1L);
        Requests.bind(session);
        otherTab = new Requests.Worker("옆-탭-요청");
        // 두 저장 사이에 같은 세션의 다른 요청(옆 탭)이 들어와 사용자 id 를 읽는다
        batch.midway = () -> seenByOther[0] = otherTab.handle(session, SessionUtility::getUserId);
    }

    @AfterEach
    void 요청_끝() {
        Requests.end();
        otherTab.close();
    }

    @Test
    void 옛_방식은_같은_세션의_다른_요청에게_바꾼_값이_보인다() {
        List<String> saved = batch.saveAllBySwappingSession(999L);

        assertThat(saved).containsExactly("주문(커피) by 999", "포인트(100) by 999");
        assertThat(SessionUtility.getUserId()).as("끝난 뒤 원복").isEqualTo(1L);
        assertThat(seenByOther[0]).as("옆 탭 요청이 본 사용자 id — 남의 id").isEqualTo(999L);
        assertThat(session.writes).as("세션에 쓴 횟수").isEqualTo(2);
    }

    @Test
    void saveAll은_같은_결과를_내고_다른_요청에게는_원래_값이_보인다() {
        List<String> saved = batch.saveAll(999L);

        assertThat(saved).containsExactly("주문(커피) by 999", "포인트(100) by 999");
        assertThat(SessionUtility.getUserId()).as("끝난 뒤").isEqualTo(1L);
        assertThat(seenByOther[0]).as("옆 탭 요청이 본 사용자 id").isEqualTo(1L);
    }

    @Test
    void saveAll은_세션에_한_번도_쓰지_않는다() {
        batch.saveAll(999L);

        assertThat(session.writes).as("세션에 쓴 횟수").isZero();
    }
}
