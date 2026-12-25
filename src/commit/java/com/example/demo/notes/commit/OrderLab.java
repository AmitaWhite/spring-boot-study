package com.example.demo.notes.commit;

import org.springframework.context.ApplicationContext;

/** 6절 — 메일은 커밋보다 먼저 나가나, 뒤에 나가나. */
final class OrderLab {

    private OrderLab() {}

    static void run(Lab lab, ApplicationContext ctx) {
        OrderService svc = ctx.getBean(OrderService.class);
        FakeMail mail = ctx.getBean(FakeMail.class);
        System.out.println("## 6절 · 주문 저장 + 메일 — 메일은 언제 나가나");

        String[][] cases = {
            {"가", "ok", "(가) 메서드 안에서 메일 · 성공"},
            {"가", "fail", "(가) 메서드 안에서 메일 · 메일 뒤에 포인트 적립 실패"},
            {"나", "ok", "(나) 커밋 뒤에 메일 · 성공"},
            {"나", "fail", "(나) 커밋 뒤에 메일 · 메일 뒤에 포인트 적립 실패"},
        };
        for (String[] c : cases) {
            lab.truncate();
            int mailsBefore = mail.sent.get();
            boolean fails = c[1].equals("fail");
            System.out.println("  " + c[2]);
            try {
                if (c[0].equals("가")) {
                    svc.placeAndMail("A-100", fails);
                } else {
                    svc.placeWithEvent("A-100", fails);
                }
            } catch (IllegalStateException e) {
                System.out.println("    호출한 쪽이 받은 예외: " + e.getMessage());
            }
            System.out.printf("    → DB의 주문 %d건 · 나간 메일 %d통%n%n", lab.count(), mail.sent.get() - mailsBefore);
        }

        lab.truncate();
        int mailsBefore = mail.sent.get();
        System.out.println("  (다) 트랜잭션 없이 이벤트 발행 — @TransactionalEventListener 는?");
        svc.placeNoTx("A-100");
        System.out.printf("    → DB의 주문 %d건 · 나간 메일 %d통%n%n", lab.count(), mail.sent.get() - mailsBefore);

        lab.truncate();
        mailsBefore = mail.sent.get();
        System.out.println("  (바) 커밋 뒤 리스너(메일)가 예외를 던지면 — 호출한 쪽은?");
        try {
            svc.placeWithEvent("DOWN-1", false);
            System.out.println("    호출한 쪽: 정상 반환 (예외를 못 받음)");
        } catch (RuntimeException e) {
            System.out.println("    호출한 쪽이 받은 예외: " + e.getMessage());
        }
        System.out.printf("    → DB의 주문 %d건 · 나간 메일 %d통%n%n", lab.count(), mail.sent.get() - mailsBefore);

        for (boolean newTx : new boolean[] {false, true}) {
            lab.truncate();
            lab.jdbc.execute("TRUNCATE TABLE mail_log");
            System.out.println(
                    newTx
                            ? "  (마) 커밋 뒤 리스너가 REQUIRES_NEW 로 mail_log 에 INSERT"
                            : "  (라) 커밋 뒤 리스너가 그냥 mail_log 에 INSERT");
            svc.placeAndLog("A-100", newTx);
            System.out.printf(
                    "    → DB의 주문 %d건 · mail_log %d건%n%n",
                    lab.count(), lab.jdbc.queryForObject("SELECT COUNT(*) FROM mail_log", Integer.class));
        }
    }
}
