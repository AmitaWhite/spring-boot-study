package com.example.demo.notes.jpa.lab;

import static com.example.demo.notes.jpa.lab.Out.line;
import static com.example.demo.notes.jpa.lab.Out.pad;

import com.example.demo.notes.jpa.domain.Customer;
import com.example.demo.notes.jpa.domain.CustomerRepository;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * bulk — JPQL 벌크 UPDATE 는 영속성 컨텍스트를 건너뛰고 DB 에 바로 실행된다.
 * 이미 읽어 둔 엔티티는 옛 값을 그대로 들고 있다(stale).
 */
@Component
@Profile("jpa")
public class BulkLab {

    private final LabSupport lab;
    private final Seeder seeder;
    private final CustomerRepository customers;

    public BulkLab(LabSupport lab, Seeder seeder, CustomerRepository customers) {
        this.lab = lab;
        this.seeder = seeder;
        this.customers = customers;
    }

    void run() {
        Out.title("bulk — 벌크 UPDATE 와 영속성 컨텍스트");
        long id = seeder.firstCustomerId();

        line("① EntityManager: 고객을 읽고 → update Customer set grade='VIP'");
        lab.run(() -> {
            Customer c = lab.em.find(Customer.class, id);
            int n = lab.em
                    .createQuery("update Customer c set c.grade = :g")
                    .setParameter("g", "VIP")
                    .executeUpdate();
            line("  바뀐 행 " + n + "개");
            show("읽어 둔 객체의 grade", c.getGrade(), "");
            var again = lab.measure(() -> lab.em.find(Customer.class, id));
            show(
                    "다시 find (SQL " + again.sql() + "번, 같은 객체 " + (again.value() == c) + ")",
                    again.value().getGrade(),
                    "");
            var jpql = lab.measure(() -> lab.em
                    .createQuery("select c from Customer c where c.id = :id", Customer.class)
                    .setParameter("id", id)
                    .getSingleResult());
            show("JPQL 로 다시 조회 (SQL " + jpql.sql() + "번)", jpql.value().getGrade(), "← DB 를 읽고도 옛 값");
            String db = lab.em
                    .createQuery("select c.grade from Customer c where c.id = :id", String.class)
                    .setParameter("id", id)
                    .getSingleResult();
            show("grade 컬럼만 조회 (스칼라)", db, "← DB 의 실제 값");
            lab.em.clear();
            var cleared = lab.measure(() -> lab.em.find(Customer.class, id));
            show("clear() 후 find (SQL " + cleared.sql() + "번)", cleared.value().getGrade(), "");
        });

        line("② Spring Data @Modifying (clearAutomatically 없음) → 'GOLD'");
        lab.run(() -> {
            Customer c = customers.findById(id).orElseThrow();
            customers.updateAllGrades("GOLD");
            Customer again = customers.findById(id).orElseThrow();
            show("findById 다시 (같은 객체 " + (again == c) + ")", again.getGrade(), "← 옛 값");
        });

        line("③ @Modifying(clearAutomatically = true) → 'SILVER'");
        lab.run(() -> {
            Customer c = customers.findById(id).orElseThrow();
            customers.updateAllGradesAndClear("SILVER");
            Customer again = customers.findById(id).orElseThrow();
            show("findById 다시 (같은 객체 " + (again == c) + ")", again.getGrade(), "");
            show("옛 객체 (em.contains = " + lab.em.contains(c) + ")", c.getGrade(), "← 준영속, 옛 값");
        });

        autoFlush(id);
    }

    /** 벌크 UPDATE 도 실행 직전에 auto flush 는 한다: 미뤄 둔 변경이 먼저 나간다. */
    private void autoFlush(long id) {
        line("④ 이름만 바꾸고(저장 안 함) 바로 벌크 UPDATE 를 실행하면");
        lab.run(() -> {
            Customer c = lab.em.find(Customer.class, id);
            c.changeName("벌크-전-변경");
            var r = lab.measure(() -> lab.em
                    .createQuery("update Customer c set c.grade = 'BRONZE'")
                    .executeUpdate());
            line("  executeUpdate 한 번에 SQL " + r.sql() + "번 — 실행 순서:");
            Out.sqls(r.jdbc().sqls(), 4);
        });
    }

    private static void show(String label, String grade, String note) {
        line("  " + pad(label, 36) + "grade = " + pad(grade, 7) + note);
    }
}
