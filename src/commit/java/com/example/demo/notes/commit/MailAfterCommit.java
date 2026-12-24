package com.example.demo.notes.commit;

import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 6절 (나) — 커밋이 끝난 뒤에만 메일을 보낸다.
 * {@code @TransactionalEventListener} 의 기본 단계(phase)가 AFTER_COMMIT 이다.
 * 롤백되면 이 메서드는 불리지 않는다.
 * 6-1절 (바): 여기서 던진 예외는 호출한 쪽에 전해지나.
 */
@Component
public class MailAfterCommit {

    private final FakeMail mail;

    public MailAfterCommit(FakeMail mail) {
        this.mail = mail;
    }

    @TransactionalEventListener
    public void on(OrderPlaced e) {
        if (e.item().startsWith("DOWN")) {   // 6-1절 (바): 메일 서버가 죽었다고 치자
            System.out.println("    리스너: 메일 서버 오류 → 예외를 던짐");
            throw new IllegalStateException("메일 서버 연결 실패");
        }
        mail.send(e.item() + " 주문 완료");
    }
}
