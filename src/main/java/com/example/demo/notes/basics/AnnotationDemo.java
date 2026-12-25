package com.example.demo.notes.basics;

import static java.lang.annotation.ElementType.METHOD;
import static java.lang.annotation.ElementType.TYPE;
import static java.lang.annotation.ElementType.TYPE_USE;
import static java.lang.annotation.RetentionPolicy.CLASS;
import static java.lang.annotation.RetentionPolicy.RUNTIME;
import static java.lang.annotation.RetentionPolicy.SOURCE;

import java.io.IOException;
import java.lang.annotation.Annotation;
import java.lang.annotation.Inherited;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.StringJoiner;
import java.util.stream.Stream;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;

/**
 * 기초 12 — 어노테이션. 절마다 하나씩 있다. 서버도 Docker도 필요 없다.
 *
 *   ./gradlew -q runMain -Pmain=com.example.demo.notes.basics.AnnotationDemo -Pargs=1
 *
 * 1: 붙이기만 한 어노테이션 vs 읽는 쪽을 둔 호출, 컴파일러가 읽는 @Override
 * 2: 요소 규칙 — 안 되는 선언을 javac로 컴파일해 본다, value · 배열 축약
 * 3: 보존 정책 SOURCE · CLASS · RUNTIME · (안 쓰면?) — 실행 중에 무엇이 보이나
 * 4: @Target — 붙일 수 없는 자리에 붙이면, @Target을 안 쓰면, (3) TYPE_USE 맛보기
 * 5: getAnnotation이 돌려주는 객체(동적 프록시), (2) · (3) equals · 캐시 · 배열 복사,
 *    (4) 직접 만드는 프록시
 * 6: @Inherited · @Repeatable, (4) 컨테이너 규칙, (5) 어노테이션 위의 어노테이션
 *
 * 1 · 2 · 4 · 6절의 컴파일 실험은 javac를 코드 안에서 불러(javax.tools.JavaCompiler)
 * 결과만 찍는다. 출력의 줄 번호는 조각 안에서 센 번호다.
 * 컴파일된 조각은 임시 폴더에 두었다가 끝나면 지운다.
 */
public class AnnotationDemo {

    public static void main(String[] args) throws Exception {
        String arg = args.length > 0 ? args[0] : "";
        switch (arg) {
            case "1" -> section1();
            case "2" -> section2();
            case "3" -> section3();
            case "4" -> section4();
            case "5" -> section5();
            case "6" -> section6();
            default -> System.out.println("인자: 1 ~ 6 (문서의 절 번호)");
        }
    }

    // ───────────────────────── 1절 ─────────────────────────

    @Retention(RUNTIME)
    @Target(METHOD)
    @interface Audit {
        String value();
    }

    static class OrderService {
        @Audit("주문")
        public void place() {
            System.out.println("    place() 본문");
        }

        public void cancel() {
            System.out.println("    cancel() 본문");
        }
    }

    /** 읽는 쪽: 메서드에 @Audit이 있으면 앞뒤에 한 줄씩 찍고 부른다. */
    static void callWithReader(Object target, String name) throws Exception {
        Method m = target.getClass().getMethod(name);
        Audit audit = m.getAnnotation(Audit.class);
        if (audit != null) {
            System.out.println("    [감사] " + audit.value() + " 시작");
        }
        m.invoke(target);
        if (audit != null) {
            System.out.println("    [감사] " + audit.value() + " 끝");
        }
    }

    static void section1() throws Exception {
        OrderService service = new OrderService();

        System.out.println("## (1) 그냥 부른다");
        System.out.println("  service.place()");
        service.place();
        System.out.println("  service.cancel()");
        service.cancel();

        System.out.println();
        System.out.println("## (2) 읽는 쪽(callWithReader)을 거쳐 부른다");
        System.out.println("  callWithReader(service, \"place\")");
        callWithReader(service, "place");
        System.out.println("  callWithReader(service, \"cancel\")");
        callWithReader(service, "cancel");

        System.out.println();
        System.out.println("## (3) 컴파일러가 읽는 어노테이션 — @Override");
        compile("P", """
                class P {
                    @Override
                    public String tostring() { return "P"; }
                }
                """);
    }

    // ───────────────────────── 2절 ─────────────────────────

    @Retention(RUNTIME)
    @interface Log {
        String value() default "";
        int level() default 1;
        String[] tags() default {};
    }

    static class LogUse {
        @Log("order")
        public void a() {}

        @Log(value = "order", level = 2)
        public void b() {}

        @Log(tags = "pay")
        public void c() {}

        @Log
        public void d() {}
    }

