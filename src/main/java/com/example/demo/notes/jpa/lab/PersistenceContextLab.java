package com.example.demo.notes.jpa.lab;

import static com.example.demo.notes.jpa.lab.Out.line;
import static com.example.demo.notes.jpa.lab.Out.lpad;
import static com.example.demo.notes.jpa.lab.Out.pad;

import com.example.demo.notes.jpa.domain.Customer;
import com.example.demo.notes.jpa.domain.IdentityItem;
import com.example.demo.notes.jpa.domain.SequenceItem;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** pc — 영속성 컨텍스트(1차 캐시 · 변경 감지 · 쓰기 지연 · 자동 flush · 준영속). */
@Component
@Profile("jpa")
public class PersistenceContextLab {

    private final LabSupport lab;
    private final Seeder seeder;

    public PersistenceContextLab(LabSupport lab, Seeder seeder) {
        this.lab = lab;
        this.seeder = seeder;
    }

    void run() {
        Out.title("pc — 영속성 컨텍스트");
        long id = seeder.firstCustomerId();

        // (a) 같은 트랜잭션: 두 번째 find 는 1차 캐시에서 꺼낸다
        var a = lab.measure(() -> lab.call(() -> {
            Customer c1 = lab.em.find(Customer.class, id);
            Customer c2 = lab.em.find(Customer.class, id);
            return c1 == c2;
        }));
        line("(a) 한 트랜잭션에서 같은 id 를 find 두 번");
        line("    SQL " + a.sql() + "번, 두 객체 == → " + a.value());

        // (b) 트랜잭션이 다르면 영속성 컨텍스트도 다르다
        var b = lab.measure(() -> {
            Customer c1 = lab.call(() -> lab.em.find(Customer.class, id));
            Customer c2 = lab.call(() -> lab.em.find(Customer.class, id));
            return c1 == c2;
        });
        line("(b) 트랜잭션 두 개에서 한 번씩 find");
        line("    SQL " + b.sql() + "번, 두 객체 == → " + b.value());

        // (c) 변경 감지: save 를 안 불러도 커밋 때 스냅샷과 비교해 UPDATE
        var c = lab.measure(() -> {
            lab.run(() -> lab.em.find(Customer.class, id).changeName("이름-바꿈"));
            return null;
        });
        line("(c) find → 이름만 바꾸고 save 안 함 → 커밋");
        line("    SQL " + c.sql() + "번 (UPDATE " + countUpdates(c.jdbc().sqls()) + "번)");
        Out.sqls(c.jdbc().sqls(), 4);
        line("    다시 읽은 이름 = " + lab.call(() -> lab.em.find(Customer.class, id).getName()));

        // (d) 쓰기 지연: SEQUENCE 는 커밋까지 INSERT 를 미루고, IDENTITY 는 persist 즉시 INSERT
        line("(d) persist 3개 — 커밋 전후에 나간 INSERT 수");
        line("    " + pad("id 전략", 12) + lpad("persist 직후", 14) + lpad("커밋 후", 10) + lpad("그 밖의 SQL", 14));
        writeBehind("SEQUENCE", true);
        writeBehind("IDENTITY", false);

        // (e) JPQL 실행 직전 자동 flush: 쿼리가 아직 안 나간 INSERT 를 못 보면 결과가 틀리므로
        lab.jdbc.update("delete from jpa_sequence_items");
        var e = lab.measure(() -> lab.call(() -> {
            lab.em.persist(new SequenceItem("새 상품", 1000));
            long before = JdbcSpy.inserts();
            Long n = lab.em
                    .createQuery("select count(i) from SequenceItem i", Long.class)
                    .getSingleResult();
            return before + "," + n;
        }));
        String[] ev = e.value().split(",");
        line("(e) persist 1개 → 같은 트랜잭션에서 JPQL count");
        line("    persist 직후 INSERT " + ev[0] + "번, count 결과 = " + ev[1] + " — 실행 순서:");
        Out.sqls(e.jdbc().sqls().stream().filter(s -> !isSequenceCall(s)).toList(), 4);

        // (f) 준영속: 트랜잭션이 끝난 객체는 아무도 지켜보지 않는다
        Customer detached = lab.call(() -> lab.em.find(Customer.class, id));
        var f = lab.measure(() -> {
            detached.changeName("준영속-바꿈");
            lab.run(() -> {}); // 빈 트랜잭션 하나 커밋
            return null;
        });
        String after = lab.call(() -> lab.em.find(Customer.class, id).getName());
        line("(f) 트랜잭션 밖(준영속) 객체의 이름을 바꾸고 다른 트랜잭션 커밋");
        line("    SQL " + f.sql() + "번, DB 이름 = " + after + " (객체는 " + detached.getName() + ")");
        var g = lab.measure(() -> {
            lab.run(() -> lab.em.merge(detached));
            return null;
        });
        line("    merge 하면 → SQL " + g.sql() + "번 (SELECT 후 UPDATE), DB 이름 = "
                + lab.call(() -> lab.em.find(Customer.class, id).getName()));
    }

    private void writeBehind(String label, boolean sequence) {
        long[] mid = new long[2];
        var r = lab.measure(() -> {
            lab.run(() -> {
                for (int i = 0; i < 3; i++) {
                    lab.em.persist(sequence ? new SequenceItem("상품" + i, 1000) : new IdentityItem("상품" + i, 1000));
                }
                mid[0] = JdbcSpy.inserts();
            });
            return null;
        });
        long others = r.jdbc().others();
        String note = others == 0 ? "0" : others + " (시퀀스)";
        line("    " + pad(label, 12) + lpad(mid[0], 14) + lpad(r.jdbc().inserts(), 10) + lpad(note, 14));
    }

    /** MySQL 은 시퀀스가 없어 Hibernate 가 xxx_seq 테이블로 흉내 낸다 */
    private static final java.util.regex.Pattern SEQ_TABLE = java.util.regex.Pattern.compile("_seq\\b");

    static boolean isSequenceCall(String sql) {
        String s = sql.toLowerCase();
        return s.contains("next value")
                || s.contains("nextval")
                || SEQ_TABLE.matcher(s).find();
    }

    private static long countUpdates(java.util.List<String> sqls) {
        return sqls.stream()
                .filter(s -> s.strip().toLowerCase().startsWith("update"))
                .count();
    }
}
