package com.example.demo.notes.tspeed;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.engine.support.descriptor.ClassSource;
import org.junit.platform.launcher.Launcher;
import org.junit.platform.launcher.LauncherDiscoveryRequest;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestIdentifier;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;

/**
 * 시나리오 하나 = 테스트 패키지 하나. JUnit Platform 런처로 그 패키지의 테스트 클래스를
 * 이 JVM 안에서 돌린다. Gradle 의 test 태스크가 기본으로 하는 일(JVM 하나에서 클래스를 차례로)과 같다.
 * 클래스마다 "컨텍스트 새로 뜸? · 걸린 시간"을 한 줄씩 찍고 끝에 합계를 찍는다.
 *
 *   ./gradlew -q tspeedLab -Pscenario=same
 */
public class TspeedLab {

    record Scenario(String pkg, String title, Map<String, String> props) {}

    static final String BASE = "com.example.demo.notes.tspeed.app.";

    static final Map<String, Scenario> SCENARIOS = new LinkedHashMap<>();

    static {
        add("same", "s1same", "2-1 같은 설정의 @SpringBootTest 10개");
        add("diff", "s1diff", "2-2 설정이 조금씩 다른 10개");
        add("mock", "s2mock", "3-1 클래스마다 다른 @MockitoBean");
        add("mockbase", "s2base", "3-2 목을 공통 부모로 모으면");
        add("dirty", "s3dirty", "4-1 @DirtiesContext 하나");
        add("dirtymethod", "s3method", "4-2 classMode = AFTER_EACH_TEST_METHOD");
        add("maxsize", "s3max", "4-3 캐시 최대 크기 2", "spring.test.context.cache.maxSize", "2");
        add("slice", "s4slice", "5 같은 컨트롤러 · 리포지토리를 세 꼴로");
        add("flush", "s5flush", "6-1 롤백되는 테스트와 제약 위반");
        add("lazy", "s5lazy", "6-2 테스트 트랜잭션과 지연 로딩");
        add("http", "s5http", "6-3 RANDOM_PORT + @Transactional", "tspeed.probe", "true");
        add("order", "s6order", "7 클래스 순서", "tspeed.probe", "true");
        add("fixtx", "s6fixtx", "7 뒷정리 — @Transactional 은 둔 채 @AfterEach", "tspeed.probe", "true");
        add("fix", "s6fixed", "7 뒷정리 — @Transactional 을 빼고 @AfterEach", "tspeed.probe", "true");
    }

