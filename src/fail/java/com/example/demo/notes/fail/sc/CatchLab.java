package com.example.demo.notes.fail.sc;

import com.example.demo.notes.fail.CatchingFacade;
import com.example.demo.notes.fail.Db;
import com.example.demo.notes.fail.Order;
import com.example.demo.notes.fail.Out;
import java.util.List;
import java.util.Map;
import org.springframework.context.ApplicationContext;

/** catch — 바깥이 상품 저장 실패를 잡고 계속한다. 안쪽에 @Transactional 이 있나 없나 */
public final class CatchLab {

    private CatchLab() {
    }

    public static void run(ApplicationContext ctx) {
        CatchingFacade f = ctx.getBean(CatchingFacade.class);
        Db db = ctx.getBean(Db.class);
        Order o = Order.normal(1).withSkus(List.of("A", "B", "A"));

        System.out.println("## 주문 저장 → 상품 3건(3번째 중복) → 바깥이 catch 하고 계속");
        one(db, "(a) 안쪽 @Transactional 없음, 예외를 던짐", () -> f.plain(o));
        one(db, "(b) 안쪽 @Transactional 있음, 예외를 던짐", () -> f.tx(o));
        one(db, "(c) 안쪽 @Transactional 있음, 스스로 잡고 false", () -> f.txQuiet(o));
        one(db, "(d) 안쪽 @Transactional 있음, 체크 예외(new Exception)를 던짐", () -> f.txChecked(o));
        one(db, "(e) (c)의 false 를 보고 바깥이 setRollbackOnly() 후 정상 반환", () -> f.markOnly(o));
    }

    static void one(Db db, String name, Out.Call call) {
        db.reset();
        System.out.println("   " + name);
        CatchingFacade.lastRollbackOnly = null;
        String r = Out.result(call);
        Map<String, Integer> c = db.counts();
        System.out.printf("      끝나기 직전 rollback-only = %s%n", CatchingFacade.lastRollbackOnly);
        System.out.printf("      호출자 = %s%n", r);
        System.out.printf("      남은 행: orders %d, order_item %d%n", c.get("orders"), c.get("order_item"));
    }
}
