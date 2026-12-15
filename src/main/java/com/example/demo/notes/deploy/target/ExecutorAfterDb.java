package com.example.demo.notes.deploy.target;

import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * 작업 실행기(applicationTaskExecutor)가 DataSource 에 "의존"하게 만든다.
 *
 * 스프링은 빈을 만든 순서의 반대로, 그리고 의존하는 쪽을 먼저 없앤다.
 * 실행기가 DataSource 에 의존하면 → 실행기가 먼저 없어지면서(남은 작업을 기다리며) → 그다음에 DB 풀이 닫힌다.
 * --deploy.executor-after-db=true 일 때만 켠다.
 */
@Profile("deploy")
@Component
@ConditionalOnProperty(name = "deploy.executor-after-db", havingValue = "true")
class ExecutorAfterDb implements BeanFactoryPostProcessor {

    @Override
    public void postProcessBeanFactory(ConfigurableListableBeanFactory bf) {
        BeanDefinition d = bf.getBeanDefinition("applicationTaskExecutor");
        d.setDependsOn("dataSource");
    }
}
