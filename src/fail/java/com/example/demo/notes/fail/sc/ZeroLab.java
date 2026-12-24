package com.example.demo.notes.fail.sc;

import com.example.demo.notes.fail.Db;
import com.example.demo.notes.fail.Out;
import com.example.demo.notes.fail.mapper.ItemMapper;
import com.example.demo.notes.fail.mapper.ZeroMapper;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import org.apache.ibatis.session.ExecutorType;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.support.TransactionTemplate;

/** zero — mapper 반환값은 언제 0 이 되나. 그리고 BATCH 실행기 */
public final class ZeroLab {

    private ZeroLab() {
    }

    public static void run(ApplicationContext ctx, String dbName) throws RuntimeException {
        Db db = ctx.getBean(Db.class);
        ZeroMapper m = ctx.getBean(ZeroMapper.class);
        db.reset();   // coupon: WELCOME(used=0)

        System.out.println("## (1) 같은 mapper, 여러 상황의 반환값 (쿠폰 WELCOME 하나가 있다)");
        p("INSERT 새 코드 NEW", () -> m.insert("NEW"));
        p("INSERT 이미 있는 코드 WELCOME", () -> m.insert("WELCOME"));
        p("INSERT … WHERE NOT EXISTS (WELCOME)", () -> m.insertIfAbsent("WELCOME"));
        p("UPDATE 없는 코드 NOPE", () -> m.setUsed("NOPE", 1));
        p("UPDATE WELCOME used 0 → 1", () -> m.setUsed("WELCOME", 1));
        p("UPDATE WELCOME used 1 → 1 (같은 값)", () -> m.setUsed("WELCOME", 1));
        p("boolean 반환 · 같은 값 UPDATE", () -> m.setUsedBool("WELCOME", 1));
        p("boolean 반환 · 없는 코드", () -> m.setUsedBool("NOPE", 1));

        if (dbName.equals("mysql")) {
            System.out.println();
            System.out.println("## (2) MySQL 같은 값 UPDATE — 드라이버 설정 useAffectedRows");
            for (String extra : new String[] {"", "?useAffectedRows=true"}) {
                try (Connection c = DriverManager.getConnection(
                        "jdbc:mysql://127.0.0.1:3309/fail" + extra, "root", "fail");
                     Statement s = c.createStatement()) {
                    int n = s.executeUpdate("UPDATE coupon SET used = 1 WHERE code = 'WELCOME'");
                    System.out.printf("   %-24s → %d%n", extra.isEmpty() ? "기본값" : extra, n);
                } catch (Exception e) {
                    System.out.println("   " + Out.describe(e));
                }
            }
        }

        System.out.println();
        System.out.println("## (3) BATCH 실행기 — 상품 A, B, A 를 한 트랜잭션에서");
        db.reset();
        SqlSessionTemplate batch = new SqlSessionTemplate(
                ctx.getBean(SqlSessionFactory.class), ExecutorType.BATCH);
        ItemMapper bm = batch.getMapper(ItemMapper.class);
        TransactionTemplate tx = ctx.getBean(TransactionTemplate.class);
        try {
            tx.executeWithoutResult(s -> {
                for (String sku : new String[] {"A", "B", "A"}) {
                    System.out.println("      insert(" + sku + ") 반환값 = " + bm.insert(1, sku));
                }
                System.out.println("      서비스 메서드 끝 (아직 예외 없음)");
            });
            System.out.println("   → 정상 반환");
        } catch (RuntimeException e) {
            System.out.println("   → " + Out.describe(e));
            System.out.println("     예외가 난 곳(위에서부터, 프레임 이름만):");
            int shown = 0;
            for (StackTraceElement el : e.getStackTrace()) {
                String cls = el.getClassName();
                if (cls.contains("mybatis") || cls.contains("transaction") || cls.contains("notes.fail")) {
                    System.out.println("       " + cls.substring(cls.lastIndexOf('.') + 1)
                            + "." + el.getMethodName());
                    if (++shown == 6) {
                        break;
                    }
                }
            }
        }
        System.out.println("   order_item 에 남은 행 = " + db.counts().get("order_item"));

        System.out.println();
        System.out.println("## (4) 같은 BATCH 인데 메서드 끝에서 flushStatements() 를 부르면");
        db.reset();
        try {
            tx.executeWithoutResult(s -> {
                for (String sku : new String[] {"A", "B", "A"}) {
                    bm.insert(1, sku);
                }
                System.out.println("      flushStatements() 부르기 전 (아직 예외 없음)");
                batch.flushStatements();
                System.out.println("      서비스 메서드 끝");
            });
            System.out.println("   → 정상 반환");
        } catch (RuntimeException e) {
            System.out.println("   → " + Out.describe(e) + " — 메서드 안, flushStatements() 에서");
        }
        System.out.println("   order_item 에 남은 행 = " + db.counts().get("order_item"));
    }

    interface Call {
        Object get();
    }

    static void p(String label, Call c) {
        String r;
        try {
            r = String.valueOf(c.get());
        } catch (RuntimeException e) {
            r = e.getClass().getSimpleName();
        }
        System.out.printf("   %-36s → %s%n", label, r);
    }
}
