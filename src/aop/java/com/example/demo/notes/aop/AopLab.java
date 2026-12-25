package com.example.demo.notes.aop;

import com.example.demo.notes.aop.Aspects.BadAspect;
import com.example.demo.notes.aop.Aspects.BindTypoAspect;
import com.example.demo.notes.aop.Aspects.InspectAspect;
import com.example.demo.notes.aop.Aspects.MetaPatternAspect;
import com.example.demo.notes.aop.Aspects.NoRetAspect;
import com.example.demo.notes.aop.Aspects.NoRetBindAspect;
import com.example.demo.notes.aop.Aspects.OtherAspect;
import com.example.demo.notes.aop.Aspects.ShortNameAspect;
import com.example.demo.notes.aop.Aspects.SwallowAspect;
import com.example.demo.notes.aop.Aspects.SwallowOuterAspect;
import com.example.demo.notes.aop.Aspects.TimedAspect;
import com.example.demo.notes.aop.Aspects.TimedOrderAspect;
import com.example.demo.notes.aop.Aspects.TimedValueAspect;
import com.example.demo.notes.aop.Aspects.TypoAspect;
import com.example.demo.notes.aop.Aspects.WithinAspect;
import com.example.demo.notes.aop.Services.Calc;
import com.example.demo.notes.aop.Services.CallService;
import com.example.demo.notes.aop.Services.ClassLevelService;
import com.example.demo.notes.aop.Services.FakeTxManager;
import com.example.demo.notes.aop.Services.MetaService;
import com.example.demo.notes.aop.Services.NoRetService;
import com.example.demo.notes.aop.Services.OrderMapper;
import com.example.demo.notes.aop.Services.OrderMapperFactory;
import com.example.demo.notes.aop.Services.OrderService;
import com.example.demo.notes.aop.Services.PayApi;
import com.example.demo.notes.aop.Services.PayService;
import com.example.demo.notes.aop.Services.PayTxApi;
import com.example.demo.notes.aop.Services.PayTxService;
import com.example.demo.notes.aop.Services.Repo;
import com.example.demo.notes.aop.Services.Warmup;
import com.example.demo.notes.aop.Services.Writer;
import com.example.demo.notes.aop.lib.LibAspect;
import com.example.demo.notes.aop.other.ShortNameOtherAspect;
import com.example.demo.notes.aop.reader.ReaderScan;
import com.example.demo.notes.aop.reader.ReaderService;
import com.example.demo.notes.aop.stereo.StereoNoRet;
import com.example.demo.notes.aop.stereo.StereoOk;
import com.example.demo.notes.aop.stereo.StereoScan;
import java.io.File;
import java.io.IOException;
import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;
import org.aopalliance.aop.Advice;
import org.springframework.aop.Advisor;
import org.springframework.aop.PointcutAdvisor;
import org.springframework.aop.aspectj.AspectJExpressionPointcut;
import org.springframework.aop.framework.Advised;
import org.springframework.aop.framework.AopProxyUtils;
import org.springframework.aop.framework.ProxyConfig;
import org.springframework.aop.support.AopUtils;
import org.springframework.boot.Banner;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.cache.annotation.AnnotationCacheOperationSource;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.EnableAspectJAutoProxy;
import org.springframework.context.annotation.Import;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.annotation.AnnotationUtils;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.ClassUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * docs/notes/annotation-aop 의 실험. 시나리오마다 작은 Spring Boot 컨텍스트를 띄우고(웹 서버 없음, web 만 예외),
 * 메서드를 불러 애스펙트 · 인터셉터가 찍은 줄을 센다. 시간은 재지 않는다(흔들리는 값이라).
 *
 *   first      @Timed + @Around 애스펙트가 한 줄 찍는 기본 모양          (1절)
 *   reader     읽는 쪽이 있나 — @Component 없음 · 포인트컷 오타 · spring.aop.auto · 스타터 없음 (2절)
 *   call       호출이 프록시를 거치나 — this · new · private · final · static · @PostConstruct (3절)
 *   advice     어드바이스가 업무 호출을 바꿀 때 — 예외 삼키기와 @Transactional 순서 · null · 검사 예외 (3-2)
 *   retention  @Retention 을 깜빡하면 — 이름 매칭 · getAnnotation · 매개변수 묶기 · 스테레오타입 (4절)
 *   where      어디에 붙였나 — 인터페이스 · CGLIB 와 JDK 프록시 · 클래스 · 프록시 클래스 이름 (5절)
 *   meta       합성 어노테이션 — @GetMapping 위의 @RequestMapping · @AliasFor · 포인트컷 (6절)
 *   web        HandlerInterceptor 에서 읽기 — 127.0.0.1:18330 에 실제 서버 (7절)
 */
