package com.example.demo.notes.fail.sc;

import com.example.demo.notes.fail.Db;
import com.example.demo.notes.fail.FixedOrderFacade;
import com.example.demo.notes.fail.OrderFacade;
import com.example.demo.notes.fail.OrderSaveException;
import com.example.demo.notes.fail.Out;
import com.example.demo.notes.fail.sc.SignalsLab.Case;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.context.ApplicationContext;

/**
 * where — 서비스가 실패를 삼킨 뒤, 호출자가 받은 예외는 어느 mapper 를 가리키나.
 * MySQL · H2 와 PostgreSQL 을 같은 코드로 돌려 비교한다(6-3절).
 */
public final class WhereLab {

    private WhereLab() {}

    static final Pattern MAPPER = Pattern.compile("may involve [\\w.]*\\.(\\w+Mapper\\.\\w+)");

    public static void run(ApplicationContext ctx) {
        OrderFacade before = ctx.getBean(OrderFacade.class);
        FixedOrderFacade after = ctx.getBean(FixedOrderFacade.class);
        Db db = ctx.getBean(Db.class);
        List<Case> some = SignalsLab.cases().stream()
                .filter(c -> c.name().startsWith("④") || c.name().startsWith("⑥"))
                .toList();

        System.out.println("## 서비스가 실패를 삼킨 뒤 — 호출자가 받은 것");
        System.out.println("   새 행 = orders · order_item · delivery · point_log · 쓴 쿠폰");
        for (Case c : some) {
            one(db, c, "고치기 전", () -> before.placeOrder(c.order()));
            one(db, c, "고친 뒤", () -> after.placeOrder(c.order()));
        }
    }

    static void one(Db db, Case c, String label, Out.Call call) {
        db.reset();
        if (c.seed() != null) {
            db.seed(c.seed());
        }
        System.out.println("   " + c.name() + "  (" + c.where() + ") — " + label);
        Map<String, Integer> b = db.counts();
        Throwable thrown = null;
        try {
            call.run();
        } catch (Exception e) {
            thrown = e;
        }
        System.out.println("      새 행 " + Db.diff(b, db.counts()) + "   호출자: "
                + (thrown == null ? "정상 반환" : Out.describe(thrown)));
        if (thrown == null) {
            return;
        }
        if (thrown instanceof OrderSaveException ose) {
            System.out.println("      감싼 단계 = " + ose.step());
        }
        System.out.println("      예외가 가리키는 mapper = " + mapper(thrown));
        System.out.println("      원인 사슬:");
        for (Throwable e = thrown; e != null; e = e.getCause()) {
            System.out.println("        " + e.getClass().getSimpleName() + sqlState(e) + " — " + first(e));
        }
    }

    static String mapper(Throwable t) {
        for (Throwable e = t; e != null; e = e.getCause()) {
            if (e.getMessage() != null) {
                Matcher m = MAPPER.matcher(e.getMessage());
                if (m.find()) {
                    return m.group(1);
                }
            }
        }
        return "(없음)";
    }

    static String sqlState(Throwable e) {
        return e instanceof java.sql.SQLException se ? " [" + se.getSQLState() + "]" : "";
    }

    static String first(Throwable e) {
        String msg = e.getMessage() == null
                ? ""
                : e.getMessage().strip().lines().findFirst().orElse("");
        if (msg.startsWith("###")) {
            msg = "(MyBatis 여러 줄 메시지)";
        }
        return msg.length() > 100 ? msg.substring(0, 100) + "…" : msg;
    }
}
