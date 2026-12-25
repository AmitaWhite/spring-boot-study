package com.example.demo.notes.jpa.lab;

import com.example.demo.notes.jpa.domain.Coupon;
import com.example.demo.notes.jpa.domain.Customer;
import com.example.demo.notes.jpa.domain.OrderLine;
import com.example.demo.notes.jpa.domain.PurchaseOrder;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * 기본 데이터: 고객 100명, 고객마다 주문 2건(200), 주문마다 상품 줄 3개(600), 고객마다 쿠폰 2장(200).
 *
 * 시나리오마다 처음 상태에서 시작하도록 매번 지우고 다시 넣는다. 이 시간은 측정에 넣지 않는다.
 */
@Component
@Profile("jpa")
public class Seeder {

    static final int CUSTOMERS = 100;

    private final LabSupport lab;

    public Seeder(LabSupport lab) {
        this.lab = lab;
    }

    void reset() {
        // FK 순서대로 자식부터 지운다
        for (String t : new String[] {
            "jpa_order_lines", "jpa_orders", "jpa_coupons", "jpa_customers", "jpa_identity_items", "jpa_sequence_items"
        }) {
            lab.jdbc.update("delete from " + t);
        }
        lab.run(() -> {
            lab.session().setJdbcBatchSize(50);
            for (int i = 1; i <= CUSTOMERS; i++) {
                Customer c = new Customer("고객-%03d".formatted(i), "BASIC");
                lab.em.persist(c);
                for (int o = 1; o <= 2; o++) {
                    PurchaseOrder order = new PurchaseOrder(c, "PAID");
                    lab.em.persist(order);
                    for (char p = 'A'; p <= 'C'; p++) {
                        lab.em.persist(new OrderLine(order, "상품-" + p, p - 'A' + 1, 1000 * (p - 'A' + 1)));
                    }
                }
                for (int k = 1; k <= 2; k++) {
                    lab.em.persist(new Coupon(c, "쿠폰-" + k));
                }
            }
        });
    }

    long firstCustomerId() {
        return lab.jdbc.queryForObject("select min(id) from jpa_customers", Long.class);
    }

    long firstOrderId() {
        return lab.jdbc.queryForObject("select min(id) from jpa_orders", Long.class);
    }
}