    static void section2() throws Exception {
        System.out.println("## (1) 요소 선언 — 컴파일되나");
        compile("A", """
                @interface A {
                    Integer level();
                }
                """);
        compile("B", """
                import java.util.List;
                @interface B {
                    List<String> tags();
                }
                """);
        compile("C", """
                @interface C {
                    int[][] grid();
                }
                """);
        compile("D", """
                @interface D {
                    String name() default null;
                }
                """);
        compile("E", """
                @interface E {
                    String[] tags() default {};
                    Class<?> type() default Object.class;
                }
                """);

        System.out.println();
        System.out.println("## (2) 쓰는 쪽 — 이름을 빼도 되나");
        compile("F", """
                @interface F {
                    String value();
                    int level() default 1;
                }
                @F("x") class F1 {}
                @F(value = "x", level = 2) class F2 {}
                @F("x", level = 2) class F3 {}
                """);
        compile("G", """
                @interface G {
                    String name();
                    int level();
                }
                @G(name = "x") class G1 {}
                """);

        System.out.println();
        System.out.println("## (3) 실행 중에 읽은 값 — 안 쓴 요소는?");
        for (String name : List.of("a", "b", "c", "d")) {
            Log log = LogUse.class.getMethod(name).getAnnotation(Log.class);
            System.out.println("  " + name + "(): value=\"" + log.value() + "\" level="
                    + log.level() + " tags=" + Arrays.toString(log.tags()));
        }
    }

    // ───────────────────────── 3절 ─────────────────────────

    @Retention(SOURCE)
    @interface InSource {}

    @Retention(CLASS)
    @interface InClass {}

    @Retention(RUNTIME)
    @interface InRuntime {}

    @interface NoRetention {} // @Retention을 안 썼다

    @InSource
    @InClass
    @InRuntime
    @NoRetention
    static class Shop {}

    static void section3() {
        System.out.println("## Shop.class.getAnnotation(…)" + SHORT_NOTE);
        List<Class<? extends Annotation>> types =
                List.of(InSource.class, InClass.class, InRuntime.class, NoRetention.class);
        for (Class<? extends Annotation> t : types) {
            System.out.printf("  %-12s → %s%n", t.getSimpleName(),
                    shortName(Shop.class.getAnnotation(t)));
        }
        System.out.println("  getAnnotations().length → " + Shop.class.getAnnotations().length);
    }

    // ───────────────────────── 4절 ─────────────────────────

    static void section4() throws Exception {
        System.out.println("## (1) @Target(METHOD)인 어노테이션을 다른 자리에");
        compile("M", """
                import java.lang.annotation.*;
                @Target(ElementType.METHOD)
                @interface OnMethod {}

                @OnMethod
                class M {
                    @OnMethod String name;
                    @OnMethod void run() {}
                }
                """);

        System.out.println();
        System.out.println("## (2) @Target을 안 쓴 어노테이션은 어디에 붙나");
        compile("N", """
                import java.util.List;
                @interface Any {}

                @Any
                class N {
                    @Any String name;
                    @Any N(@Any int n) {}
                    @Any void run() { @Any int local = 0; }
                }
                """);
        compile("Q", """
                @interface Any {}
                class Q<@Any T> {}
                """);
        compile("O", """
                import java.util.List;
                @interface Any {}

                class O {
                    List<@Any String> names;
                }
                """);

        System.out.println();
        System.out.println("## (3) TYPE_USE 전용 어노테이션은 어디서 읽나");
        Field f = Member.class.getDeclaredField("name");
        show("f.getAnnotation(Elem.class)", f.getAnnotation(Elem.class));
        show("f.getAnnotatedType().getAnnotation(Elem.class)",
                f.getAnnotatedType().getAnnotation(Elem.class));
    }

    @Retention(RUNTIME)
    @Target(TYPE_USE)
    @interface Elem {}

    static class Member {
        @Elem String name; // 필드 선언처럼 보이지만, 붙은 곳은 String이라는 타입이다
    }

    // ───────────────────────── 5절 ─────────────────────────

    @Retention(RUNTIME)
    public @interface Label {
        String value();
        String[] tags() default {};
    }

    @Label(value = "a", tags = "x")
    static class P1 {}

    @Label(value = "a", tags = "x")
    static class P2 {}

    @Label("b")
    static class P3 {}

    public interface Greeter {
        String hello(String name);

        String helloAll(String... names);
    }

    static class RealGreeter implements Greeter {
        @Override
        public String hello(String name) {
            return "안녕, " + name;
        }

        @Override
        public String helloAll(String... names) {
            StringJoiner sj = new StringJoiner(" / ");
            for (String n : names) {
                sj.add(this.hello(n)); // 안에서 자기 메서드를 부른다
            }
            return sj.toString();
        }
    }

