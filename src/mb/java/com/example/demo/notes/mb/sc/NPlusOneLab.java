package com.example.demo.notes.mb.sc;

import com.example.demo.notes.mb.app.MbApp;
import com.example.demo.notes.mb.app.Order;
import com.example.demo.notes.mb.app.OrderMapper;
import com.example.demo.notes.mb.app.OrderService;
import com.example.demo.notes.mb.common.Box;
import com.example.demo.notes.mb.common.Counter;
import com.example.demo.notes.mb.common.Text;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * 4절: 주문 100개 + 주문마다 상품 3개. 중첩 select · 조인 · lazy 가 select 를 몇 번 보내나.
 * 경우마다 예열 1회 뒤 reps 회. select 수는 Com_select 증가분이다.
 */
public final class NPlusOneLab {

    private NPlusOneLab() {}

    static void seed() {
        Box.exec(
                "DROP TABLE IF EXISTS order_item",
                "DROP TABLE IF EXISTS orders",
                "CREATE TABLE orders (id BIGINT PRIMARY KEY, customer VARCHAR(30) NOT NULL)",
                "CREATE TABLE order_item (id BIGINT PRIMARY KEY AUTO_INCREMENT, order_id BIGINT NOT NULL, "
                        + "product VARCHAR(30) NOT NULL, qty INT NOT NULL, KEY idx_order (order_id))",
                "SET SESSION cte_max_recursion_depth = 1000",
                "INSERT INTO orders WITH RECURSIVE q(n) AS (SELECT 1 UNION ALL SELECT n + 1 FROM q WHERE n < 100) "
                        + "SELECT n, CONCAT('c', n) FROM q",
                "INSERT INTO order_item (order_id, product, qty) SELECT o.id, CONCAT('p', k.k), k.k FROM orders o "
                        + "CROSS JOIN (SELECT 1 k UNION ALL SELECT 2 UNION ALL SELECT 3) k ORDER BY o.id, k.k");
    }

    record Case(String name, Supplier<String> call) {}

    public static void run(int reps) {
        seed();
        System.out.println("# orders 100행, order_item 300행(주문마다 3개)");
        System.out.println("# 경우마다 예열 1회 뒤 " + reps + "회. select = Com_select 증가분");
        try (Counter cnt = new Counter();
                ConfigurableApplicationContext ctx = MbApp.start(null)) {
            OrderService s = ctx.getBean(OrderService.class);
            List<Case> cases = List.of(
                    new Case("(0) 빈 트랜잭션(기준)", () -> s.read(m -> List.of(), l -> "-")),
                    new Case("(1) 중첩 select", () -> s.read(OrderMapper::findAllNested, NPlusOneLab::summary)),
                    new Case("(2) 조인+resultMap", () -> s.read(OrderMapper::findAllJoin, NPlusOneLab::summary)),
                    new Case("(3) lazy, 목록만", () -> s.read(OrderMapper::findAllLazy, NPlusOneLab::listOnly)),
                    new Case("(4) lazy, 상품까지", () -> s.read(OrderMapper::findAllLazy, NPlusOneLab::summary)),
                    new Case("(5) lazy, 3개만 손댐", () -> s.read(OrderMapper::findAllLazy, NPlusOneLab::firstThree)),
                    new Case("(6) lazy, toString", () -> s.read(OrderMapper::findAllLazy, NPlusOneLab::printed)),
                    new Case("(7) lazy, 트랜잭션 밖", () -> summary(s.readOnly(OrderMapper::findAllLazy))),
                    new Case("(8) 조인+LIMIT 10", () -> s.read(m -> m.findPageJoin(10), NPlusOneLab::summary)));
            System.out.println();
            System.out.println(Text.l("경우", 24) + Text.l("결과", 22) + Text.r("select", 7) + "  ms (" + reps + "회)");
            for (Case c : cases) {
                String result = null;
                List<Long> sel = new ArrayList<>();
                List<Long> ms = new ArrayList<>();
                for (int i = 0; i <= reps; i++) {
                    cnt.start();
                    long t0 = System.nanoTime();
                    try {
                        result = c.call().get();
                    } catch (RuntimeException e) {
                        result = "예외 " + Text.root(e);
                    }
                    long t = (System.nanoTime() - t0) / 100_000;
                    long[] d = cnt.stop();
                    if (i > 0) {
                        sel.add(d[0]);
                        ms.add(t);
                    }
                }
                StringBuilder msText = new StringBuilder();
                for (long t : ms) {
                    msText.append(msText.isEmpty() ? "" : " · ")
                            .append(t / 10)
                            .append('.')
                            .append(t % 10);
                }
                String selText = sel.stream().distinct().count() == 1 ? String.valueOf(sel.get(0)) : sel.toString();
                System.out.println(Text.l(c.name(), 24) + Text.l(result, 22) + Text.r(selText, 7) + "  " + msText);
            }
        }
        System.out.println();
        System.out.println("결과 = 주문 수 / 상품 수 (상품에 손대지 않은 경우는 '주문 n')");
    }

    static String summary(List<Order> l) {
        int items = 0;
        for (Order o : l) {
            items += o.getItems().size();
        }
        return "주문 " + l.size() + " / 상품 " + items;
    }

    /** 주문의 id · customer 만 쓴다 (상품은 안 건드림) */
    static String listOnly(List<Order> l) {
        long n = l.stream()
                .filter(o -> o.getId() != null && o.getCustomer() != null)
                .count();
        return "주문 " + n;
    }

    /** 앞 주문 세 개의 상품만 */
    static String firstThree(List<Order> l) {
        int items = 0;
        for (Order o : l.subList(0, 3)) {
            items += o.getItems().size();
        }
        return "주문 " + l.size() + " / 상품 " + items;
    }

    /** 로그에 찍듯 toString 만 부른다. Order.toString 은 items 를 쓰지 않는다 */
    static String printed(List<Order> l) {
        StringBuilder sb = new StringBuilder();
        for (Order o : l) {
            sb.append(o.toString());
        }
        return "주문 " + l.size() + " (toString)";
    }
}
