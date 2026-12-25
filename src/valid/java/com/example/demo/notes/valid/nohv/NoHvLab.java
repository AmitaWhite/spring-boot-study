package com.example.demo.notes.valid.nohv;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 12-1 0단계: 실행 클래스패스에 hibernate-validator(구현체)가 없으면.
 * build.gradle 의 validLab 이 -Pscenario=nohv 일 때만 이 클래스를 hibernate-validator jar 를 뺀 클래스패스로 띄운다.
 * jakarta.validation-api(어노테이션 · 인터페이스)는 남아 있어서 컴파일 · 실행 모두 된다.
 * ValidLab 과 섞지 않은 것은 ValidLab 이 Hibernate Validator 클래스를 직접 쓰기 때문이다.
 */
public final class NoHvLab {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    public static class App {}

    public record JoinReq(@NotBlank String email) {}

    @RestController
    public static class Api {
        @PostMapping("/join")
        String join(@RequestBody @Valid JoinReq r) {
            return "저장: email='" + r.email() + "'";
        }
    }

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ENGLISH);
        System.out.println("## 실행 클래스패스에 hibernate-validator 가 없는 앱");
        System.out.println("  HibernateValidator 클래스가 있나: "
                + (NoHvLab.class.getClassLoader().getResource("org/hibernate/validator/HibernateValidator.class")
                        != null));
        System.out.println("  jakarta.validation.Valid 클래스가 있나: "
                + (NoHvLab.class.getClassLoader().getResource("jakarta/validation/Valid.class") != null));
        try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(App.class, Api.class)
                .web(WebApplicationType.SERVLET)
                .logStartupInfo(false)
                .properties(
                        "logging.level.root=WARN",
                        "logging.pattern.console=%-5level [%logger{0}] %msg%nopex%n",
                        "spring.main.banner-mode=off",
                        "server.address=127.0.0.1",
                        "server.port=18340",
                        "spring.autoconfigure.exclude="
                                + "org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration,"
                                + "org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration")
                .run()) {
            System.out.println("  앱 시작: 성공 · mvcValidator 빈: "
                    + ctx.getBean("mvcValidator").getClass().getSimpleName());
            System.out.println();
            HttpResponse<String> res = HttpClient.newHttpClient()
                    .send(
                            HttpRequest.newBuilder(URI.create("http://127.0.0.1:18340/join"))
                                    .header("Content-Type", "application/json")
                                    .POST(HttpRequest.BodyPublishers.ofString(
                                            "{\"email\":\"\"}", StandardCharsets.UTF_8))
                                    .build(),
                            HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            System.out.println("POST /join  본문 {\"email\":\"\"}");
            System.out.println("  → " + res.statusCode());
            System.out.println("  본문: " + res.body());
        }
        System.exit(0);
    }
}
