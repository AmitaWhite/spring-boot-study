package com.example.demo.notes.fail.sc;

import com.example.demo.notes.fail.Db;
import com.example.demo.notes.fail.Order.ItemStyle;
import com.example.demo.notes.fail.svc.ItemService;
import java.util.List;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.support.TransactionTemplate;

/** loop — 상품 5건 중 3번째가 중복. 실패를 어디서 잡느냐에 따라 몇 행이 남나 */
public final class LoopLab {

    private LoopLab() {
    }

    public static void run(ApplicationContext ctx) {
        ItemService items = ctx.getBean(ItemService.class);
        Db db = ctx.getBean(Db.class);
        TransactionTemplate tx = ctx.getBean(TransactionTemplate.class);
        List<String> skus = List.of("A", "B", "A", "C", "D");

        System.out.println("## 트랜잭션 하나 안에서 saveAll(A, B, A, C, D) → 커밋 시도");
        for (ItemStyle style : ItemStyle.values()) {
            db.reset();
            System.out.println("   " + style);
            String result;
            try {
                Boolean ok = tx.execute(s -> items.saveAll(1, skus, style));
                result = "돌려준 값 " + ok + ", 커밋 예외 없음";
            } catch (RuntimeException e) {
                result = e.getClass().getSimpleName() + ", 롤백됨";
            }
            List<String> left = db.jdbc().queryForList(
                    "SELECT sku FROM order_item ORDER BY sku", String.class);
            System.out.println("      → " + result + ", 남은 행 " + left.size() + " " + left);
        }
    }
}
