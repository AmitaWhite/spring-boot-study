package com.example.demo.notes.fail.sc;

import com.example.demo.notes.fail.Db;
import com.example.demo.notes.fail.Order;
import com.example.demo.notes.fail.Order.ItemStyle;
import com.example.demo.notes.fail.OrderFacade;
import com.example.demo.notes.fail.Out;
import com.example.demo.notes.fail.ProbeSwitch;
import com.example.demo.notes.fail.svc.ItemService;
import java.util.List;
import org.springframework.context.ApplicationContext;

/** join — @Transactional 이 없는 서비스도 바깥 트랜잭션에 참여하나 */
public final class JoinLab {

    private JoinLab() {
    }

    public static void run(ApplicationContext ctx) {
        OrderFacade facade = ctx.getBean(OrderFacade.class);
        ItemService items = ctx.getBean(ItemService.class);
        Db db = ctx.getBean(Db.class);

        System.out.println("## (a) 통합 메서드(@Transactional)를 거쳐서 — 서비스 다섯은 @Transactional 없음");
        db.reset();
        ProbeSwitch.on(true);
        System.out.println("      → " + Out.result(() -> facade.placeOrder(Order.normal(1))));
        ProbeSwitch.on(false);

        System.out.println();
        System.out.println("## (b) 같은 ItemService 를 트랜잭션 없이 바로 — 3번째가 중복 키");
        db.reset();
        ProbeSwitch.on(true);
        String r = Out.result(() -> items.saveAll(1, List.of("A", "B", "A"), ItemStyle.NO_CATCH));
        ProbeSwitch.on(false);
        System.out.println("      → " + r);
        System.out.println("      order_item 에 남은 행 = " + db.counts().get("order_item"));

        System.out.println();
        System.out.println("## (c) 같은 실패를 (a)처럼 통합 메서드 안에서");
        db.reset();
        String r2 = Out.result(() -> facade.placeOrder(Order.normal(1).withSkus(List.of("A", "B", "A"))));
        System.out.println("      → " + r2);
        System.out.println("      order_item 에 남은 행 = " + db.counts().get("order_item"));
    }
}
