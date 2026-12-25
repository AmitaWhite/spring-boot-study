package com.example.demo.notes.mb.sc;

import com.example.demo.notes.mb.app.MbApp;
import com.example.demo.notes.mb.app.Member;
import com.example.demo.notes.mb.app.MemberMapper;
import com.example.demo.notes.mb.app.MemberSort;
import com.example.demo.notes.mb.common.Box;
import com.example.demo.notes.mb.common.Text;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * 2절: #{} 와 ${} — 서버가 실제로 받은 SQL(general log)과 돌아온 행.
 * (1) 2절 · (2) 2-1 · (3)(4) 2-2 · (5) 2-3 · (6) 2-4 · (7) 서버 쪽 준비문 · (8) MyBatis 로그(2절).
 */
public final class SqlLab {

    static final String INJECT = "' OR '1'='1";

    private SqlLab() {}

    public static void seed() {
        Box.exec(
                "DROP TABLE IF EXISTS member",
                "CREATE TABLE member (id BIGINT PRIMARY KEY AUTO_INCREMENT, name VARCHAR(30) NOT NULL, "
                        + "age INT NOT NULL)",
                "INSERT INTO member (name, age) VALUES ('kim', 31), ('lee', 25), ('park', 42), ('choi', 28), "
                        + "('jung', 35)");
    }

    public static void run(int reps) {
        seed();
        System.out.println("# member 5행: kim(31) lee(25) park(42) choi(28) jung(35)");
        try (ConfigurableApplicationContext ctx = MbApp.start(null)) {
            MemberMapper m = ctx.getBean(MemberMapper.class);

            System.out.println();
            System.out.println("## (1) 이름 검색 — 입력 둘, 매퍼 둘");
            for (String in : List.of("kim", INJECT)) {
                System.out.println("입력: " + in);
                show("#{}", () -> m.findByNameSafe(in));
                show("${}", () -> m.findByNameUnsafe(in));
            }

            System.out.println();
            System.out.println("## (2) LIKE 도 #{} 로 — CONCAT('%', #{q}, '%')");
            for (String in : List.of("i", INJECT)) {
                System.out.println("입력: " + in);
                show("#{}", () -> m.searchLike(in));
            }

            System.out.println();
            System.out.println("## (3) ORDER BY 자리 — 입력 \"age\"");
            show("#{}", () -> m.sortedSafe("age"));
            show("${}", () -> m.sortedUnsafe("age"));

            System.out.println();
            System.out.println("## (4) 정렬 칸에 SQL 을 넣으면 — 입력 \"SLEEP(0.2)\", " + reps + "회");
            for (int i = 1; i <= reps; i++) {
                long t0 = System.nanoTime();
                List<Member> r = m.sortedUnsafe("SLEEP(0.2)");
                long ms = (System.nanoTime() - t0) / 1_000_000;
                System.out.println("   " + i + "회: " + r.size() + "행, " + ms + " ms");
            }

            System.out.println();
            System.out.println("## (5) 허용 목록(MemberSort) 을 거쳐 ${} 로");
            for (String in : List.of("age", "newest", "SLEEP(0.2)")) {
                try {
                    MemberSort s = MemberSort.from(in);
                    List<Member> r = m.sortedUnsafe(s.sql());
                    System.out.println("   " + Text.l("입력 " + in, 18) + "→ ORDER BY " + s.sql());
                    System.out.println("      " + r);
                } catch (IllegalArgumentException e) {
                    System.out.println("   " + Text.l("입력 " + in, 18) + "→ 거절: " + e.getMessage());
                }
            }

            System.out.println();
            System.out.println("## (6) IN 목록 — 쉼표 문자열 하나를 #{} 로, <foreach> 로");
            System.out.println("IN (#{csv}), csv = \"1,2,3\"");
            show("#{}", () -> m.findByIdsCsv("1,2,3"));
            System.out.println("<foreach>, ids = [1, 2, 3]");
            show("#{}", () -> m.findByIds(List.of(1L, 2L, 3L)));
            System.out.println("<foreach>, ids = [] (빈 목록)");
            show("#{}", () -> m.findByIds(List.of()));
        }

        System.out.println();
        System.out.println("## (7) 드라이버 설정 useServerPrepStmts=true 로 같은 #{} 검색");
        try (ConfigurableApplicationContext ctx = MbApp.start("useServerPrepStmts=true")) {
            MemberMapper m = ctx.getBean(MemberMapper.class);
            System.out.println("입력: " + INJECT);
            show("#{}", () -> m.findByNameSafe(INJECT));
        }

        System.out.println();
        System.out.println("## (8) MyBatis 로그(DEBUG)와 서버가 받은 SQL — 같은 #{} 검색");
        try (ConfigurableApplicationContext ctx =
                MbApp.start(null, "logging.level.com.example.demo.notes.mb.app.MemberMapper", "DEBUG")) {
            MemberMapper m = ctx.getBean(MemberMapper.class);
            System.out.println("입력: " + INJECT);
            show("#{}", () -> m.findByNameSafe(INJECT));
        }
    }

    /** 매퍼 하나를 부르고, 돌아온 행과 서버가 받은 문장을 찍는다. */
    static void show(String label, Supplier<List<Member>> call) {
        Box.logOn();
        List<Member> rows;
        String err = null;
        try {
            rows = call.get();
        } catch (RuntimeException e) {
            rows = List.of();
            err = Text.root(e);
        }
        Box.logOff();
        System.out.println("   " + label + " → "
                + (err != null ? Text.wrap("예외 " + err, 66, "      ") : rows.size() + "행 " + rows));
        for (String s : Box.logged("FROM member")) {
            System.out.println("      서버: " + Text.wrap(s, 64, "            "));
        }
    }
}
