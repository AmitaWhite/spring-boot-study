package com.example.demo.notes.lifecycle;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Scope;
import org.springframework.beans.factory.config.ConfigurableBeanFactory;

/**
 * 빈을 등록하는 두 번째 방법: 자바 설정.
 *
 * @Component가 "이 클래스를 스캔해서 알아서 등록해줘"라면,
 * @Bean은 "이 메서드가 반환하는 객체를 빈으로 등록해줘"다.
 * 후자는 객체 생성 과정을 내가 직접 통제할 수 있어 외부 라이브러리 클래스에 쓴다.
 */
@Configuration
public class LifecycleConfig {

    @Bean(initMethod = "setUp", destroyMethod = "tearDown")
    public InitMethodDemoBean initMethodDemoBean() {
        System.out.println("[LIFECYCLE] LifecycleConfig @Bean 메서드 호출 — 객체 생성");
        return new InitMethodDemoBean();
    }

    /**
     * prototype 스코프 빈. 컨테이너는 요청받을 때마다 새 인스턴스를 만들고,
     * 만든 뒤로는 관리하지 않는다(그래서 @PreDestroy도 호출되지 않는다).
     */
    @Bean
    @Scope(ConfigurableBeanFactory.SCOPE_PROTOTYPE)
    public PrototypeCounter prototypeCounter() {
        return new PrototypeCounter();
    }
}