public final class AopLab {

    /** 시나리오마다 같이 올리는 설정. 컴포넌트 스캔은 없다 — 무엇이 빈인지 sources 로만 정한다. */
    @SpringBootConfiguration
    @EnableAutoConfiguration
    public static class Base {}

    /** 2절 (8). Boot 의 자동 설정 대신 직접 켠다. */
    @Configuration
    @EnableAspectJAutoProxy
    public static class EnableAop {}

    /** 2-1. 스캔 밖에 있는 애스펙트를 직접 가져온다(공통 jar 라면 자동 설정 imports 가 하는 일). */
    @Configuration
    @Import(LibAspect.class)
    public static class ImportLib {}

    static final List<String> EXTRA = new ArrayList<>();

    public static void main(String[] args) throws Exception {
        String scenario = "first";
        for (String a : args) {
            if (a.startsWith("--aop.scenario=")) {
                scenario = a.substring("--aop.scenario=".length());
            } else if (a.startsWith("--")) {
                EXTRA.add(a.substring(2)); // 그 밖의 --이름=값 은 앱 설정으로
            }
        }
        switch (scenario) {
            case "first" -> first();
            case "reader" -> reader();
            case "call" -> call();
            case "advice" -> advice();
            case "retention" -> retention();
            case "where" -> where();
            case "meta" -> meta();
            case "web" -> WebApp.run(EXTRA);
            default -> System.out.println("first | reader | call | advice | retention | where | meta | web");
        }
        System.exit(0);
    }

    // ---- 공통 ------------------------------------------------------------------------

    static ConfigurableApplicationContext start(List<String> props, Class<?>... sources) {
        Class<?>[] all =
                Stream.concat(Stream.of(Base.class), Arrays.stream(sources)).toArray(Class<?>[]::new);
        List<String> p = new ArrayList<>(List.of(
                "logging.level.root=WARN",
                "logging.pattern.console=%-5level [%logger{0}] %msg%nopex%n", // 스택 트레이스는 생략
                // 시작 실패는 아래 failed() 가 원인만 줄여 찍는다
                "logging.level.org.springframework.boot.SpringApplication=OFF",
                "logging.level.org.springframework.boot.diagnostics=OFF"));
        p.addAll(props);
        p.addAll(EXTRA);
        Hits.reset();
        return new SpringApplicationBuilder(all)
                .web(WebApplicationType.NONE)
                .bannerMode(Banner.Mode.OFF)
                .logStartupInfo(false)
                .properties(p.toArray(String[]::new))
                .run();
    }

    /** 부르고, 결과(또는 예외)와 그동안 찍힌 줄 수를 한 줄로. 줄 수를 돌려준다. */
    static int call(String label, Callable<Object> body) {
        System.out.println("  " + label);
        Hits.reset();
        String result;
        String message = null;
        try {
            result = "\"" + body.call() + "\"";
        } catch (Throwable e) {
            result = e.getClass().getSimpleName();
            if (e.getMessage() != null) { // 패키지 이름은 줄여 찍는다
                message = e.getMessage().replace("com.example.demo.notes.aop.", "");
            }
        }
        int n = Hits.reset();
        System.out.println("    → " + result + " · 찍힌 줄 " + n);
        if (message != null) {
            System.out.println("      " + message);
        }
        return n;
    }

