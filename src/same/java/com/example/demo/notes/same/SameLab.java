package com.example.demo.notes.same;

import com.example.demo.notes.same.contract.Both;
import com.example.demo.notes.same.contract.EqOnly;
import com.example.demo.notes.same.contract.Mutable;
import com.example.demo.notes.same.contract.NoEq;
import com.example.demo.notes.same.contract.ValueDto;
import com.example.demo.notes.same.family.ColorPoint;
import com.example.demo.notes.same.family.HandPoint;
import com.example.demo.notes.same.family.NoEqChild;
import com.example.demo.notes.same.family.OrderDto;
import com.example.demo.notes.same.family.OrderDtoCall;
import com.example.demo.notes.same.family.Point;
import com.example.demo.notes.same.gen.Plain;
import com.example.demo.notes.same.pick.ExcludeStyle;
import com.example.demo.notes.same.pick.IncludeStyle;
import com.example.demo.notes.same.pick.NoneIncluded;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.spi.ToolProvider;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import org.hibernate.Hibernate;
import org.hibernate.proxy.HibernateProxy;
import org.junit.jupiter.api.Assertions;
import org.opentest4j.AssertionFailedError;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * docs/notes/same-object 의 실험. 서버는 띄우지 않는다. JPA 장면만 H2 메모리 DB + 웹 없는 작은 Boot 컨텍스트.
 *
 *   contract  equals · hashCode 약속을 어기면 — List · HashSet · HashMap · distinct · assertEquals (1절)
 *   lombok    Lombok 이 심은 코드 — delombok · javap · 보존 정책 · 실행 클래스패스       (2 · 3 · 7절)
 *   warn      javac 를 따로 불러 Lombok 경고 · lombok.config 를 본다                     (2 · 3 · 7절)
 *   parent    부모와 자식 — callSuper · canEqual                                       (3절)
 *   include   비교할 필드 고르기 — @Exclude 와 onlyExplicitlyIncluded                   (4절)
 *   loop      양방향 연관 — hashCode · toString 이 끝없이 도나 (List · Set)             (5-1)
 *   proxy     프록시가 equals 에 오면                                                  (5-2)
 *   newid     id 가 null 인 새 엔티티 · HashSet 에 넣고 persist                         (5-3 · 5-4)
 *   fix       세 가지 쓰는 법을 ① ~ ④ 에 대 본다                                        (6절)
 *   data      엔티티에 @Data — 생성된 메서드 · 기본 생성자가 없으면                       (7절)
 */
public final class SameLab {

    static final String PKG = "com.example.demo.notes.same.";

    public static void main(String[] args) throws Exception {
        String scenario = Arrays.stream(args)
                .filter(a -> a.startsWith("--same.scenario="))
                .map(a -> a.substring("--same.scenario=".length()))
                .findFirst()
                .orElse("contract");
        switch (scenario) {
            case "contract" -> contract();
            case "lombok" -> lombok();
            case "warn" -> warn();
            case "parent" -> parent();
            case "include" -> include();
            case "loop" -> JpaScenes.loop(args);
            case "proxy" -> JpaScenes.proxy(args);
            case "newid" -> JpaScenes.newid(args);
            case "fix" -> JpaScenes.fix(args);
            case "data" -> JpaScenes.data(args);
            default -> throw new IllegalArgumentException("모르는 시나리오: " + scenario);
        }
    }

    // ------------------------------------------------------------------ 1절

