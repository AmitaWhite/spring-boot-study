package com.example.demo.notes.aop;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.Banner;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 7절. HandlerInterceptor 가 컨트롤러 메서드의 @Timed 를 읽는다.
 * 127.0.0.1:18330 에 실제 서버를 띄우고 HttpClient 로 요청한다(8080은 쓰지 않는다).
 */
public final class WebApp {

    private WebApp() {}

    @RestController
    public static class OrderController {
        @Timed("a")
        @GetMapping("/a")
        public String a() {
            return "a";
        }

        @TimedOrder("b")
        @GetMapping("/b")
        public String b() {
            return "b";
        }

        @GetMapping("/c")
        public String c() {
            return "c";
        }

        @GetMapping("/orders") // 6절 (1)에서 리플렉션으로만 본다
        public String list() {
            return "orders";
        }
    }

    @Timed("클래스")
    @RestController
    public static class AdminController {
        @GetMapping("/admin/x")
        public String x() {
            return "x";
        }
    }

    public interface ApiSpec {
        @Timed("spec")
        @GetMapping("/spec")
        String spec();
    }

    @RestController
    public static class SpecController implements ApiSpec {
        @Override
        public String spec() {
            return "spec";
        }
    }

    /** 읽는 쪽. 요청마다 무엇이 보였는지 찍는다. 응답은 바꾸지 않는다. */
    public static class TimedInterceptor implements HandlerInterceptor {
        @Override
        public boolean preHandle(HttpServletRequest req, HttpServletResponse res, Object handler) {
            System.out.println("    preHandle " + req.getDispatcherType() + " " + req.getRequestURI());
            if (!(handler instanceof HandlerMethod hm)) {
                System.out.println("      handler = " + handler.getClass().getSimpleName() + " (HandlerMethod 아님)");
                try { // 확인 없이 바꿨다면 어떻게 되는지 시험만 해 보고 넘어간다(잡아서 찍기만)
                    HandlerMethod forced = (HandlerMethod) handler;
                    System.out.println("      강제 형 변환 → " + forced);
                } catch (ClassCastException e) {
                    System.out.println("      (확인 없이 바꿨다면) ClassCastException — 시험만 하고 넘어감");
                }
                return true;
            }
            System.out.println("      handler = " + hm.getBeanType().getSimpleName() + "."
                    + hm.getMethod().getName() + "()");
            System.out.println("      hm.getMethod().getAnnotation(Timed)  → "
                    + AopLab.ann(hm.getMethod().getAnnotation(Timed.class)));
            System.out.println("      hm.getMethodAnnotation(Timed)        → "
                    + AopLab.ann(hm.getMethodAnnotation(Timed.class))
                    + " · hasMethodAnnotation=" + hm.hasMethodAnnotation(Timed.class));
            System.out.println("      hm.getBeanType().getAnnotation(Timed) → "
                    + AopLab.ann(hm.getBeanType().getAnnotation(Timed.class)));
            System.out.println("      findMergedAnnotation(beanType, Timed) → "
                    + AopLab.ann(AnnotatedElementUtils.findMergedAnnotation(hm.getBeanType(), Timed.class)));
            return true;
        }
    }

    /** 확인 없이 HandlerMethod 로 바꾸는 인터셉터. /naive/** 에만 건다. */
    public static class NaiveInterceptor implements HandlerInterceptor {
        @Override
        public boolean preHandle(HttpServletRequest req, HttpServletResponse res, Object handler) {
            HandlerMethod hm = (HandlerMethod) handler;
            System.out.println("    naive preHandle " + hm.getMethod().getName());
            return true;
        }
    }

    @Configuration
    public static class WebConfig implements WebMvcConfigurer {
        @Override
        public void addInterceptors(InterceptorRegistry registry) {
            registry.addInterceptor(new TimedInterceptor());
            registry.addInterceptor(new NaiveInterceptor()).addPathPatterns("/naive/**");
        }
    }

    static void run(List<String> extra) throws Exception {
        List<String> p = new ArrayList<>(List.of(
                "server.address=127.0.0.1",
                "server.port=18330",
                "logging.level.root=WARN",
                "logging.pattern.console=%-5level [%logger{0}] %msg%nopex%n")); // 스택 트레이스는 생략
        p.addAll(extra);
        try (var ctx = new SpringApplicationBuilder(
                        AopLab.Base.class,
                        OrderController.class,
                        AdminController.class,
                        SpecController.class,
                        WebConfig.class)
                .web(WebApplicationType.SERVLET)
                .bannerMode(Banner.Mode.OFF)
                .logStartupInfo(false)
                .properties(p.toArray(String[]::new))
                .run()) {
            HttpClient client =
                    HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
            for (String path : List.of("/a", "/b", "/c", "/admin/x", "/spec", "/nope", "/naive/nope")) {
                System.out.println("GET " + path);
                HttpResponse<String> r = client.send(
                        HttpRequest.newBuilder(URI.create("http://127.0.0.1:18330" + path))
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
                System.out.println("  → " + r.statusCode());
            }
        }
    }
}