    static void failed(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        System.out.println("  앱 시작 실패: " + root.getClass().getSimpleName());
        String msg = String.valueOf(root.getMessage()).strip();
        for (String line : msg.split("\n")) {
            System.out.println("    " + line.strip());
        }
    }

    static String ann(Annotation a) {
        if (a == null) {
            return "null";
        }
        return "@" + a.annotationType().getSimpleName() + (a instanceof Timed t ? "(\"" + t.value() + "\")" : "");
    }

    // ---- 1절 -------------------------------------------------------------------------

    static void first() {
        System.out.println("## (1) 애스펙트 하나 · 서비스 하나");
        try (var ctx = start(List.of(), TimedAspect.class, OrderService.class)) {
            OrderService orders = ctx.getBean(OrderService.class);
            call("orders.place()   — @Timed 있음", orders::place);
            call("orders.cancel()  — @Timed 없음", orders::cancel);
            System.out.println("  꺼낸 orders 빈의 클래스: " + orders.getClass().getName());
        }
    }

    // ---- 2절 읽는 쪽이 있나 ------------------------------------------------------------

    static void reader() {
        System.out.println("## (1) 기준 — 스타터 있음 · @EnableAspectJAutoProxy 없음");
        try (var ctx = start(List.of(), TimedAspect.class, OrderService.class)) {
            call("orders.place()", ctx.getBean(OrderService.class)::place);
            printAutoProxyCreator(ctx);
        }

        System.out.println();
        System.out.println("## (2) @Aspect 만 붙인 클래스 — 스캔 범위 안, @Component 없음");
        try (var ctx = start(List.of(), ReaderScan.class)) {
            System.out.println("  NoComponentAspect 빈 개수: "
                    + ctx.getBeanNamesForType(com.example.demo.notes.aop.reader.NoComponentAspect.class).length);
            call("readerService.place()", ctx.getBean(ReaderService.class)::place);
        }
        System.out.println(" (2-b) @Aspect @Component 를 다 붙였지만 스캔 밖 패키지(lib) — 공통 jar 흉내");
        try (var ctx = start(List.of(), ReaderScan.class)) {
            System.out.println("    LibAspect 빈 개수: " + ctx.getBeanNamesForType(LibAspect.class).length);
            call("readerService.place()", ctx.getBean(ReaderService.class)::place);
        }
        System.out.println(" (2-c) 같은 LibAspect 를 @Import 로 가져옴");
        try (var ctx = start(List.of(), ReaderScan.class, ImportLib.class)) {
            System.out.println("    LibAspect 빈 개수: " + ctx.getBeanNamesForType(LibAspect.class).length);
            call("readerService.place()", ctx.getBean(ReaderService.class)::place);
        }

        System.out.println();
        System.out.println("## (3) 포인트컷을 잘못 썼을 때");
        tryPlace("(3-a) 이름 오타 @annotation(com.example.demo.notes.aop.Timd)", List.of(), TypoAspect.class);
        tryPlace("(3-b) 짧은 이름 @annotation(Timed) — 애스펙트가 Timed 와 같은 패키지", List.of(), ShortNameAspect.class);
        tryPlace(
                "(3-c) 짧은 이름 @annotation(Timed) — 애스펙트가 다른 패키지(Timed 를 import 함)",
                List.of(),
                ShortNameOtherAspect.class);
        tryPlace("(3-d) 묶을 이름 오타 @annotation(time) · 매개변수 Timed timed", List.of(), BindTypoAspect.class);

        System.out.println();
        System.out.println("## (4) spring.aop.auto=false");
        tryPlace("(4-a) 스타터 있음 · 설정으로 끔", List.of("spring.aop.auto=false"), TimedAspect.class);
        tryPlace(
                "(4-b) 끈 채로 @EnableAspectJAutoProxy 를 직접 붙임",
                List.of("spring.aop.auto=false"),
                TimedAspect.class,
                EnableAop.class);

        System.out.println();
        System.out.println("## (5) aspectj 가 클래스패스에 없을 때 — TimedAspect 와 같은 모양의 작은 클래스를 컴파일해 본다");
        String full = System.getProperty("java.class.path");
        String cp = Arrays.stream(full.split(File.pathSeparator))
                .filter(s -> !s.contains("aspectj"))
                .collect(Collectors.joining(File.pathSeparator));
        System.out.println(" (5-a) 클래스패스 그대로");
        compile("TimedAspect", full, MINI_ASPECT);
        System.out.println(" (5-b) 이름에 aspectj 가 든 jar 만 뺌");
        compile("TimedAspect", cp, MINI_ASPECT);
        System.out.println("  (뺀 jar: "
                + Arrays.stream(full.split(File.pathSeparator))
                        .filter(s -> s.contains("aspectj"))
                        .map(s -> s.substring(s.lastIndexOf(File.separatorChar) + 1))
                        .collect(Collectors.joining(", "))
                + ")");

        System.out.println();
        System.out.println("## (6) 진단 — 오타 애스펙트와, 같은 빈의 다른 메서드(cancel)를 고르는 애스펙트가 함께 있으면");
        try (var ctx = start(List.of(), TypoAspect.class, OtherAspect.class, OrderService.class)) {
            OrderService orders = ctx.getBean(OrderService.class);
            call("orders.place()   — @Timed 있음", orders::place);
            call("orders.cancel()  — @Timed 없음", orders::cancel);
            System.out.println("    orders 가 프록시인가: " + AopUtils.isAopProxy(orders));
            printAdvisors(orders);
        }
        System.out.println(" (비교) 포인트컷이 맞는 TimedAspect 만 있을 때");
        try (var ctx = start(List.of(), TimedAspect.class, OrderService.class)) {
            printAdvisors(ctx.getBean(OrderService.class));
        }
    }

