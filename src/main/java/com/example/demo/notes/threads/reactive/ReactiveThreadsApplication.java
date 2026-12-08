package com.example.demo.notes.threads.reactive;

import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.embedded.netty.NettyReactiveWebServerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;

/**
 * MVC 앱과 같은 "느린 작업"을 WebFlux(Netty) 로 돌려 보는 비교용 앱. 포트 8082.
 *
 * <pre>
 * ./gradlew bootRunReactive
 * </pre>
 *
 * 한 프로젝트에 web(서블릿) · webflux 가 같이 있어서 생기는 일 두 가지를 여기서 정리한다.
 * 1) 둘 다 있으면 Spring 은 서블릿(MVC)을 고른다 → 이 앱만 REACTIVE 로 강제한다.
 * 2) REACTIVE 여도 Tomcat 이 클래스패스에 있으면 Tomcat 을 서버로 고른다 → Netty 팩토리를 직접 등록한다.
 *
 * {@code @Profile("reactive")}: DemoApplication(com.example.demo 전체 스캔)이 이 클래스를
 * 설정 클래스로 주워 가지 않게 막는다. 이 앱은 main 에서 reactive 프로필을 켜고 뜬다.
 */
@Profile("reactive")
@SpringBootApplication(exclude = {DataSourceAutoConfiguration.class, HibernateJpaAutoConfiguration.class})
public class ReactiveThreadsApplication {

    public static void main(String[] args) {
        new SpringApplicationBuilder(ReactiveThreadsApplication.class)
                .web(WebApplicationType.REACTIVE)
                .profiles("reactive")
                .run(args);
    }

    @Bean
    NettyReactiveWebServerFactory nettyReactiveWebServerFactory() {
        return new NettyReactiveWebServerFactory();
    }
}
