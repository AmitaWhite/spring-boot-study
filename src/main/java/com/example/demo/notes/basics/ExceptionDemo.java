package com.example.demo.notes.basics;

import java.io.IOException;
import java.net.URI;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * 기초 08 — 자바 예외. 문서의 절마다 실험이 하나씩 있다.
 *
 *   ./gradlew -q runMain -Pmain=com.example.demo.notes.basics.ExceptionDemo -Pargs=1
 *   ./gradlew -q runMain -Pmain=com.example.demo.notes.basics.ExceptionDemo
 *
 * 1 · 3 ~ 7: 문서의 그 절 실험만 한다. 출력 머리말 "## N절" 이 문서 절 번호다.
 * 인자 없음: 전부 차례로 한다. (2절은 그림만 있어서 실험이 없다)
 */
public class ExceptionDemo {

    public static void main(String[] args) throws Exception {
        String arg = args.length > 0 ? args[0] : "all";
        List<String> known = List.of("1", "3", "4", "5", "6", "7");
        if (!arg.equals("all") && !known.contains(arg)) {
            System.out.println("인자는 1, 3 ~ 7 (그 절만) 또는 없음(전부)이다: " + arg);
            return;
        }
        boolean all = arg.equals("all");
        if (all || arg.equals("1")) section1();
        if (all || arg.equals("3")) section3();
        if (all || arg.equals("4")) section4();
        if (all || arg.equals("5")) section5();
        if (all || arg.equals("6")) section6();
        if (all || arg.equals("7")) section7();
    }

    // ------------------------------------------------------------------
    // 1절 · 예외는 흐름을 끊고 위로 올라간다
    // ------------------------------------------------------------------

    static void section1() {
        System.out.println("## 1절 · order → pay → charge, charge 에서 예외");
        try {
            order();
        } catch (IllegalStateException e) {
            System.out.println("  main 이 받았다. 스택 트레이스:");
            e.printStackTrace(System.out);
        }
        System.out.println();
    }

    static void order() {
        System.out.println("  order: 시작");
        pay();
        System.out.println("  order: 끝"); // 찍힐까?
    }

    static void pay() {
        System.out.println("  pay: 시작");
        charge(-500);
        System.out.println("  pay: 끝"); // 찍힐까?
    }

    static void charge(int amount) {
        if (amount < 0) {
            throw new IllegalStateException("금액이 음수다: " + amount);
        }
    }

    // ------------------------------------------------------------------
    // 3절 · 체크 예외는 컴파일러가 처리를 강제한다
    // ------------------------------------------------------------------

    static void section3() {
        System.out.println("## 3절 · 네 코드를 컴파일해 본다 (javac 를 코드에서 부른다)");
        compile("A", """
                import java.io.IOException;
                class A {
                    void unchecked() { throw new IllegalStateException("언체크"); }
                    void checked()   { throw new IOException("체크"); }
                }
                """);
        compile("B", """
                import java.io.IOException;
                class B {
                    void read() throws IOException { throw new IOException("체크"); }
                    void caller() { read(); }
                }
                """);
        compile("C", """
                import java.io.IOException;
                class C {
                    void read() throws IOException { throw new IOException("체크"); }
                    void caller() throws IOException { read(); }
                    void top() { caller(); }
                }
                """);
        compile("D", """
                import java.io.IOException;
                class D {
                    void read() throws IOException { throw new IOException("체크"); }
                    void caller() throws IOException { read(); }
                    void top() {
                        try { caller(); } catch (IOException e) { /* 처리 */ }
                    }
                }
                """);
        System.out.println();
    }

    static void compile(String name, String source) {
        JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
        JavaFileObject file =
                new SimpleJavaFileObject(URI.create("string:///" + name + ".java"), JavaFileObject.Kind.SOURCE) {
                    @Override
                    public CharSequence getCharContent(boolean ignore) {
                        return source;
                    }
                };
        DiagnosticCollector<JavaFileObject> diags = new DiagnosticCollector<>();
        boolean ok = javac.getTask(
                        null,
                        null,
                        diags,
                        List.of("-proc:none", "-d", System.getProperty("java.io.tmpdir")),
                        null,
                        List.of(file))
                .call();
        System.out.println("  [" + name + "] " + (ok ? "컴파일 성공" : "컴파일 실패"));
        for (Diagnostic<? extends JavaFileObject> d : diags.getDiagnostics()) {
            if (d.getKind() == Diagnostic.Kind.ERROR) {
                System.out.println("      " + d.getLineNumber() + "번 줄: " + d.getMessage(null));
            }
        }
    }

    // ------------------------------------------------------------------
    // 4절 · try · catch · finally — 무엇이 언제 도나
    // ------------------------------------------------------------------

    static void section4() {
        System.out.println("## 4절 · finally 는 언제 도나");
        System.out.println("  (a) try 안에서 return");
        System.out.println("      돌려받은 값 = " + returnInTry());

        System.out.println("  (b) try 안에서 예외, catch 없음");
        try {
            throwWithoutCatch();
        } catch (IllegalStateException e) {
            System.out.println("      바깥이 받은 예외 = " + e.getMessage());
        }

        System.out.println("  (c) finally 안에서 return");
        System.out.println("      돌려받은 값 = " + returnInFinally());

        System.out.println("  (d) try-with-resources — 본문도 close 도 예외");
        try (Res r = new Res()) {
            System.out.println("      본문");
            throw new IllegalStateException("본문에서 던짐");
        } catch (IllegalStateException e) {
            System.out.println("      잡은 예외   = " + e.getMessage());
            for (Throwable s : e.getSuppressed()) {
                System.out.println("      suppressed = " + s.getMessage());
            }
        }
        System.out.println();
    }

