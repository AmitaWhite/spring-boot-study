package com.example.demo.notes.tspeed;

import com.example.demo.notes.tspeed.app.member.MemberRepository;
import org.springframework.context.ApplicationContext;
import org.springframework.core.Ordered;
import org.springframework.test.context.TestContext;
import org.springframework.test.context.TestExecutionListener;

/**
 * Spring 테스트 실행 리스너(META-INF/spring.factories 로 기본 리스너들 사이에 끼운다).
 * 테스트 메서드마다 그 테스트가 받은 컨텍스트의 번호를 적는다.
 * -Dtspeed.probe=true 면 클래스가 끝난 뒤 그 컨텍스트의 DB에 회원이 몇 행 남았는지 센다(5-3 · 6절).
 * 순서 2100: 의존성 주입(2000)이 컨텍스트를 꺼낸 뒤, 트랜잭션(4000)보다 앞.
 */
public class ClassContextListener implements TestExecutionListener, Ordered {

    @Override
    public int getOrder() {
        return 2100;
    }

    @Override
    public void beforeTestMethod(TestContext testContext) {
        record(testContext);
    }

    @Override
    public void afterTestClass(TestContext testContext) {
        if (!Boolean.getBoolean("tspeed.probe") || !testContext.hasApplicationContext()) {
            return;
        }
        ApplicationContext ctx = testContext.getApplicationContext();
        String[] names = ctx.getBeanNamesForType(MemberRepository.class);
        if (names.length > 0) {
            long rows = ctx.getBean(MemberRepository.class).count();
            Report.note("클래스가 끝난 뒤 DB의 회원 행: " + rows);
        }
    }

    private void record(TestContext testContext) {
        ContextCounter.Info info = ContextCounter.of(testContext.getApplicationContext());
        if (info != null) {
            Report.used(testContext.getTestClass().getName(), info.id);
        }
    }
}