    static void section5() throws Exception {
        Label a = P1.class.getAnnotation(Label.class);
        Label b = P2.class.getAnnotation(Label.class);
        Label c = P3.class.getAnnotation(Label.class);

        System.out.println("## (1) getAnnotation이 돌려준 객체");
        showRaw("a.getClass().getName()", a.getClass().getName());
        showRaw("Proxy.isProxyClass(a.getClass())", Proxy.isProxyClass(a.getClass()));
        showRaw("a.getClass().getInterfaces()", Arrays.toString(a.getClass().getInterfaces()));
        showRaw("a.annotationType()", a.annotationType());
        showRaw("a.toString()", a);
        showRaw("c.toString()", c);

        showRaw("Proxy.getInvocationHandler(a).getClass().getName()",
                Proxy.getInvocationHandler(a).getClass().getName());

        System.out.println();
        System.out.println("## (2) 같은 값을 붙인 두 클래스(P1 · P2)");
        System.out.println("  a == b       → " + (a == b));
        System.out.println("  a.equals(b)  → " + a.equals(b));
        System.out.println("  a.equals(c)  → " + a.equals(c));
        System.out.println("  a.hashCode() == b.hashCode() → " + (a.hashCode() == b.hashCode()));
        System.out.println("  a == P1.class.getAnnotation(Label.class) (보장 아님) → "
                + (a == P1.class.getAnnotation(Label.class)));

        System.out.println();
        Method m1 = LogUse.class.getMethod("a");
        Method m2 = LogUse.class.getMethod("a");
        System.out.println("  같은 메서드를 getMethod로 두 번 꺼낸 m1 · m2");
        System.out.println("    m1 == m2 → " + (m1 == m2));
        System.out.println("    m1.getAnnotation(Log.class) == m2.getAnnotation(Log.class) → "
                + (m1.getAnnotation(Log.class) == m2.getAnnotation(Log.class)));

        System.out.println();
        System.out.println("## (3) 돌려받은 배열을 바꾸면");
        System.out.println("  a.tags() == a.tags() → " + (a.tags() == a.tags()));
        String[] tags = a.tags();
        tags[0] = "바꿈";
        System.out.println("  tags[0] = \"바꿈\" 뒤 a.tags() → " + Arrays.toString(a.tags()));

        System.out.println();
        System.out.println("## (4) 직접 만드는 프록시 — InvocationHandler");
        Greeter real = new RealGreeter();
        InvocationHandler handler = (proxy, method, methodArgs) -> {
            System.out.println("    → 가로챔: " + method.getName()
                    + Arrays.deepToString(methodArgs));
            Object result = method.invoke(real, methodArgs);
            System.out.println("    ← 돌려줌: " + result);
            return result;
        };
        Greeter proxy = (Greeter) Proxy.newProxyInstance(
                Greeter.class.getClassLoader(), new Class<?>[] {Greeter.class}, handler);

        showRaw("proxy.getClass().getName()", proxy.getClass().getName());
        showRaw("proxy instanceof RealGreeter", proxy instanceof RealGreeter);
        System.out.println("  proxy.hello(\"kim\")");
        proxy.hello("kim");
        System.out.println("  proxy.helloAll(\"kim\", \"lee\")");
        proxy.helloAll("kim", "lee");
    }

    // ───────────────────────── 6절 ─────────────────────────

    @Inherited
    @Retention(RUNTIME)
    @Target({TYPE, METHOD})
    @interface Audited {}

    @Retention(RUNTIME)
    @Target(TYPE)
    @interface Plain {} // @Inherited 없음

    @Audited
    @Plain
    static class Base {
        @Audited
        public void save() {}

        @Audited
        public void load() {}
    }

    static class Child extends Base {
        @Override
        public void save() {} // 재정의했다. load()는 재정의하지 않았다
    }

    @Audited
    interface Marker {
        @Audited
        void run();
    }

    static class Impl implements Marker {
        @Override
        public void run() {}
    }

    @Retention(RUNTIME)
    @Target(METHOD)
    @Repeatable(Schedules.class)
    @interface Schedule {
        String at();
    }

    @Retention(RUNTIME)
    @Target(METHOD)
    @interface Schedules {
        Schedule[] value();
    }

    static class Job {
        @Schedule(at = "09:00")
        @Schedule(at = "18:00")
        public void twice() {}

        @Schedule(at = "12:00")
        public void once() {}
    }

