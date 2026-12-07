package com.example.demo.notes.lifecycle;

import org.springframework.beans.factory.BeanNameAware;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.stereotype.Component;

import com.example.demo.coffee.CoffeeRepository;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;

/**
 * Bean 생명주기의 각 단계를 콘솔 로그로 드러내는 학습용 빈.
 *
 * 한 클래스에 초기화/소멸 훅을 전부 구현한 것은 실행 순서를 한눈에 보기 위한
 * 의도적인 선택이다. 실제 코드에서는 이 중 하나만 고르면 된다.
 */
@Component
public class LifecycleDemoBean implements BeanNameAware, InitializingBean, DisposableBean {

    private static final String TAG = "[LIFECYCLE]";

    private final CoffeeRepository coffeeRepository;
    private String beanName;

    public LifecycleDemoBean(CoffeeRepository coffeeRepository) {
        this.coffeeRepository = coffeeRepository;
        // 이 시점에는 생성자 주입이 이미 끝나 있다. 필드 주입이었다면 여기서 null 이다.
        log("1. 생성자 실행 — coffeeRepository = " + describe(coffeeRepository));
    }

    @Override
    public void setBeanName(String name) {
        this.beanName = name;
        log("2. BeanNameAware.setBeanName() — 컨테이너가 부여한 이름 = " + name);
    }

    @PostConstruct
    public void postConstruct() {
        log("3. @PostConstruct — 의존성 주입 완료 직후");
    }

    @Override
    public void afterPropertiesSet() {
        log("4. InitializingBean.afterPropertiesSet() — @PostConstruct 다음");
    }

    @PreDestroy
    public void preDestroy() {
        log("5. @PreDestroy — 컨테이너 종료 시작");
    }

    @Override
    public void destroy() {
        log("6. DisposableBean.destroy() — @PreDestroy 다음");
    }

    public String getBeanName() {
        return beanName;
    }

    /**
     * 주입된 객체의 실제 런타임 타입. CoffeeRepository는 인터페이스일 뿐이므로
     * Spring Data JPA가 만든 프록시 클래스 이름이 찍힌다.
     */
    public String getRepositoryRuntimeType() {
        return coffeeRepository.getClass().getName();
    }

    private static String describe(Object o) {
        return o == null ? "null" : o.getClass().getSimpleName();
    }

    private static void log(String message) {
        System.out.println(TAG + " LifecycleDemoBean " + message);
    }
}
