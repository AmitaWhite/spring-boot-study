package com.example.demo.notes.fail.sc;

import com.example.demo.notes.fail.Db;
import com.example.demo.notes.fail.FixedOrderFacade;
import com.example.demo.notes.fail.Order;
import com.example.demo.notes.fail.Order.ItemStyle;
import com.example.demo.notes.fail.OrderFacade;
import com.example.demo.notes.fail.Out;
import java.util.List;
import java.util.Map;
import org.springframework.context.ApplicationContext;

/**
 * signals — 서비스 하나만 실패하게 해 두고, 고치기 전 통합 메서드를 부른다.
 * fix     — 같은 실패를 고친 통합 메서드로.
 */
public final class SignalsLab {

    private SignalsLab() {
    }

    /** 실패 하나: 이름, 실패 씨앗, 주문서 */
    record Case(String name, String where, String seed, Order order) {
    }

    static final List<String> DUP3 = List.of("A", "B", "A");

    static List<Case> cases() {
        Order n = Order.normal(1);
        return List.of(
                new Case("대조군 (실패 없음)", "-", null, n),
                new Case("① 그대로 던짐", "주문 중복 키",
                        "INSERT INTO orders VALUES (1, 'seed')", n),
                new Case("② throws Exception", "배송지 중복 키",
                        "INSERT INTO delivery VALUES (1, 'seed')", n),
                new Case("③ throws Exception", "배송지 빈 값(체크 예외)", null, n.withAddr("")),
                new Case("④ catch → false", "포인트 중복 키",
                        "INSERT INTO point_log VALUES (1, 0)", n),
                new Case("⑤ 반환값 == 0", "없는 쿠폰", null, n.withCoupon("NOPE")),
                new Case("⑥ 반복문 안 catch", "상품 3번째 중복", null,
                        n.withSkus(DUP3).withItemStyle(ItemStyle.CATCH_EACH)),
                new Case("⑦ 반복문 밖 catch", "상품 3번째 중복", null,
                        n.withSkus(DUP3).withItemStyle(ItemStyle.CATCH_ALL)));
    }

    public static void signals(ApplicationContext ctx) {
        OrderFacade facade = ctx.getBean(OrderFacade.class);
        Db db = ctx.getBean(Db.class);

        System.out.println("## 고치기 전 통합 메서드 — 서비스 하나만 실패");
        System.out.println("   새 행 = orders · order_item · delivery · point_log · 쓴 쿠폰");
        table(db, o -> Out.result(() -> facade.placeOrder(o)), true);

        System.out.println();
        System.out.println("## 같은 몸통에 @Transactional(rollbackFor = Exception.class)");
        List<Case> some = cases().stream()
                .filter(c -> c.name().startsWith("③") || c.name().startsWith("④"))
                .toList();
        for (Case c : some) {
            row(db, c, o -> Out.result(() -> facade.placeOrderRollbackFor(o)), true);
        }
    }

    public static void fix(ApplicationContext ctx) {
        FixedOrderFacade facade = ctx.getBean(FixedOrderFacade.class);
        Db db = ctx.getBean(Db.class);
        System.out.println("## 고친 통합 메서드 — 같은 실패들");
        System.out.println("   새 행 = orders · order_item · delivery · point_log · 쓴 쿠폰");
        table(db, o -> Out.result(() -> facade.placeOrder(o)), false);

        System.out.println();
        System.out.println("## 상품 서비스가 실패를 안 잡을 때 — require 의 두 버전");
        Case dup = new Case("⑧ 상품 안 잡음", "상품 3번째 중복", null,
                Order.normal(1).withSkus(DUP3).withItemStyle(ItemStyle.NO_CATCH));
        System.out.println("   (V1) require(\"상품\", items.saveAll(…))  — 값을 받는다");
        row(db, dup, o -> Out.result(() -> facade.placeOrderV1(o)), false);
        System.out.println("   (V2) require(\"상품\", () -> items.saveAll(…))  — 람다를 받는다");
        row(db, dup, o -> Out.result(() -> facade.placeOrder(o)), false);
    }

    interface Call {
        String apply(Order o);
    }

    static void table(Db db, Call call, boolean showFlag) {
        for (Case c : cases()) {
            row(db, c, call, showFlag);
        }
    }

    static void row(Db db, Case c, Call call, boolean showFlag) {
        db.reset();
        if (c.seed() != null) {
            db.seed(c.seed());
        }
        System.out.println("   " + c.name() + "  (" + c.where() + ")");
        Map<String, Integer> before = db.counts();
        OrderFacade.lastRollbackOnly = null;
        String result = call.apply(c.order());
        Map<String, Integer> after = db.counts();
        String flag = OrderFacade.lastRollbackOnly == null ? "-" : OrderFacade.lastRollbackOnly.toString();
        if (showFlag) {
            System.out.println("      새 행 " + Db.diff(before, after)
                    + "   rollback-only=" + flag + "   호출자: " + result);
        } else {
            System.out.println("      새 행 " + Db.diff(before, after));
            System.out.println("      호출자: " + result);
        }
    }
}