    static void add(String name, String pkg, String title, String... kv) {
        Map<String, String> props = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            props.put(kv[i], kv[i + 1]);
        }
        SCENARIOS.put(name, new Scenario(pkg, title, props));
    }

    public static void main(String[] args) {
        String name = "same";
        String order = "name";
        String only = null;
        for (String a : args) {
            if (a.startsWith("--scenario=")) {
                name = a.substring("--scenario=".length());
            } else if (a.startsWith("--order=")) {
                order = a.substring("--order=".length());
            } else if (a.equals("--cachelog")) {
                System.setProperty("tspeed.cacheLog", "DEBUG"); // 통계 줄
            } else if (a.equals("--cachelog=trace")) {
                System.setProperty("tspeed.cacheLog", "TRACE"); // 캐시 키(MergedContextConfiguration)까지
            } else if (a.startsWith("--only=")) {
                only = a.substring("--only=".length()); // 이름에 이 글자가 든 클래스만(IDE 에서 하나만 돌릴 때)
            } else if (a.startsWith("--prop=")) {
                String kv = a.substring("--prop=".length()); // 시스템 속성 하나: --prop=k=v
                int eq = kv.indexOf('=');
                System.setProperty(kv.substring(0, eq), kv.substring(eq + 1));
            } else if (a.startsWith("--maxSize=")) {
                System.setProperty("spring.test.context.cache.maxSize", a.substring(10));
            }
        }
        Scenario s = SCENARIOS.get(name);
        if (s == null) {
            System.out.println("시나리오가 없다: " + name + " (있는 것: " + SCENARIOS.keySet() + ")");
            System.exit(2);
        }
        s.props().forEach((k, v) -> {
            if (System.getProperty(k) == null) {
                System.setProperty(k, v);
            }
        });

        LauncherDiscoveryRequestBuilder req =
                LauncherDiscoveryRequestBuilder.request().selectors(DiscoverySelectors.selectPackage(BASE + s.pkg()));
        if (only != null) {
            req.filters(org.junit.platform.engine.discovery.ClassNameFilter.includeClassNamePatterns(
                    ".*" + java.util.regex.Pattern.quote(only) + ".*"));
        }
        String orderLabel;
        if (order.equals("reverse")) {
            req.configurationParameter("junit.jupiter.testclass.order.default", ReverseClassOrder.class.getName());
            orderLabel = "클래스 이름 역순";
        } else if (order.startsWith("random")) {
            req.configurationParameter(
                    "junit.jupiter.testclass.order.default", "org.junit.jupiter.api.ClassOrderer$Random");
            String seed = order.contains(":") ? order.substring(order.indexOf(':') + 1) : "1";
            req.configurationParameter("junit.jupiter.execution.order.random.seed", seed);
            orderLabel = "무작위(seed " + seed + ")";
        } else {
            req.configurationParameter(
                    "junit.jupiter.testclass.order.default", "org.junit.jupiter.api.ClassOrderer$ClassName");
            orderLabel = "클래스 이름순";
        }
        LauncherDiscoveryRequest request = req.build();

        System.out.println("## " + name + " — " + s.title());
        System.out.println((only == null ? "" : "고른 클래스: *" + only + "* · ") + "순서: " + orderLabel + " · 캐시 최대 크기: "
                + System.getProperty("spring.test.context.cache.maxSize", "32(기본)"));
        System.out.println();
        System.out.println(row("테스트 클래스", "컨텍스트", "빈", "뜨는 데", "클래스", "통과"));

        Printer printer = new Printer();
        Launcher launcher = LauncherFactory.create();
        long t0 = System.nanoTime();
        launcher.execute(request, printer);
        long totalMs = (System.nanoTime() - t0) / 1_000_000;

        List<ContextCounter.Info> all = ContextCounter.all();
        long loadSum = all.stream().mapToLong(i -> Math.max(0, i.loadMs)).sum();
        System.out.println();
        System.out.printf(
                "합계: 클래스 %d개 · 테스트 %d개(통과 %d) · 컨텍스트 새로 뜸 %d번" + " · 닫힘 %d번%n",
                printer.classes, printer.tests, printer.passed, all.size(), ContextCounter.closes());
        System.out.printf("전체 %d ms · 그중 컨텍스트 뜨는 데 %d ms%n", totalMs, loadSum);
        System.out.println("Spring 캐시 통계: " + cacheStats());
        System.out.println(openResources());
        System.gc();
        Runtime rt = Runtime.getRuntime();
        System.out.printf("힙 사용(끝난 뒤 GC 한 번): %d MB%n", (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024));
        System.exit(0); // 열린 컨텍스트(RANDOM_PORT 의 Tomcat 등)를 기다리지 않고 끝낸다
    }

    /** 한 줄: 클래스 20칸 · 컨텍스트 12칸 · 빈 5칸 · 뜨는 데 8칸 · 클래스 9칸 · 통과(한글은 2칸으로 센다) */
    static String row(String cls, String ctx, String beans, String load, String ms, String pass) {
        return left(cls, 20) + left(ctx, 12) + right(beans, 5) + right(load, 9) + right(ms, 9) + "  " + pass;
    }

    static int width(String s) {
        int w = 0;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            w += (ch >= 0xAC00 && ch <= 0xD7A3) ? 2 : 1;
        }
        return w;
    }

    static String left(String s, int n) {
        return s + " ".repeat(Math.max(1, n - width(s)));
    }

    static String right(String s, int n) {
        return " ".repeat(Math.max(1, n - width(s))) + s;
    }

    /**
     * 끝난 시점에 아직 열려 있는(캐시에 남은) 컨텍스트가 쥐고 있는 것.
     * DB 연결은 HikariCP 풀의 연결 수(minimumIdle 기본 10 까지 뒤에서 채운다 — 1초 기다린 뒤 센다).
     */
    static String openResources() {
        try {
            Thread.sleep(1000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        int open = 0;
        int conns = 0;
        for (ContextCounter.Info i : ContextCounter.all()) {
            if (i.closed || !i.ctx.isActive()) {
                continue;
            }
            open++;
            for (com.zaxxer.hikari.HikariDataSource ds : i.ctx.getBeansOfType(com.zaxxer.hikari.HikariDataSource.class)
                    .values()) {
                if (ds.getHikariPoolMXBean() != null) {
                    conns += ds.getHikariPoolMXBean().getTotalConnections();
                }
            }
        }
        return "열려 있는 컨텍스트 " + open + "개 · 그 DB 연결 합계 " + conns + "개 · JVM 스레드 "
                + java.lang.management.ManagementFactory.getThreadMXBean().getThreadCount() + "개";
    }

    /** Spring 이 스스로 세는 값. DefaultCacheAwareContextLoaderDelegate.defaultContextCache(소스) */
    static String cacheStats() {
        try {
            Class<?> c = Class.forName("org.springframework.test.context.cache.DefaultCacheAwareContextLoaderDelegate");
            Field f = c.getDeclaredField("defaultContextCache");
            f.setAccessible(true);
            Object cache = f.get(null);
            Class<?> cc = cache.getClass();
            return "size=" + cc.getMethod("size").invoke(cache)
                    + " · maxSize=" + cc.getMethod("getMaxSize").invoke(cache)
                    + " · hit=" + cc.getMethod("getHitCount").invoke(cache)
                    + " · miss=" + cc.getMethod("getMissCount").invoke(cache);
        } catch (ReflectiveOperationException e) {
            return "(읽지 못함: " + e + ")";
        }
    }

    static final class Printer implements TestExecutionListener {
        int classes;
        int tests;
        int passed;
        private final Map<String, long[]> classStart = new LinkedHashMap<>();
        private final Map<String, int[]> classCounts = new LinkedHashMap<>();
        private final Map<String, List<String>> failures = new LinkedHashMap<>();

        @Override
        public void executionStarted(TestIdentifier id) {
            className(id).ifPresent(cn -> {
                if (isClass(id)) {
                    Report.startClass(cn);
                    classStart.put(cn, new long[] {System.nanoTime(), ContextCounter.loads(), ContextCounter.closes()});
                    classCounts.put(cn, new int[2]);
                }
            });
        }

        @Override
        public void executionFinished(TestIdentifier id, TestExecutionResult result) {
            Optional<String> cn = className(id);
            if (cn.isEmpty()) {
                return;
            }
            if (id.isTest()) {
                tests++;
                int[] c = classCounts.computeIfAbsent(cn.get(), k -> new int[2]);
                c[1]++;
                if (result.getStatus() == TestExecutionResult.Status.SUCCESSFUL) {
                    passed++;
                    c[0]++;
                } else {
                    failures.computeIfAbsent(cn.get(), k -> new ArrayList<>())
                            .add(id.getDisplayName().replace("()", "") + " — " + summary(result));
                }
            } else if (isClass(id)) {
                classes++;
                printClass(cn.get(), result);
            }
        }

        private void printClass(String cn, TestExecutionResult result) {
            long[] st = classStart.get(cn);
            long ms = (System.nanoTime() - st[0]) / 1_000_000;
            List<ContextCounter.Info> fresh = ContextCounter.since((int) st[1]);
            List<Integer> used = Report.usedBy(cn);
            String ctx;
            String beans = "";
            String load = "";
            if (!fresh.isEmpty()) {
                StringBuilder sb = new StringBuilder();
                for (ContextCounter.Info i : fresh) {
                    sb.append('#').append(i.id).append(' ');
                }
                ctx = sb.toString() + "새로";
                ContextCounter.Info first = fresh.get(0);
                beans = first.beans < 0 ? "?" : String.valueOf(first.beans);
                long sum = fresh.stream().mapToLong(i -> Math.max(0, i.loadMs)).sum();
                load = sum + "ms";
            } else if (!used.isEmpty()) {
                ctx = "#" + used.get(0) + " 재사용";
            } else {
                ctx = "-";
            }
            int[] c = classCounts.getOrDefault(cn, new int[2]);
            String simple = cn.substring(cn.lastIndexOf('.') + 1);
            System.out.println(row(simple, ctx, beans, load, ms + "ms", c[0] + "/" + c[1]));
            int closedNow = ContextCounter.closes() - (int) st[2];
            if (closedNow > 0) {
                List<String> ids = new ArrayList<>();
                for (ContextCounter.Info i : ContextCounter.all()) {
                    if (i.closed && !reported.contains(i.id)) {
                        ids.add("#" + i.id);
                        reported.add(i.id);
                    }
                }
                System.out.println("   · 닫힌 컨텍스트: " + String.join(" ", ids));
            }
            if (used.size() > 1) {
                StringBuilder sb = new StringBuilder("   · 테스트가 받은 컨텍스트: ");
                for (int id : used) {
                    sb.append('#').append(id).append(' ');
                }
                System.out.println(sb.toString().stripTrailing());
            }
            for (String n : Report.notesOf(cn)) {
                System.out.println("   · " + n.replace("com.example.demo.notes.tspeed.app.", ""));
            }
            for (String f : failures.getOrDefault(cn, List.of())) {
                System.out.println("   ✗ " + f);
            }
            if (result.getStatus() != TestExecutionResult.Status.SUCCESSFUL) {
                System.out.println("   ✗ (클래스) " + summary(result));
            }
        }

        private final java.util.Set<Integer> reported = new java.util.HashSet<>();

        /** 예외 이름, 줄을 바꿔 "← 맨 안쪽 원인: 메시지" 앞부분(78칸 안). */
        static String summary(TestExecutionResult r) {
            Throwable t = r.getThrowable().orElse(null);
            if (t == null) {
                return r.getStatus().toString();
            }
            Throwable root = t;
            while (root.getCause() != null && root.getCause() != root) {
                root = root.getCause();
            }
            String head = t.getClass().getSimpleName();
            String msg = String.valueOf(root.getMessage())
                    .replaceAll("\\s+", " ")
                    .replace("com.example.demo.notes.tspeed.app.", "")
                    .strip();
            if (root != t) {
                msg = "← " + root.getClass().getSimpleName() + ": " + msg;
            }
            int max = 78 - 7;
            if (width(msg) > max) {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < msg.length() && width(sb.toString()) < max - 1; i++) {
                    sb.append(msg.charAt(i));
                }
                msg = sb + "…";
            }
            return head + "\n       " + msg;
        }

        static boolean isClass(TestIdentifier id) {
            return id.getSource().filter(ClassSource.class::isInstance).isPresent();
        }

        static Optional<String> className(TestIdentifier id) {
            return id.getSource().map(src -> {
                if (src instanceof ClassSource cs) {
                    return cs.getClassName();
                }
                if (src instanceof org.junit.platform.engine.support.descriptor.MethodSource ms) {
                    return ms.getClassName();
                }
                return null;
            });
        }
    }
}