    static void contract() {
        h("(1) equals 만 재정의 — EqOnly(\"kim\") 두 개");
        four(new EqOnly("kim"), new EqOnly("kim"));
        h("(2) 둘 다 안 씀 — NoEq(\"kim\") 두 개 (toString 만 Lombok)");
        four(new NoEq("kim"), new NoEq("kim"));
        h("(3) 둘 다 Lombok — Both(\"kim\") 두 개");
        four(new Both("kim"), new Both("kim"));

        h("(4) HashSet 에 넣은 뒤 비교 필드를 바꾸면 — Mutable (Lombok)");
        Mutable m = new Mutable("kim");
        Set<Mutable> set = new HashSet<>();
        set.add(m);
        p("  set.add(m)  name=kim  hashCode=" + m.hashCode() + "  칸(16칸)=" + bucket(m.hashCode()));
        m.setName("lee");
        p("  m.setName(\"lee\")      hashCode=" + m.hashCode() + "  칸(16칸)=" + bucket(m.hashCode()));
        p("  set.contains(m)          → " + set.contains(m));
        p("  set.remove(m)            → " + set.remove(m));
        p("  set.size()               → " + set.size());
        p("  반복으로 찾기(x == m)    → " + set.stream().anyMatch(x -> x == m));
        p("  set.add(m) 한 번 더      → " + set.add(m) + " · size " + set.size());
        h("(5) @Value — ValueDto(1, \"kim\") 두 개");
        four(new ValueDto(1L, "kim"), new ValueDto(1L, "kim"));
    }

    static void four(Object a, Object b) {
        p("  a.equals(b)              → " + a.equals(b));
        p("  a.hashCode() == b.hash…  → " + (a.hashCode() == b.hashCode()));
        p("  List.contains(b)         → " + new ArrayList<>(List.of(a)).contains(b));
        Set<Object> s = new HashSet<>();
        s.add(a);
        p("  HashSet.contains(b)      → " + s.contains(b));
        s.add(b);
        p("  HashSet 에 a, b 를 넣으면 → size " + s.size());
        Map<Object, String> map = new HashMap<>();
        map.put(a, "주문 1");
        p("  HashMap.get(b)           → " + map.get(b));
        p("  stream().distinct()      → " + Stream.of(a, b).distinct().count() + "개");
        p("  groupingBy(x -> x)       → 묶음 "
                + Stream.of(a, b).collect(Collectors.groupingBy(x -> x)).size() + "개");
        try {
            Assertions.assertEquals(a, b);
            p("  assertEquals(a, b)       → 통과");
        } catch (AssertionFailedError e) {
            p("  assertEquals(a, b)       → 실패");
            p("    " + mask(e.getMessage()));
        }
    }

    // ------------------------------------------------------------------ 2절

