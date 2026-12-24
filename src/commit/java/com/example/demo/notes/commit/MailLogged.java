package com.example.demo.notes.commit;

/**
 * 6절 (라) (마) — 커밋 뒤 리스너가 메일을 보내고 그 기록을 DB(mail_log)에 남긴다.
 * newTx 가 true 면 새 트랜잭션(REQUIRES_NEW)으로 남기는 리스너가 받는다.
 */
public record MailLogged(String item, boolean newTx) {
}
