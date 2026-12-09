package com.example.demo.notes.jpa.lab;

import static com.example.demo.notes.jpa.lab.Out.line;

import java.util.function.Supplier;

import org.hibernate.Hibernate;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import com.example.demo.notes.jpa.domain.PurchaseOrder;

/**
 * lazyinit — 트랜잭션(= 영속성 컨텍스트 = 커넥션)이 끝난 뒤에 LAZY 연관을 건드리면.
 * 프록시 · 지연 컬렉션은 "나를 채워 줄 세션"을 기억하는데, 그 세션이 이미 닫혔다.
 */
@Component
@Profile("jpa")
public class LazyInitLab {

    private final LabSupport lab;
    private final Seeder seeder;

    public LazyInitLab(LabSupport lab, Seeder seeder) {
        this.lab = lab;
        this.seeder = seeder;
    }

    void run() {
        Out.title("lazyinit — 트랜잭션이 끝난 뒤 LAZY 연관 읽기");
        long id = seeder.firstOrderId();
        PurchaseOrder order = lab.call(() -> lab.em.find(PurchaseOrder.class, id));
        line("트랜잭션 안에서 주문을 find 하고 트랜잭션 종료. 그 뒤에:");
        line("  초기화됐나? lines = " + Hibernate.isInitialized(order.getLines()) + ", customer = "
                + Hibernate.isInitialized(order.getCustomer()));

        attempt("order.getLines().size()", () -> order.getLines().size());
        attempt("order.getCustomer().getName()", () -> order.getCustomer().getName());
        attempt("order.getCustomer().getId()", () -> order.getCustomer().getId());
    }

    private void attempt(String expr, Supplier<Object> s) {
        line(expr);
        try {
            Object v = s.get();
            line("  → 예외 없음, 값 = " + v + " (프록시가 id 는 이미 들고 있다)");
        } catch (RuntimeException e) {
            line("  → " + e.getClass().getName());
            Out.wrap(Out.firstLine(e.getMessage()));
        }
    }
}