    static void lombok() throws Exception {
        Path src = Path.of(System.getProperty("same.srcDir")).resolve("com/example/demo/notes/same");
        h("(1) delombok — gen/Plain.java (getter 없음 · name 다음 age 순서로 적음)");
        for (String line : delombok(src.resolve("gen/Plain.java"))) p("  " + line);

        h("(2) delombok — gen/WithGetter.java 에서 getName() · getAge() 를 부르는 줄만");
        for (String line : delombok(src.resolve("gen/WithGetter.java"))) {
            if (!line.contains("public") && (line.contains("getName()") || line.contains("getAge()"))) p("  " + line);
        }

        h("(3) delombok — gen/FinalOne.java (final 클래스) 의 메서드 선언만");
        for (String line : delombok(src.resolve("gen/FinalOne.java"))) {
            if (line.matches("\\s*(public|protected).*\\(.*\\{\\s*")) p("  " + line);
        }

        h("(4) delombok — gen/EqualsOnly.java (equals 를 손으로 씀) 의 메서드 선언만");
        for (String line : delombok(src.resolve("gen/EqualsOnly.java"))) {
            if (line.matches("\\s*(public|protected).*\\(.*\\{\\s*")) p("  " + line);
        }

        h("(5) 컴파일된 Plain.class — javap -p");
        String classes = Path.of(Plain.class
                        .getProtectionDomain()
                        .getCodeSource()
                        .getLocation()
                        .toURI())
                .toString();
        for (String line : tool("javap", "-p", "-cp", classes, PKG + "gen.Plain")) p("  " + line);
        List<String> v = tool("javap", "-v", "-p", "-cp", classes, PKG + "gen.Plain");
        p("  javap -v 에 EqualsAndHashCode 가 나오는 줄 → "
                + v.stream().filter(l -> l.contains("EqualsAndHashCode")).count() + "개");
        p("  메서드에 붙은 lombok.Generated (RuntimeInvisibleAnnotations) → "
                + v.stream().filter(l -> l.trim().equals("lombok.Generated")).count() + "개");

        h("(6) lombok.jar 안의 어노테이션 — 보존 정책(javap -v)");
        String jar = System.getProperty("same.lombokJar");
        for (String c : List.of(
                "lombok.EqualsAndHashCode",
                "lombok.Getter",
                "lombok.Data",
                "lombok.ToString",
                "lombok.NonNull",
                "lombok.Generated")) {
            String all = String.join("\n", tool("javap", "-v", "-cp", jar, c));
            Matcher mt = Pattern.compile("RetentionPolicy;\\.(\\w+)").matcher(all);
            p(String.format("  %-26s → %s", c, mt.find() ? mt.group(1) : "?"));
        }

        h("(7) 실행 클래스패스에 lombok 이 있나");
        long n = Arrays.stream(System.getProperty("java.class.path").split(java.io.File.pathSeparator))
                .filter(e -> e.contains("lombok"))
                .count();
        p("  java.class.path 에서 이름에 lombok 이 든 항목 → " + n + "개");
        try {
            Class.forName("lombok.EqualsAndHashCode");
            p("  Class.forName(\"lombok.EqualsAndHashCode\") → 찾음");
        } catch (ClassNotFoundException e) {
            p("  Class.forName(\"lombok.EqualsAndHashCode\") → ClassNotFoundException");
        }
        p("  new Plain(\"kim\", 1).equals(new Plain(\"kim\", 1)) → " + new Plain("kim", 1).equals(new Plain("kim", 1)));

        h("(8) delombok — family/OrderDtoCall.java (callSuper = true) 에서 super 를 부르는 줄");
        for (String line : delombok(src.resolve("family/OrderDtoCall.java"))) {
            if (line.contains("super.")) p("  " + line.trim());
        }
        h("(9) delombok — gen/FinalChild.java (final 이지만 Plain 을 상속) 의 메서드 선언만");
        for (String line : delombok(src.resolve("gen/FinalChild.java"))) {
            if (line.matches("\\s*(public|protected).*\\(.*\\{\\s*")) p("  " + line);
        }

        h("(10) @Value ValueDto — javap -p");
        for (String line : tool("javap", "-p", "-cp", classes, PKG + "contract.ValueDto")) p("  " + line);

        h("(11) @Builder 만 붙인 Built 의 생성자 — javap -p 에서 생성자 줄만");
        for (String line : tool("javap", "-p", "-cp", classes, PKG + "gen.Built")) {
            if (line.contains("gen.Built(")) p("  " + line.trim());
        }
    }