    static void section6() throws Exception {
        // 메서드 안의 클래스(로컬 클래스)로 둔다. 바깥에 두면 이 레포 앱의
        // 컴포넌트 스캔이 PayService를 빈으로 등록해 버린다.
        @Service
        class PayService {}

        System.out.println("## (1) @Inherited — 클래스" + SHORT_NOTE);
        show("Child.class.getAnnotation(Audited.class)", Child.class.getAnnotation(Audited.class));
        show("Child.class.getDeclaredAnnotation(Audited.class)",
                Child.class.getDeclaredAnnotation(Audited.class));
        show("Child.class.getAnnotation(Plain.class)", Child.class.getAnnotation(Plain.class));
        show("Impl.class.getAnnotation(Audited.class)", Impl.class.getAnnotation(Audited.class));

        System.out.println();
        System.out.println("## (2) @Inherited — 메서드");
        Method childSave = Child.class.getMethod("save");
        Method childLoad = Child.class.getMethod("load");
        Method implRun = Impl.class.getMethod("run");
        show("Child의 save() (재정의함)", childSave.getAnnotation(Audited.class));
        show("Child의 load() (재정의 안 함)", childLoad.getAnnotation(Audited.class));
        System.out.println("    (getMethod(\"load\")가 준 메서드를 선언한 클래스: "
                + childLoad.getDeclaringClass().getSimpleName() + ")");
        show("Impl의 run() (인터페이스 메서드에 붙임)", implRun.getAnnotation(Audited.class));

        System.out.println();
        System.out.println("## (3) @Repeatable");
        for (String name : List.of("twice", "once")) {
            Method m = Job.class.getMethod(name);
            show(name + "(): getAnnotation(Schedule.class)", m.getAnnotation(Schedule.class));
            show(name + "(): getAnnotation(Schedules.class)", m.getAnnotation(Schedules.class));
            show(name + "(): getAnnotationsByType(Schedule.class)",
                    m.getAnnotationsByType(Schedule.class).length + "개");
        }

        System.out.println();
        System.out.println("## (4) 컨테이너의 @Target · @Retention을 다르게 하면");
        compile("J", """
                import java.lang.annotation.*;
                @Target(ElementType.METHOD)
                @Repeatable(Js.class)
                @interface J {}

                @Target({ElementType.METHOD, ElementType.TYPE})
                @interface Js { J[] value(); }
                """);
        compile("K", """
                import java.lang.annotation.*;
                @Target({ElementType.METHOD, ElementType.TYPE})
                @Repeatable(Ks.class)
                @interface K {}

                @Target(ElementType.METHOD)
                @interface Ks { K[] value(); }
                """);
        compile("L", """
                import java.lang.annotation.*;
                @Retention(RetentionPolicy.RUNTIME)
                @Repeatable(Ls.class)
                @interface L {}

                @Retention(RetentionPolicy.CLASS)
                @interface Ls { L[] value(); }
                """);

        System.out.println();
        System.out.println("## (5) 어노테이션 위의 어노테이션 — @Service 정의에는 @Component가 있다");
        show("Service.class.getAnnotation(Component.class)",
                Service.class.getAnnotation(Component.class));
        show("PayService.class.getAnnotation(Service.class)",
                PayService.class.getAnnotation(Service.class));
        show("PayService.class.getAnnotation(Component.class)",
                PayService.class.getAnnotation(Component.class));
    }

    // ───────────────────────── 도우미 ─────────────────────────

    static final String PREFIX = "com.example.demo.notes.basics.AnnotationDemo.";
    static final String SHORT_NOTE = "\n  (이름 앞의 " + PREFIX + " 는 줄여 찍는다)";

    /** 출력이 80칸을 넘지 않게 어노테이션 이름 앞의 패키지 · 바깥 클래스를 뗀다. */
    static String shortName(Object o) {
        return String.valueOf(o).replace(PREFIX, "");
    }

    /** show와 같고 이름을 줄이지 않는다. */
    static void showRaw(String label, Object value) {
        System.out.println("  " + label);
        System.out.println("  → " + value);
    }

    /** 무엇을 물었는지 한 줄, 답을 다음 줄에 찍는다. */
    static void show(String label, Object value) {
        System.out.println("  " + label);
        System.out.println("  → " + shortName(value));
    }

    /** 조각 하나를 javac로 컴파일하고, 성공 · 실패와 오류 메시지를 찍는다. */
    static void compile(String name, String source) {
        JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
        JavaFileObject file = new SimpleJavaFileObject(
                URI.create("string:///" + name + ".java"), JavaFileObject.Kind.SOURCE) {
            @Override
            public CharSequence getCharContent(boolean ignore) {
                return source;
            }
        };
        Path out = null;
        try {
            out = Files.createTempDirectory("annot12");
            DiagnosticCollector<JavaFileObject> diags = new DiagnosticCollector<>();
            boolean ok = javac.getTask(null, null, diags,
                    List.of("-proc:none", "-d", out.toString()),
                    null, List.of(file)).call();
            System.out.println("  [" + name + "] " + (ok ? "컴파일 성공" : "컴파일 실패"));
            for (Diagnostic<? extends JavaFileObject> d : diags.getDiagnostics()) {
                if (d.getKind() == Diagnostic.Kind.ERROR) {
                    System.out.println("      " + d.getLineNumber() + "번 줄: "
                            + d.getMessage(Locale.ENGLISH));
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
}
