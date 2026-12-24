package com.example.demo.notes.commit;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** 6절 — 주문을 저장하고 메일을 보내는 서비스 두 가지. */
@Service
public class OrderService {

    private final JdbcTemplate jdbc;
    private final FakeMail mail;
    private final ApplicationEventPublisher events;

    public OrderService(JdbcTemplate jdbc, FakeMail mail, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.mail = mail;
        this.events = events;
    }

    /** (가) 메서드 안에서 바로 메일을 보낸다. */
    @Transactional
    public void placeAndMail(String item, boolean pointFails) {
        watchCommit();
        save(item);
        mail.send(item + " 주문 완료");
        afterMail(pointFails);
    }

    /** (나) 이벤트만 남기고, 메일은 커밋 뒤에 리스너가 보낸다. */
    @Transactional
    public void placeWithEvent(String item, boolean pointFails) {
        watchCommit();
        save(item);
        events.publishEvent(new OrderPlaced(item));
        System.out.println("    이벤트 발행 (메일은 아직 안 나감)");
        afterMail(pointFails);
    }

    /** (다) 트랜잭션 없이 이벤트를 발행한다. 리스너는 불릴까. */
    public void placeNoTx(String item) {
        save(item);
        events.publishEvent(new OrderPlaced(item));
        System.out.println("    이벤트 발행 (트랜잭션 없음)");
        System.out.println("    메서드 끝 (return)");
    }

    /** (라) (마) 커밋 뒤 리스너가 mail_log 에 기록을 남긴다. */
    @Transactional
    public void placeAndLog(String item, boolean newTx) {
        watchCommit();
        save(item);
        events.publishEvent(new MailLogged(item, newTx));
        System.out.println("    이벤트 발행");
        System.out.println("    메서드 끝 (return)");
    }

    private void save(String item) {
        jdbc.update("INSERT INTO orders (item, qty, note) VALUES (?, 1, '')", item);
        System.out.println("    INSERT 주문 " + item);
    }

    private void afterMail(boolean pointFails) {
        if (pointFails) {
            System.out.println("    포인트 적립 실패 → 예외");
            throw new IllegalStateException("포인트 적립 실패");
        }
        System.out.println("    메서드 끝 (return)");
    }

    /** 커밋 · 롤백이 실제로 일어나는 순간에 한 줄씩 찍는다. */
    private static void watchCommit() {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void beforeCommit(boolean readOnly) {
                System.out.println("    — 커밋 시작");
            }

            @Override
            public void afterCommit() {
                System.out.println("    — 커밋 끝 (이제 DB에 남는다)");
            }

            @Override
            public void afterCompletion(int status) {
                if (status == STATUS_ROLLED_BACK) {
                    System.out.println("    — 롤백 끝 (주문은 DB에 없다)");
                }
            }
        });
    }
}