    /** 2절 (5) 컴파일 실험. 1-1 의 TimedAspect 와 같은 모양(import 셋 + 클래스 몸통). */
    static final String MINI_ASPECT = """
                import org.aspectj.lang.ProceedingJoinPoint;
                import org.aspectj.lang.annotation.Around;
                import org.aspectj.lang.annotation.Aspect;

                @Aspect
                class TimedAspect {
                    @Around("@annotation(Timed)")
                    public Object around(ProceedingJoinPoint pjp) throws Throwable {
                        return pjp.proceed();
                    }
                }
                """;

    /** 그 빈에 걸린 어드바이저를 하나씩. 포인트컷이 AspectJ 식이면 식을, 아니면 어드바이스 종류를. */
    static void printAdvisors(Object bean) {
        if (!(bean instanceof Advised advised)) {
            System.out.println("    (프록시가 아니라 어드바이저도 없다)");
            return;
        }
        System.out.println("    ((Advised) orders).getAdvisors():");
        for (Advisor a : advised.getAdvisors()) {
            System.out.println("      " + describe(a));
        }
    }

    static String describe(Advisor a) {
        Advice advice = a.getAdvice();
        String order = a instanceof Ordered o ? " · order=" + order(o.getOrder()) : "";
        if (a instanceof PointcutAdvisor pa && pa.getPointcut() instanceof AspectJExpressionPointcut p) {
            return p.getExpression() + order;
        }
        return advice.getClass().getSimpleName() + order;
    }

    static String order(int o) {
        return o == Ordered.LOWEST_PRECEDENCE
                ? "LOWEST"
                : o == Ordered.HIGHEST_PRECEDENCE ? "HIGHEST" : String.valueOf(o);
    }

    static void tryPlace(String title, List<String> props, Class<?>... aspects) {
        System.out.println(" " + title);
        Class<?>[] sources = Stream.concat(Arrays.stream(aspects), Stream.of(OrderService.class))
                .toArray(Class<?>[]::new);
        try (var ctx = start(props, sources)) {
            call("orders.place()", ctx.getBean(OrderService.class)::place);
            System.out.println("    orders 가 프록시인가: " + AopUtils.isAopProxy(ctx.getBean(OrderService.class)));
        } catch (Exception e) {
            failed(e);
        }
    }