    /** java -jar lombok.jar delombok -p 파일 — 결과에서 package · import 줄은 뺀다. */
    static List<String> delombok(Path file) throws IOException, InterruptedException {
        String java = ProcessHandle.current().info().command().orElse("java");
        Process pr = new ProcessBuilder(
                        java, "-jar", System.getProperty("same.lombokJar"), "delombok", "-p", file.toString())
                .redirectErrorStream(true)
                .start();
        String out = new String(pr.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        pr.waitFor();
        List<String> lines = new ArrayList<>();
        for (String l : out.split("\n")) {
            if (l.startsWith("package ") || l.startsWith("import ") || l.startsWith("//")) continue;
            if (lines.isEmpty() && l.isBlank()) continue;
            lines.add(l.replace("\t", "    "));
        }
        return lines;
    }

    /** JDK 안의 도구(javap 등)를 같은 JVM 에서 부르고 출력 줄을 돌려준다. */
    static List<String> tool(String name, String... args) {
        ToolProvider t = ToolProvider.findFirst(name).orElseThrow();
        StringWriter out = new StringWriter();
        t.run(new PrintWriter(out), new PrintWriter(out), args);
        return List.of(out.toString().split("\n"));
    }

    // ------------------------------------------------------------------ warn (2 · 3 · 7절)

    static void warn() throws Exception {
        Path src = Path.of(System.getProperty("same.srcDir"));
        Path work = Path.of(System.getProperty("same.workDir"));
        String pkgDir = "com/example/demo/notes/same/";

        h("(0) 위로 올라가며 lombok.config 찾기 (src/same/java 의 패키지 폴더부터)");
        Path d = src.resolve(pkgDir).toAbsolutePath();
        int found = 0;
        for (Path q = d; q != null; q = q.getParent()) if (Files.exists(q.resolve("lombok.config"))) found++;
        p("  찾은 lombok.config → " + found + "개");

        h("(1) callSuper 를 안 적은 OrderDto (부모 BaseDto)");
        compile(src, List.of(pkgDir + "family/OrderDto.java"), work.resolve("out-1"));
        h("(2) equals 만 손으로 쓰고 @EqualsAndHashCode 를 붙인 EqualsOnly");
        compile(src, List.of(pkgDir + "gen/EqualsOnly.java"), work.resolve("out-2"));
        h("(3) 자식 클래스에 @Data — DataChild (부모 BaseDto)");
        compile(src, List.of(pkgDir + "family/DataChild.java"), work.resolve("out-3"));
        h("(3b) @Data 인데 equals 만 손으로 쓴 DataEqualsOnly");
        compile(src, List.of(pkgDir + "gen/DataEqualsOnly.java"), work.resolve("out-3b"));
        p("  delombok 의 메서드 선언: "
                + String.join(
                        " · ",
                        delombok(src.resolve(pkgDir + "gen/DataEqualsOnly.java")).stream()
                                .filter(l -> l.matches("\\s*(public|protected).*\\(.*\\{\\s*"))
                                .map(l -> l.trim().replaceAll("\\s*\\{$", ""))
                                .toList()));
        h("(4) 자식 클래스에 @EqualsAndHashCode(callSuper = true) — OrderDtoCall");
        compile(src, List.of(pkgDir + "family/OrderDtoCall.java"), work.resolve("out-4"));

        h("(5) lombok.config: lombok.equalsAndHashCode.callSuper = <값>  + OrderDto");
        for (String val : List.of("warn", "skip", "call")) {
            Path root = withConfig(
                    work.resolve("cfg-callsuper-" + val),
                    src,
                    pkgDir + "family/OrderDto.java",
                    "lombok.equalsAndHashCode.callSuper = " + val);
            Path out = work.resolve("out-5-" + val);
            List<String> diags = compileQuiet(root, List.of(pkgDir + "family/OrderDto.java"), out);
            p(String.format("  %-4s → 진단 %d건 · %s", val, diags.size(), superCall(out, PKG + "family.OrderDto")));
        }

        h("(6) lombok.config: lombok.data.flagUsage = error  + DataChild");
        Path c6 = withConfig(
                work.resolve("cfg-data"), src, pkgDir + "family/DataChild.java", "lombok.data.flagUsage = error");
        compile(c6, List.of(pkgDir + "family/DataChild.java"), work.resolve("out-6"));

        h("(7) @lombok.Generated 가 .class 에 남나 — lombok.addLombokGeneratedAnnotation");
        for (String val : List.of("(설정 없음)", "false", "true")) {
            Path root = val.startsWith("(")
                    ? withConfig(work.resolve("cfg-gen-none"), src, pkgDir + "gen/Plain.java")
                    : withConfig(
                            work.resolve("cfg-gen-" + val),
                            src,
                            pkgDir + "gen/Plain.java",
                            "lombok.addLombokGeneratedAnnotation = " + val);
            Path out = work.resolve("out-7-" + (val.startsWith("(") ? "none" : val));
            List<String> diags = compileQuiet(root, List.of(pkgDir + "gen/Plain.java"), out);
            long n = tool("javap", "-v", "-p", "-cp", out.toString(), PKG + "gen.Plain").stream()
                    .filter(l -> l.trim().equals("lombok.Generated"))
                    .count();
            p(String.format("  %-12s → 진단 %d건 · 메서드에 붙은 lombok.Generated %d개", val, diags.size(), n));
        }
    }

    /** root 아래에 파일을 복사하고 lombok.config(stopBubbling + lines)를 둔다. */
    static Path withConfig(Path root, Path src, String rel, String... lines) throws IOException {
        deleteTree(root);
        Path target = root.resolve(rel);
        Files.createDirectories(target.getParent());
        Files.copy(src.resolve(rel), target);
        List<String> cfg = new ArrayList<>();
        cfg.add("config.stopBubbling = true");
        cfg.addAll(List.of(lines));
        Files.write(root.resolve("lombok.config"), cfg);
        return root;
    }

    static void compile(Path root, List<String> rels, Path out) throws IOException {
        List<String> diags = compileQuiet(root, rels, out);
        if (diags.isEmpty()) p("  진단 0건 (경고 · 에러 없음)");
        for (String s : diags) p("  " + s);
    }

    /** javac 를 같은 JVM 에서 부른다. lombok jar 는 이 javac 의 클래스패스 · 프로세서 경로에만 준다. */
    static List<String> compileQuiet(Path root, List<String> rels, Path out) throws IOException {
        deleteTree(out);
        Files.createDirectories(out);
        JavaCompiler javac = javax.tools.ToolProvider.getSystemJavaCompiler();
        DiagnosticCollector<JavaFileObject> dc = new DiagnosticCollector<>();
        try (StandardJavaFileManager fm = javac.getStandardFileManager(dc, null, StandardCharsets.UTF_8)) {
            var units = fm.getJavaFileObjectsFromPaths(
                    rels.stream().map(root::resolve).toList());
            // 컴파일 클래스패스 = 실행 클래스패스 + lombok jar (Gradle 의 compileOnly 와 같은 모양)
            String cp = System.getProperty("java.class.path")
                    + java.io.File.pathSeparator
                    + System.getProperty("same.lombokJar");
            List<String> opts = List.of(
                    "-classpath",
                    cp,
                    "-processorpath",
                    System.getProperty("same.lombokJar"),
                    "-implicit:none",
                    "-encoding",
                    "UTF-8",
                    "-d",
                    out.toString());
            boolean ok = javac.getTask(null, fm, dc, opts, null, units).call();
            List<String> res = new ArrayList<>();
            for (Diagnostic<? extends JavaFileObject> dg : dc.getDiagnostics()) {
                String file = dg.getSource() == null
                        ? "-"
                        : Path.of(dg.getSource().toUri()).getFileName().toString();
                res.add(dg.getKind() + " " + file + ":" + dg.getLineNumber() + " — "
                        + dg.getMessage(java.util.Locale.ENGLISH).replace("\n", " / "));
            }
            if (!ok) res.add("→ 컴파일 실패");
            return res;
        }
    }

    /** javap -c 로 부모(BaseDto)의 equals · hashCode 를 부르는지 본다. */
    static String superCall(Path classes, String cls) {
        List<String> c = tool("javap", "-c", "-p", "-cp", classes.toString(), cls);
        boolean eq = c.stream().anyMatch(l -> l.contains("BaseDto.equals"));
        boolean hc = c.stream().anyMatch(l -> l.contains("BaseDto.hashCode"));
        return "BaseDto.equals 호출 " + (eq ? "있음" : "없음") + " · BaseDto.hashCode 호출 " + (hc ? "있음" : "없음");
    }

    static void deleteTree(Path p) throws IOException {
        if (!Files.exists(p)) return;
        try (Stream<Path> s = Files.walk(p)) {
            for (Path q : s.sorted(Comparator.reverseOrder()).toList()) Files.delete(q);
        }
    }

    // ------------------------------------------------------------------ 3절

    static void parent() {
        h("(1) callSuper 를 안 적은 OrderDto — 부모 필드 createdBy 는?");
        OrderDto a = new OrderDto("kim", 1L);
        OrderDto b = new OrderDto("lee", 1L);
        p("  a = OrderDto(createdBy=kim, orderId=1)");
        p("  b = OrderDto(createdBy=lee, orderId=1)");
        p("  a.equals(b) → " + a.equals(b));
        Set<OrderDto> s1 = new LinkedHashSet<>(List.of(a, b));
        p("  HashSet 에 a, b → size " + s1.size() + " · 남은 createdBy "
                + s1.stream().map(OrderDto::getCreatedBy).toList());

        h("(2) callSuper = true 인 OrderDtoCall");
        OrderDtoCall ca = new OrderDtoCall("kim", 1L);
        OrderDtoCall cb = new OrderDtoCall("lee", 1L);
        OrderDtoCall cc = new OrderDtoCall("kim", 1L);
        p("  (kim,1).equals((lee,1)) → " + ca.equals(cb));
        p("  (kim,1).equals((kim,1)) → " + ca.equals(cc));
        p("  HashSet 에 (kim,1), (lee,1) → size " + new HashSet<>(List.of(ca, cb)).size());

        h("(3) 부모에 equals 가 없는데 callSuper = true — NoEqChild");
        NoEqChild x = new NoEqChild("kim", 1L);
        NoEqChild y = new NoEqChild("kim", 1L);
        p("  x = (kim,1), y = (kim,1)  — 값이 똑같다");
        p("  x.equals(y) → " + x.equals(y));
        p("  x.equals(x) → " + x.equals(x));
        p("  HashSet 에 x, y → size " + new HashSet<>(List.of(x, y)).size());

        h("(4) Point / ColorPoint — Lombok (canEqual 있음)");
        Point pt = new Point(1, 2);
        ColorPoint cp = new ColorPoint(1, 2, "red");
        p("  p = Point(1,2), cp = ColorPoint(1,2,red)");
        p("  p.equals(cp) → " + pt.equals(cp));
        p("  cp.equals(p) → " + cp.equals(pt));

        h("(5) HandPoint / HandPoint.Color — 손으로 쓴 instanceof equals (canEqual 없음)");
        HandPoint hp = new HandPoint(1, 2);
        HandPoint.Color hc = new HandPoint.Color(1, 2, "red");
        p("  p.equals(cp) → " + hp.equals(hc));
        p("  cp.equals(p) → " + hc.equals(hp));
        List<HandPoint> list = new ArrayList<>(List.of(hp));
        p("  List.of(p).contains(cp) → " + list.contains(hc) + "   (contains 는 cp.equals(p) 를 부른다)");
        p("  List.of(cp).contains(p) → " + new ArrayList<HandPoint>(List.of(hc)).contains(hp));
    }

    // ------------------------------------------------------------------ 4절

    static void include() {
        LocalDateTime t1 = LocalDateTime.of(2026, 12, 25, 9, 0);
        LocalDateTime t2 = LocalDateTime.of(2026, 12, 25, 18, 0);
        h("(1) 같은 회원(kim@example.com) — 닉네임만 다르다 (kim → kim2)");
        p("  기본 + @Exclude(nickname)       → "
                + new ExcludeStyle("kim@example.com", "kim", t1)
                        .equals(new ExcludeStyle("kim@example.com", "kim2", t1)));
        p("  onlyExplicitlyIncluded + email → "
                + new IncludeStyle("kim@example.com", "kim", t1)
                        .equals(new IncludeStyle("kim@example.com", "kim2", t1)));
        h("(2) 같은 회원 — 나중에 더한 필드 lastLoginAt 만 다르다 (09:00 → 18:00)");
        p("  기본 + @Exclude(nickname)       → "
                + new ExcludeStyle("kim@example.com", "kim", t1)
                        .equals(new ExcludeStyle("kim@example.com", "kim", t2)));
        p("  onlyExplicitlyIncluded + email → "
                + new IncludeStyle("kim@example.com", "kim", t1)
                        .equals(new IncludeStyle("kim@example.com", "kim", t2)));
        h("(3) onlyExplicitlyIncluded = true 인데 @Include 가 하나도 없다 — NoneIncluded");
        NoneIncluded k = new NoneIncluded("kim@example.com");
        NoneIncluded l = new NoneIncluded("lee@example.com");
        p("  kim.equals(lee) → " + k.equals(l));
        p("  hashCode → " + k.hashCode() + ", " + l.hashCode());
        p("  HashSet 에 kim, lee → size " + new HashSet<>(List.of(k, l)).size());
    }

    // ------------------------------------------------------------------ 도구

    static void h(String title) {
        p("## " + title);
    }

    /** 한 줄 찍고, 그 줄을 만드는 동안 Hibernate 가 보낸 SQL 이 있으면 바로 아래에 들여 쓴다. */
    static void p(String s) {
        System.out.println(s);
        for (String sql : SqlLog.drain()) System.out.println("      SQL " + sql);
    }

    /** HashMap 이 칸을 고르는 식(기초 03 5-1): (h ^ h>>>16) & (칸 수 - 1). 16칸 기준. */
    static int bucket(int h) {
        return (h ^ (h >>> 16)) & 15;
    }

    /** 패키지 이름을 지우고, 객체마다 다른 16진수 해시(@1a2b3c)를 @… 로 바꾼다. */
    static String mask(String s) {
        if (s == null) return "null";
        return s.replace(PKG, "")
                .replaceAll("@[0-9a-f]{4,8}", "@…")
                .replaceAll("HibernateProxy\\$\\w+", "HibernateProxy\\$…");
    }

    /**
     * 예외면 예외 이름 · 메시지. StackOverflowError 면 위쪽 프레임 60개 중 hashCode · toString · equals 메서드만
     * 골라 이름순으로(어디서 넘쳤는지는 실행마다 달라 순서는 흔들린다).
     */
    static String call(Supplier<Object> body) {
        try {
            return "→ " + body.get();
        } catch (StackOverflowError e) {
            Set<String> frames = new java.util.TreeSet<>();
            for (StackTraceElement f : Arrays.copyOf(e.getStackTrace(), Math.min(60, e.getStackTrace().length))) {
                if (!List.of("hashCode", "toString", "equals").contains(f.getMethodName())) continue;
                String cls = f.getClassName();
                if (cls.startsWith("java.lang.")) continue; // 맨 위에서 넘친 곳(Long.hashCode 등)은 실행마다 달라 뺀다
                frames.add(cls.substring(cls.lastIndexOf('.') + 1) + "." + f.getMethodName());
            }
            return "→ StackOverflowError\n      돌던 메서드: " + String.join(" · ", frames);
        } catch (RuntimeException e) {
            if (Boolean.getBoolean("same.trace")) e.printStackTrace(System.out);
            return "→ " + e.getClass().getSimpleName() + ": " + mask(firstLine(e.getMessage()));
        }
    }

    static String firstLine(String s) {
        return s == null ? "null" : s.split("\n")[0];
    }

    static ConfigurableApplicationContext boot(Class<?> config, String db, String[] args) {
        return new SpringApplicationBuilder(config)
                .web(WebApplicationType.NONE)
                .logStartupInfo(false)
                .properties(
                        "spring.main.banner-mode=off",
                        "spring.datasource.url=jdbc:h2:mem:" + db + ";DB_CLOSE_DELAY=-1",
                        "spring.jpa.hibernate.ddl-auto=create-drop",
                        "spring.jpa.properties.hibernate.session_factory.statement_inspector=" + SqlLog.class.getName(),
                        "logging.level.root=WARN",
                        "logging.pattern.console=%-5level %logger{0} - %msg%n%nopex")
                .run(args);
    }

    /** 새 EntityManager · 트랜잭션 하나에서 f 를 하고 커밋 · 닫는다. */
    static <T> T tx(EntityManagerFactory emf, Function<EntityManager, T> f) {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            T r = f.apply(em);
            em.getTransaction().commit();
            return r;
        } finally {
            if (em.getTransaction().isActive()) em.getTransaction().rollback();
            em.close();
        }
    }

    static void txRun(EntityManagerFactory emf, Consumer<EntityManager> f) {
        tx(emf, em -> {
            f.accept(em);
            return null;
        });
    }

    static boolean isProxy(Object o) {
        return o instanceof HibernateProxy;
    }

    static boolean initialized(Object o) {
        return Hibernate.isInitialized(o);
    }

    private SameLab() {}
}
