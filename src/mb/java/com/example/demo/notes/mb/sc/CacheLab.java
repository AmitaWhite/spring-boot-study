package com.example.demo.notes.mb.sc;

import com.example.demo.notes.mb.app.CacheService;
import com.example.demo.notes.mb.app.MbApp;
import com.example.demo.notes.mb.common.Box;
import com.example.demo.notes.mb.common.Counter;
import com.example.demo.notes.mb.common.Text;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * 5절: 1차 캐시(SqlSession 로컬 캐시). 같은 select 두 번 사이에 다른 커넥션이 id=1 의 이름을
 * kim → kim-2 로 바꾸고 커밋한다. 두 번째 select 는 무엇을 보나, 서버로 select 가 몇 번 갔나.
 */
public final class CacheLab {

    private CacheLab() {}

    /** 다른 커넥션(자동 커밋)이 바꾼다. 미리 열어 둔 커넥션이라 접속 때의 select 가 섞이지 않는다 */
    static Connection other;

    static final Runnable OTHER = () -> {
        try (Statement st = other.createStatement()) {
            st.executeUpdate("UPDATE member SET name = 'kim-2' WHERE id = 1");
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    };

    record Case(String name, Function<CacheService, Object[]> call) {}

    public static void run(int reps) {
        SqlLab.seed();
        System.out.println("# member id=1 'kim'. 두 select 사이에 다른 커넥션이 'kim-2' 로 바꾸고 커밋");
        System.out.println("# 경우마다 " + reps + "회");
        List<Case> session = List.of(
                new Case("트랜잭션 안 (REPEATABLE READ)", c -> c.inTx(OTHER)),
                new Case("트랜잭션 안 (READ COMMITTED)", c -> c.inTxRc(OTHER)),
                new Case("트랜잭션 없음", c -> c.noTx(OTHER)),
                new Case("RC + 사이에 같은 세션 update", c -> c.updateBetween(OTHER)),
                new Case("RR + 사이에 같은 세션 update", c -> c.updateBetweenRr(OTHER)),
                new Case("첫 결과의 이름을 바꾸고 다시", CacheService::mutate));
        List<Case> statement = List.of(
                new Case("트랜잭션 안 (REPEATABLE READ)", c -> c.inTx(OTHER)),
                new Case("트랜잭션 안 (READ COMMITTED)", c -> c.inTxRc(OTHER)),
                new Case("첫 결과의 이름을 바꾸고 다시", CacheService::mutate));
        try (Counter cnt = new Counter();
                Connection o = Box.connect()) {
            other = o;
            System.out.println();
            System.out.println("## localCacheScope=SESSION (기본값)");
            try (ConfigurableApplicationContext ctx = MbApp.start(null)) {
                table(ctx.getBean(CacheService.class), session, cnt, reps);
            }
            System.out.println();
            System.out.println("## localCacheScope=STATEMENT");
            try (ConfigurableApplicationContext ctx =
                    MbApp.start(null, "mybatis.configuration.local-cache-scope", "statement")) {
                table(ctx.getBean(CacheService.class), statement, cnt, reps);
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
        System.out.println();
        System.out.println("같음 = 두 select 가 돌려준 Member 가 같은 인스턴스(==)인가");
        System.out.println("조회 = 서버가 받은 'SELECT ... FROM member WHERE id' 수 (general log)");
        System.out.println("전체 = 서버가 실행한 SELECT 전부 (Com_select 증가분. 드라이버가 보낸 것 포함)");
    }

    static void table(CacheService svc, List<Case> cases, Counter cnt, int reps) {
        System.out.println(Text.l("경우", 30)
                + Text.l("첫째", 7)
                + Text.l("둘째", 7)
                + Text.l("같음", 7)
                + Text.r("조회", 4)
                + Text.r("전체", 5));
        for (Case c : cases) {
            List<String> lines = new ArrayList<>();
            List<String> driver = new ArrayList<>();
            for (int i = 0; i < reps; i++) {
                Box.exec("UPDATE member SET name = 'kim' WHERE id = 1", "UPDATE member SET name = 'lee' WHERE id = 2");
                Box.logOn();
                cnt.start();
                Object[] r = c.call().apply(svc);
                long[] d = cnt.stop();
                Box.logOff();
                int member = Box.logged("FROM member WHERE id").size();
                if (i == 0) {
                    // 매퍼가 아니라 드라이버가 보낸 select (@@ 로 시작하는 세션 변수 조회)
                    for (String l : Box.logged("SELECT @@")) {
                        driver.add(l.substring(l.indexOf("| ") + 2));
                    }
                }
                lines.add(Text.l(r[0], 7) + Text.l(r[1], 7) + Text.l(r[2], 7) + Text.r(member, 4) + Text.r(d[0], 5));
            }
            boolean same = lines.stream().distinct().count() == 1;
            System.out.println(Text.l(c.name(), 30) + lines.get(0) + (same ? "" : "  ← 회마다 다름: " + lines));
            for (String d : driver) {
                System.out.println("   + 드라이버: " + d);
            }
        }
    }
}
