package com.example.demo.notes.dualwrite.lab;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * version — 두 사람이 같은 상품을 고치면 (HTTP 요청 두 번 사이의 갱신 분실).
 *
 * 관리자 A · B 가 같은 상품 화면을 연다(GET). A 는 가격을, B 는 이름을 고쳐 저장(PUT)한다.
 * A 가 먼저 저장하고, B 는 A 가 저장한 "뒤에" 저장한다. 각 요청은 제 트랜잭션 안에서 정상 커밋된다.
 * 그런데도 A 의 가격 변경이 살아남는가?
 */
@Component
@Profile("dualwrite")
public class VersionLab {

    private static final long ID = 1L;
    private static final int OLD_PRICE = 10_000;
    private static final int A_PRICE = 12_000;
    private static final String OLD_NAME = "원두 1kg";
    private static final String B_NAME = "원두 1kg (에티오피아)";

    /** 화면(폼)이 들고 있다가 저장할 때 보내는 값. */
    record Form(String name, int price, Long version) {}

    @PersistenceContext
    private EntityManager em;

    private final TransactionTemplate tx;

    public VersionLab(TransactionTemplate tx) {
        this.tx = tx;
    }

    public void run() throws Exception {
        System.out.println("\n== version — 두 관리자가 같은 상품 화면을 열고 고치면");
        System.out.printf("   처음: \"%s\" · %,d원. A 는 가격을 %,d 으로, B 는 이름을 바꾼다%n", OLD_NAME, OLD_PRICE, A_PRICE);
        System.out.println("   순서: A 열기 → B 열기 → A 저장 → B 저장 (B 의 폼에는 옛 가격이 들어 있다)");
        System.out.println("  저장 방식                              B 응답   최종 가격   버전   A 의 변경");

        // ① 버전 없음: 폼 전체를 덮어쓴다
        sequential("① 버전 없음 · 폼 전체 덮어쓰기", true, f -> {
            PlainProduct p = em.find(PlainProduct.class, ID);
            p.setName(f.name());
            p.setPrice(f.price());
            return "200";
        });
        // ② @Version 은 있지만, 다시 읽은 엔티티에 폼 값을 복사 (폼의 버전은 안 봄)
        sequential("② @Version + 다시 읽고 복사", false, f -> {
            Product p = em.find(Product.class, ID);
            p.setName(f.name());
            p.setPrice(f.price());
            return "200";
        });
        // ③ 폼의 버전과 지금 버전을 비교 (HTTP 로는 If-Match: "버전")
        sequential("③ @Version + 폼 버전 비교", false, f -> {
            Product p = em.find(Product.class, ID);
            if (!p.getVersion().equals(f.version())) {
                return "412"; // Precondition Failed: If-Match 가 지금 버전과 다르다
            }
            p.setName(f.name());
            p.setPrice(f.price());
            return "200";
        });
        // ④ 폼 값으로 만든 객체를 merge (버전도 폼 값) — Hibernate 가 버전을 비교한다
        sequential("④ @Version + 폼 버전으로 merge", false, f -> {
            Product detached = new Product(ID, f.name(), f.price());
            detached.setVersion(f.version());
            em.merge(detached);
            return "200";
        });
        // ⑤ 바꾼 필드만 보낸다 (PATCH) — B 는 이름만
        sequentialPatch();
        // ⑥ ② 와 같은 코드인데, 두 요청의 트랜잭션이 시간상 겹치면
        overlapping();
    }

    private void reset() {
        tx.executeWithoutResult(s -> {
            em.createQuery("DELETE FROM Product").executeUpdate();
            em.createQuery("DELETE FROM PlainProduct").executeUpdate();
            em.persist(new Product(ID, OLD_NAME, OLD_PRICE));
            em.persist(new PlainProduct(ID, OLD_NAME, OLD_PRICE));
        });
    }

    private Form open(boolean plain) {
        return tx.execute(s -> {
            if (plain) {
                PlainProduct p = em.find(PlainProduct.class, ID);
                return new Form(p.getName(), p.getPrice(), null);
            }
            Product p = em.find(Product.class, ID);
            return new Form(p.getName(), p.getPrice(), p.getVersion());
        });
    }

    private String save(Function<Form, String> handler, Form f) {
        try {
            return tx.execute(s -> {
                String code = handler.apply(f);
                if (!code.equals("200")) {
                    s.setRollbackOnly();
                }
                return code;
            });
        } catch (RuntimeException e) {
            return "409 (" + e.getClass().getSimpleName() + ")";
        }
    }

    private void sequential(String label, boolean plain, Function<Form, String> handler) {
        reset();
        Form a = open(plain);
        Form b = open(plain);
        save(handler, new Form(a.name(), A_PRICE, a.version()));
        String bCode = save(handler, new Form(B_NAME, b.price(), b.version()));
        print(label, bCode, plain);
    }

    private void sequentialPatch() {
        reset();
        Form a = open(false);
        Form b = open(false);
        // 바뀐 필드만 담아 보낸다 — null 이면 그대로 둔다
        save(
                f -> {
                    em.find(Product.class, ID).setPrice(f.price());
                    return "200";
                },
                new Form(null, A_PRICE, a.version()));
        String bCode = save(
                f -> {
                    em.find(Product.class, ID).setName(f.name());
                    return "200";
                },
                new Form(B_NAME, 0, b.version()));
        print("⑤ 바꾼 필드만 보내기 (PATCH)", bCode, false);
    }

    private void overlapping() throws Exception {
        reset();
        CyclicBarrier bothRead = new CyclicBarrier(2);
        CountDownLatch aCommitted = new CountDownLatch(1);
        AtomicReference<String> bCode = new AtomicReference<>();
        Thread a = Thread.ofPlatform().start(() -> {
            save(
                    f -> {
                        Product p = em.find(Product.class, ID);
                        await(bothRead);
                        p.setPrice(A_PRICE);
                        return "200";
                    },
                    null);
            aCommitted.countDown();
        });
        Thread b = Thread.ofPlatform()
                .start(() -> bCode.set(save(
                        f -> {
                            Product p = em.find(Product.class, ID);
                            await(bothRead);
                            try {
                                aCommitted.await(); // A 가 커밋한 뒤에 B 가 쓴다
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                            }
                            p.setName(B_NAME);
                            return "200";
                        },
                        null)));
        a.join();
        b.join();
        print("⑥ ② 와 같은 코드, 트랜잭션이 겹칠 때", bCode.get(), false);
    }

    private void print(String label, String bCode, boolean plain) {
        Object[] r = tx.execute(s -> {
            if (plain) {
                PlainProduct p = em.find(PlainProduct.class, ID);
                return new Object[] {p.getPrice(), "-"};
            }
            Product p = em.find(Product.class, ID);
            return new Object[] {p.getPrice(), String.valueOf(p.getVersion())};
        });
        int price = (int) r[0];
        String kept = price == A_PRICE ? "남음" : "사라짐";
        String code = bCode.length() > 3 ? bCode.substring(0, 3) : bCode;
        System.out.printf("  %s %6s %,11d %6s   %s%n", Text.pad(label, 38), code, price, r[1], kept);
        if (bCode.length() > 3) {
            System.out.println("     └ B 가 받은 예외: " + bCode.substring(5, bCode.length() - 1));
        }
    }

    private static void await(CyclicBarrier b) {
        try {
            b.await();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