    static void printAutoProxyCreator(ConfigurableApplicationContext ctx) {
        String name = "org.springframework.aop.config.internalAutoProxyCreator";
        if (!ctx.containsBean(name)) {
            System.out.println("  자동 프록시 생성기: 없음");
            return;
        }
        Object creator = ctx.getBean(name);
        System.out.println("  자동 프록시 생성기: " + creator.getClass().getSimpleName() + " · proxyTargetClass="
                + ((ProxyConfig) creator).isProxyTargetClass());
    }

    static void compile(String name, String classpath, String source) {
        JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
        JavaFileObject file =
                new SimpleJavaFileObject(URI.create("string:///" + name + ".java"), JavaFileObject.Kind.SOURCE) {
                    @Override
                    public CharSequence getCharContent(boolean ignore) {
                        return source;
                    }
                };
        Path out = null;
        try {
            out = Files.createTempDirectory("aoplab");
            DiagnosticCollector<JavaFileObject> diags = new DiagnosticCollector<>();
            boolean ok = javac.getTask(
                            null,
                            null,
                            diags,
                            List.of("-proc:none", "-classpath", classpath, "-d", out.toString()),
                            null,
                            List.of(file))
                    .call();
            System.out.println("  [" + name + "] " + (ok ? "컴파일 성공" : "컴파일 실패"));
            for (Diagnostic<? extends JavaFileObject> d : diags.getDiagnostics()) {
                if (d.getKind() == Diagnostic.Kind.ERROR) {
                    System.out.println("      " + d.getLineNumber() + "번 줄: "
                            + d.getMessage(Locale.ENGLISH).lines().findFirst().orElse(""));
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } finally {
            deleteQuietly(out);
        }
    }

    static void deleteQuietly(Path dir) {
        if (dir == null) {
            return;
        }
        try (Stream<Path> paths = Files.walk(dir)) {
            paths.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        } catch (IOException ignored) {
            // 임시 폴더라 남아도 괜찮다
        }
    }

    // ---- 3절 호출이 프록시를 거치나 -----------------------------------------------------

    static void call() {
        System.out.println("## 시작");
        try (var ctx = start(List.of(), TimedAspect.class, Repo.class, CallService.class, Warmup.class)) {
            CallService calls = ctx.getBean(CallService.class);
            System.out.println("  꺼낸 calls 빈의 클래스: " + calls.getClass().getName());
            var selfField = CallService.class.getDeclaredField("self");
            selfField.setAccessible(true);
            Object self = selfField.get(AopProxyUtils.getSingletonTarget(calls));
            System.out.println("  (진짜 객체의 self 필드: " + self.getClass().getName() + " — @Lazy 가 만든 지연 프록시)");
            System.out.println();
            System.out.println("## 부르기");
            List<String[]> rows = new ArrayList<>();
            rows.add(row("바깥에서 calls.place()", call("(1) calls.place()", calls::place)));
            rows.add(row("안에서 this.place() 두 번", call("(2) calls.placeTwice()", calls::placeTwice)));
            rows.add(row("안에서 self.place() 두 번", call("(3) calls.placeTwiceViaSelf()", calls::placeTwiceViaSelf)));
            rows.add(row(
                    "new 로 만든 객체의 place()",
                    call("(4) new CallService(new Repo()).place()", () -> new CallService(new Repo()).place())));
            rows.add(row("protected · 바깥에서", call("(5) calls.prot()", calls::prot)));
            rows.add(row("package-private · 바깥에서", call("(6) calls.pkg()", calls::pkg)));
            rows.add(row("private · 안에서", call("(7) calls.callPriv() → this.priv()", calls::callPriv)));
            rows.add(row("final · 필드 씀", call("(8) calls.fin()", calls::fin)));
            rows.add(row("final · 필드 안 씀", call("(9) calls.finNoField()", calls::finNoField)));
            rows.add(row("static", call("(10) CallService.stat()", CallService::stat)));
            System.out.println();
            System.out.println("## 한 표로 (메서드에는 모두 @Timed)");
            for (String[] r : rows) {
                System.out.println("  " + r[0] + " → [timed] " + r[1] + "줄");
            }
        } catch (Exception e) {
            failed(e);
        }
    }

    static String[] row(String label, int n) {
        return new String[] {label, String.valueOf(n)};
    }

    // ---- 3-2 어드바이스가 업무 호출을 바꿀 때 -------------------------------------------

    static void advice() {
        System.out.println("## (1) 예외를 삼키는 애스펙트 + @Transactional — 둘 다 @Order 없음");
        adviceRun(SwallowAspect.class);
        System.out.println();
        System.out.println("## (2) 같은 애스펙트에 @Order(Ordered.HIGHEST_PRECEDENCE)");
        adviceRun(SwallowOuterAspect.class);
        System.out.println();
        System.out.println("## (3) 어드바이스가 돌려준 값 · 던진 예외가 메서드 선언과 안 맞을 때");
        try (var ctx = start(List.of(), BadAspect.class, Calc.class)) {
            Calc c = ctx.getBean(Calc.class);
            call("calc.count()  — int 를 돌려주는 메서드에 어드바이스가 null", c::count);
            call("calc.name()   — throws 없는 메서드에서 어드바이스가 IOException", () -> {
                try {
                    return c.name();
                } catch (RuntimeException e) {
                    System.out.println("      잡힌 예외: " + e.getClass().getSimpleName() + " · 원인: " + e.getCause());
                    throw e;
                }
            });
        }
    }

    static void adviceRun(Class<?> aspect) {
        try (var ctx = start(List.of(), aspect, FakeTxManager.class, Writer.class)) {
            Writer w = ctx.getBean(Writer.class);
            System.out.println("  writer 에 걸린 어드바이저 (바깥 → 안 순서):");
            for (Advisor a : ((Advised) w).getAdvisors()) {
                System.out.println("    " + describe(a));
            }
            call("writer.write()  — @Timed @Transactional, 본문은 예외를 던진다", w::write);
        }
    }

    // ---- 4절 보존 정책 ---------------------------------------------------------------

    static void retention() throws Exception {
        Method a = NoRetService.class.getMethod("a");
        System.out.println("## (1) 리플렉션으로 — @TimedNoRet(\"감사\") 이 붙은 a()");
        System.out.println(
                "  a.getAnnotation(TimedNoRet.class)                     → " + ann(a.getAnnotation(TimedNoRet.class)));
        System.out.println("  AnnotatedElementUtils.findMergedAnnotation(a, …)      → "
                + ann(AnnotatedElementUtils.findMergedAnnotation(a, TimedNoRet.class)));

        System.out.println();
        System.out.println("## (2) 이름으로 매칭하는 애스펙트 @annotation(…TimedNoRet)");
        try (var ctx = start(List.of(), NoRetAspect.class, NoRetService.class)) {
            call("noRet.a()", ctx.getBean(NoRetService.class)::a);
        } catch (Exception e) {
            failed(e);
        }

        System.out.println();
        System.out.println("## (3) 매개변수로 묶는 애스펙트 @annotation(t) · TimedNoRet t");
        try (var ctx = start(List.of(), NoRetBindAspect.class, NoRetService.class)) {
            NoRetService s = ctx.getBean(NoRetService.class);
            call("noRet.a()", s::a);
            System.out.println("    noRet 이 프록시인가: " + AopUtils.isAopProxy(s));
        } catch (Exception e) {
            failed(e);
        }

        System.out.println();
        System.out.println("## (4) 내 스테레오타입 — @Component 를 메타로 단 어노테이션을 붙인 클래스, 패키지 스캔");
        try (var ctx = start(List.of(), StereoScan.class)) {
            System.out.println("  @MyService      (RUNTIME)       → StereoOk    빈 "
                    + ctx.getBeanNamesForType(StereoOk.class).length + "개");
            System.out.println("  @MyServiceNoRet (@Retention 없음) → StereoNoRet 빈 "
                    + ctx.getBeanNamesForType(StereoNoRet.class).length + "개");
        }
    }

    // ---- 5절 어디에 붙였나 ------------------------------------------------------------

    static void where() {
        whereRun("## (1) 기본 설정 — CGLIB 프록시 (proxy-target-class=true)", List.of(), InspectAspect.class);
        System.out.println();
        whereRun(
                "## (2) spring.aop.proxy-target-class=false — 인터페이스가 있으면 JDK 동적 프록시",
                List.of("spring.aop.proxy-target-class=false"),
                InspectAspect.class);
        System.out.println();
        whereRun(
                "## (3) (2)와 같고, 애스펙트만 값을 매개변수로 묶는 모양 @annotation(timed)",
                List.of("spring.aop.proxy-target-class=false"),
                TimedValueAspect.class);

        System.out.println();
        System.out.println("## (4) 구현 클래스가 없는 빈 — 인터페이스만 보고 만든 JDK 프록시(매퍼 모양) · 인터페이스 메서드에만 @Timed");
        try (var ctx = start(List.of(), TimedAspect.class, TimedValueAspect.class, OrderMapperFactory.class)) {
            OrderMapper m = ctx.getBean(OrderMapper.class);
            System.out.println("  mapper 의 클래스: " + m.getClass().getName() + " · isAopProxy=" + AopUtils.isAopProxy(m));
            System.out.println("    AopUtils.getTargetClass(mapper) = "
                    + AopUtils.getTargetClass(m).getName());
            call("mapper.find()   — @Timed(\"매퍼\")", m::find);
            call("mapper.other()  — @Timed 없음", m::other);
        }

        System.out.println();
        System.out.println("## (5) 다른 읽는 쪽 — @Transactional · @Cacheable 을 인터페이스 메서드에만 (속성 조회만, 컨텍스트 없음)");
        try {
            Method pay = PayTxApi.class.getMethod("pay");
            Method impl = AopUtils.getMostSpecificMethod(pay, PayTxService.class);
            System.out.println("  구현 메서드 PayTxService.pay() 의 getAnnotation(Transactional) → "
                    + impl.getAnnotation(Transactional.class));
            System.out.println("  AnnotationTransactionAttributeSource.getTransactionAttribute(pay, PayTxService)");
            System.out.println("    → "
                    + new AnnotationTransactionAttributeSource().getTransactionAttribute(pay, PayTxService.class));
            System.out.println("  AnnotationCacheOperationSource.getCacheOperations(pay, PayTxService)");
            var ops = new AnnotationCacheOperationSource().getCacheOperations(pay, PayTxService.class);
            System.out.println("    → "
                    + (ops == null
                            ? "null"
                            : ops.stream()
                                    .map(o -> o.getClass().getSimpleName() + " caches=" + o.getCacheNames())
                                    .toList()));
        } catch (NoSuchMethodException e) {
            throw new IllegalStateException(e);
        }
    }

    static void whereRun(String title, List<String> props, Class<?> aspect) {
        System.out.println(title);
        try (var ctx = start(props, aspect, WithinAspect.class, PayService.class, ClassLevelService.class)) {
            PayApi pay = ctx.getBean(PayApi.class);
            System.out.println("  pay 의 클래스: " + pay.getClass().getName());
            System.out.println("    isAopProxy=" + AopUtils.isAopProxy(pay)
                    + " · isCglibProxy=" + AopUtils.isCglibProxy(pay)
                    + " · isJdkDynamicProxy=" + AopUtils.isJdkDynamicProxy(pay));
            System.out.println("    AopUtils.getTargetClass(pay)  = "
                    + AopUtils.getTargetClass(pay).getSimpleName());
            System.out.println("    ClassUtils.getUserClass(pay)  = "
                    + ClassUtils.getUserClass(pay).getSimpleName());
            System.out.println();
            call("pay.pay()     — @Timed(\"인터페이스\")는 인터페이스 메서드에만", pay::pay);
            call("pay.charge()  — @Timed(\"구현\")은 구현 클래스 메서드에만", pay::charge);
            System.out.println();
            System.out.println("  클래스에 붙은 꼬리표를 프록시에서 찾기 (PayService 에 @Tagged · @TaggedPlain)");
            Class<?> pc = pay.getClass();
            System.out.println("    pay.getClass().getAnnotation(Tagged)        → "
                    + ann(pc.getAnnotation(Tagged.class)) + "   (@Inherited 있음)");
            System.out.println("    pay.getClass().getAnnotation(TaggedPlain)   → "
                    + ann(pc.getAnnotation(TaggedPlain.class)) + "   (@Inherited 없음)");
            System.out.println("    AnnotationUtils.findAnnotation(그 클래스, TaggedPlain) → "
                    + ann(AnnotationUtils.findAnnotation(pc, TaggedPlain.class)));
            System.out.println("    AopUtils.getTargetClass(pay).getAnnotation(TaggedPlain) → "
                    + ann(AopUtils.getTargetClass(pay).getAnnotation(TaggedPlain.class)));
            System.out.println();
            ClassLevelService c = ctx.getBean(ClassLevelService.class);
            System.out.println("  클래스에 @Timed(\"클래스\") — ClassLevelService 의 클래스: "
                    + c.getClass().getName());
            call("c.a()", c::a);
        } catch (Exception e) {
            failed(e);
        }
    }

    // ---- 6절 합성 어노테이션 ----------------------------------------------------------

    static void meta() throws Exception {
        System.out.println("## (1) @GetMapping 만 붙은 메서드에서 @RequestMapping 찾기");
        Method list = WebApp.OrderController.class.getMethod("list");
        System.out.println("  " + WebApp.OrderController.class.getSimpleName() + ".list() 에 붙은 것: "
                + Arrays.stream(list.getDeclaredAnnotations())
                        .map(x -> "@" + x.annotationType().getSimpleName())
                        .toList());
        System.out.println(
                "  list.getAnnotation(GetMapping.class)     → " + mapping(list.getAnnotation(GetMapping.class)));
        System.out.println(
                "  list.getAnnotation(RequestMapping.class) → " + mapping(list.getAnnotation(RequestMapping.class)));
        System.out.println("  AnnotationUtils.findAnnotation(…)        → "
                + mapping(AnnotationUtils.findAnnotation(list, RequestMapping.class)));
        System.out.println("  AnnotatedElementUtils.findMergedAnnotation(…) → "
                + mapping(AnnotatedElementUtils.findMergedAnnotation(list, RequestMapping.class)));

        System.out.println();
        System.out.println("## (2) 내 합성 어노테이션 — @TimedOrder(\"주문\") · @TimedOrderNoAlias(\"환불\") · @Timed(\"직접\")");
        for (String name : List.of("place", "refund", "direct")) {
            Method m = MetaService.class.getMethod(name);
            System.out.printf(
                    "  %-7s getAnnotation(Timed) → %-14s findMergedAnnotation(Timed) → %s%n",
                    name + "()",
                    ann(m.getAnnotation(Timed.class)),
                    ann(AnnotatedElementUtils.findMergedAnnotation(m, Timed.class)));
        }

        System.out.println();
        System.out.println(
                "## (3) 애스펙트 셋을 함께 — @annotation(Timed) · @annotation(TimedOrder) · execution(@(@Timed *) …)");
        try (var ctx = start(
                List.of(), TimedAspect.class, TimedOrderAspect.class, MetaPatternAspect.class, MetaService.class)) {
            MetaService s = ctx.getBean(MetaService.class);
            call("meta.place()   — @TimedOrder(\"주문\")", s::place);
            call("meta.refund()  — @TimedOrderNoAlias(\"환불\")", s::refund);
            call("meta.direct()  — @Timed(\"직접\")", s::direct);
        } catch (Exception e) {
            failed(e);
        }
    }

    static String mapping(Annotation a) {
        if (a == null) {
            return "null";
        }
        if (a instanceof RequestMapping r) {
            return "@RequestMapping(method=" + Arrays.toString(r.method()) + ", value=" + Arrays.toString(r.value())
                    + ", path=" + Arrays.toString(r.path()) + ")";
        }
        if (a instanceof GetMapping g) {
            return "@GetMapping(value=" + Arrays.toString(g.value()) + ", path=" + Arrays.toString(g.path()) + ")";
        }
        return a.toString();
    }
}