    /** close 할 때 예외를 던지는 자원 */
    static class Res implements AutoCloseable {
        @Override
        public void close() {
            System.out.println("      close");
            throw new IllegalStateException("close 에서 던짐");
        }
    }

    static String returnInTry() {
        try {
            System.out.println("      try");
            return "try 의 값";
        } finally {
            System.out.println("      finally");
        }
    }

    static void throwWithoutCatch() {
        try {
            System.out.println("      try");
            throw new IllegalStateException("try 에서 던짐");
        } finally {
            System.out.println("      finally");
        }
    }

    @SuppressWarnings("finally")
    static String returnInFinally() {
        try {
            System.out.println("      try");
            throw new IllegalStateException("try 에서 던짐");
        } finally {
            System.out.println("      finally");
            return "finally 의 값";
        }
    }

    // ------------------------------------------------------------------
    // 5절 · 감쌀 때 cause 를 넘긴다
    // ------------------------------------------------------------------

    static void section5() {
        System.out.println("## 5절 · IOException 을 감싸는 세 가지 방법");
        String[] ways = {"cause 없이", "메시지만 붙여서", "cause 를 넘겨서"};
        for (int way = 0; way < 3; way++) {
            System.out.println("  --- (" + (char) ('a' + way) + ") " + ways[way]);
            try {
                startApp(way);
            } catch (IllegalStateException e) {
                e.printStackTrace(System.out);
            }
        }
        System.out.println();
    }

    static void startApp(int way) {
        try {
            loadConfig();
        } catch (IOException e) {
            switch (way) {
                case 0 -> throw new IllegalStateException("설정을 못 읽었다");
                case 1 -> throw new IllegalStateException("설정을 못 읽었다: " + e.getMessage());
                default -> throw new IllegalStateException("설정을 못 읽었다", e);
            }
        }
    }

    static void loadConfig() throws IOException {
        readFile("app.yml");
    }

    static void readFile(String name) throws IOException {
        throw new IOException(name + " 이 없다");
    }

    // ------------------------------------------------------------------
    // 6절 · 삼키면 엉뚱한 곳에서 터진다
    // ------------------------------------------------------------------

    static void section6() {
        System.out.println("## 6절 · 조회 실패를 삼키고 null 을 돌려준다");
        try {
            greet(42);
        } catch (RuntimeException e) {
            e.printStackTrace(System.out);
        }
        System.out.println();
    }

    static void greet(int userId) {
        String name = findName(userId);
        System.out.println("  안녕하세요, " + name.toUpperCase());
    }

    static String findName(int userId) {
        try {
            return lookup(userId);
        } catch (RuntimeException e) {
            System.out.println("  [로그] 이름 조회 실패: " + e.getMessage()); // 위치는 사라진다
            return null;
        }
    }

    static String lookup(int userId) {
        throw new IllegalArgumentException("없는 회원: " + userId);
    }

    // ------------------------------------------------------------------
    // 7절 · 예외 번역 — SQLException 이 DataAccessException 이 되기까지
    // ------------------------------------------------------------------

    static void section7() throws SQLException {
        System.out.println("## 7절 · 같은 중복 키 INSERT, JDBC 로 한 번 · Spring 으로 한 번");
        String url = "jdbc:h2:mem:ex7;DB_CLOSE_DELAY=-1";
        try (Connection c = DriverManager.getConnection(url, "sa", "");
                Statement s = c.createStatement()) {
            s.execute("CREATE TABLE member (id INT PRIMARY KEY)");
            s.execute("INSERT INTO member VALUES (1)");
        }

        System.out.println("  (a) JDBC 그대로");
        try (Connection c = DriverManager.getConnection(url, "sa", "");
                Statement s = c.createStatement()) {
            s.execute("INSERT INTO member VALUES (1)");
        } catch (SQLException e) {
            System.out.println("      잡은 예외   = " + e.getClass().getSimpleName());
            System.out.println("      SQLState    = " + e.getSQLState() + ", 벤더 코드 = " + e.getErrorCode());
            System.out.println("      언체크인가? = " + RuntimeException.class.isInstance(e));
            System.out.println("      부모        = " + parents(e.getClass()));
        }

        System.out.println("  (b) Spring JdbcTemplate");
        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(url, "sa", ""));
        try {
            jdbc.update("INSERT INTO member VALUES (1)");
        } catch (DataAccessException e) {
            System.out.println("      잡은 예외   = " + e.getClass().getSimpleName());
            System.out.println("      언체크인가? = " + RuntimeException.class.isInstance(e));
            System.out.println("      부모        = " + parents(e.getClass()));
            System.out.println("      cause       = " + e.getCause().getClass().getSimpleName());
        }
        System.out.println();
    }

    /** 클래스의 부모를 Object 바로 앞까지 이어 붙인다 */
    static String parents(Class<?> type) {
        StringBuilder sb = new StringBuilder();
        for (Class<?> p = type.getSuperclass(); p != Object.class; p = p.getSuperclass()) {
            if (!sb.isEmpty()) sb.append(" → ");
            sb.append(p.getSimpleName());
        }
        return sb.toString();
    }
}
