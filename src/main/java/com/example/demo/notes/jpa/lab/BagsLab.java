package com.example.demo.notes.jpa.lab;

import static com.example.demo.notes.jpa.lab.Out.line;
import static com.example.demo.notes.jpa.lab.Out.lpad;
import static com.example.demo.notes.jpa.lab.Out.pad;

import com.example.demo.notes.jpa.domain.Coupon;
import com.example.demo.notes.jpa.domain.Customer;
import com.example.demo.notes.jpa.domain.CustomerSetView;
import com.example.demo.notes.jpa.domain.PurchaseOrder;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * bags — List(순서도 중복 규칙도 없는 bag) 컬렉션 두 개를 한 번에 fetch join 할 수 없다.
 *
 * 조인 결과 행 = 고객 × 주문 × 쿠폰. bag 은 "같은 원소가 여러 번" 이 정상일 수 있어서, Hibernate 는
 * 곱집합 때문에 생긴 중복인지 진짜 중복인지 구분할 수 없다 → 아예 거부한다.
 * Set 은 중복을 버리면 되니 허용되지만, DB 가 돌려주는 행이 곱으로 불어나는 건 그대로다.
 */
@Component
@Profile("jpa")
public class BagsLab {

    private final LabSupport lab;

    public BagsLab(LabSupport lab) {
        this.lab = lab;
    }

    void run() {
        Out.title("bags — 컬렉션 두 개를 한 번에 fetch join (ms 는 중앙값 5회)");

        line("① List 두 개 (Customer.orders + Customer.coupons)");
        try {
            lab.call(() -> lab.em
                    .createQuery("select c from Customer c join fetch c.orders join fetch c.coupons", Customer.class)
                    .getResultList());
            line("  예외 없음");
        } catch (RuntimeException e) {
            Throwable t = e;
            while (t != null) {
                line("  " + (t == e ? "" : "← 원인 ") + t.getClass().getName());
                if (t.getCause() == null || t.getCause() == t) {
                    Out.wrap(Out.firstLine(t.getMessage()));
                    break;
                }
                t = t.getCause();
            }
        }

        Out.blank();
        line("고객 100명 · 주문 200 · 상품 줄 600 · 쿠폰 200 을 전부 메모리로");
        table();

        Out.blank();
        line("쿠폰을 고객당 10장으로 늘리면 (롤백할 트랜잭션 안에서 800장 추가)");
        lab.tx.executeWithoutResult(status -> {
            List<Customer> all = lab.em
                    .createQuery("select c from Customer c", Customer.class)
                    .getResultList();
            for (Customer c : all) {
                for (int k = 3; k <= 10; k++) {
                    lab.em.persist(new Coupon(c, "쿠폰-" + k));
                }
            }
            lab.em.flush();
            table();
            status.setRollbackOnly(); // 추가한 쿠폰은 남기지 않는다
        });
    }

    private void table() {
        line("  " + pad("방식", 34) + lpad("SQL", 5) + lpad("읽은 행", 9) + lpad("고객", 6) + lpad("ms", 7));
        row(
                "② Set 두 개 fetch join",
                () -> setView("select c from CustomerSetView c join fetch c.orders join fetch c.coupons"));
        row(
                "③ ②+상품 줄 (Set·List·Set)",
                () -> setView(
                        "select c from CustomerSetView c join fetch c.orders o join fetch o.lines join fetch c.coupons"));
        row("④ 나눠서 fetch join 세 번 (List)", () -> {
            List<Customer> cs = lab.em
                    .createQuery("select c from Customer c join fetch c.orders", Customer.class)
                    .getResultList();
            lab.em
                    .createQuery(
                            "select o from PurchaseOrder o join fetch o.lines where o.customer in :cs",
                            PurchaseOrder.class)
                    .setParameter("cs", cs)
                    .getResultList();
            lab.em
                    .createQuery("select c from Customer c join fetch c.coupons where c in :cs", Customer.class)
                    .setParameter("cs", cs)
                    .getResultList();
            return touch(cs);
        });
        row("⑤ fetch join 없이 배치 페치 100", () -> {
            lab.session().setFetchBatchSize(100);
            return touch(lab.em
                    .createQuery("select c from Customer c", Customer.class)
                    .getResultList());
        });
    }

    /** 바깥이 트랜잭션이면 그 안에서(쿠폰 10장 데이터), 아니면 새 트랜잭션에서 잰다. 매번 컨텍스트를 비운다. */
    private void row(String label, Supplier<Integer> work) {
        var r = lab.measureMedian(
                5,
                () -> lab.call(() -> {
                    lab.em.clear();
                    return work.get();
                }));
        line("  " + pad(label, 34) + lpad(r.sql(), 5) + lpad(r.jdbc().rows(), 9) + lpad(r.value(), 6)
                + lpad(Out.ms(r.ms()), 7));
    }

    private int setView(String jpql) {
        List<CustomerSetView> cs =
                lab.em.createQuery(jpql, CustomerSetView.class).getResultList();
        for (CustomerSetView c : cs) {
            c.getOrders().size(); // fetch join 으로 이미 채워져 있어 SQL 이 더 안 나간다
            c.getCoupons().size();
        }
        return cs.size();
    }

    /** 컬렉션을 모두 건드려 초기화한다 (④는 이미 채워져 있어 SQL 이 더 안 나간다). */
    private static int touch(List<Customer> cs) {
        for (Customer c : cs) {
            for (PurchaseOrder o : c.getOrders()) {
                o.getLines().size();
            }
            c.getCoupons().size();
        }
        return cs.size();
    }
}
