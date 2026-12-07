package com.example.demo.notes.lifecycle;

/**
 * 클래스 자체에는 어떤 Spring 어노테이션도 없다.
 * 등록과 초기화/소멸 훅 지정은 전부 {@link LifecycleConfig}가 담당한다.
 *
 * 내가 소스를 수정할 수 없는 외부 라이브러리 클래스를 빈으로 올릴 때 쓰는 방식이며,
 * 이 경우 @PostConstruct를 붙일 수 없으므로 @Bean(initMethod)가 대안이 된다.
 */
public class InitMethodDemoBean {

    private static final String TAG = "[LIFECYCLE]";

    public void setUp() {
        System.out.println(TAG + " InitMethodDemoBean @Bean(initMethod=\"setUp\") 실행");
    }

    public void tearDown() {
        System.out.println(TAG + " InitMethodDemoBean @Bean(destroyMethod=\"tearDown\") 실행");
    }
}
