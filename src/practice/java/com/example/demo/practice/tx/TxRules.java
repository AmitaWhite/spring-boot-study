package com.example.demo.practice.tx;

import java.io.IOException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 5단계: study.md 장면 3(자기 호출) · 장면 4(어떤 예외에서 롤백되나)의 규칙을 코드로 확인하는 대상. (주어진 것 — 고치지 않는다. 테스트의 예측만 채운다)
 * 메서드마다 로그를 한 줄 저장한 뒤 예외를 던진다. 끝나고 로그가 남았는지가 문제다.
 */
@Service
public class TxRules {

    private final AuditLogRepository logs;

    public TxRules(AuditLogRepository logs) {
        this.logs = logs;
    }

    // ── study.md 장면 3: 자기 호출 ──
    public void outer(String message) {
        inner(message); // 같은 객체 안에서 부른다: this.inner(...) 와 같다
    }

    @Transactional
    public void inner(String message) {
        logs.save(new AuditLog(message));
        throw new IllegalStateException("inner 실패");
    }

    // ── study.md 장면 4: 어떤 예외에서 롤백되나 ──
    @Transactional
    public void unchecked() {
        logs.save(new AuditLog("언체크 예외"));
        throw new IllegalStateException("언체크 예외");
    }

    @Transactional
    public void checked() throws IOException {
        logs.save(new AuditLog("체크 예외"));
        throw new IOException("체크 예외");
    }

    @Transactional(rollbackFor = Exception.class)
    public void checkedWithRollbackFor() throws IOException {
        logs.save(new AuditLog("체크 예외 + rollbackFor"));
        throw new IOException("체크 예외");
    }

    @Transactional
    public void swallowed() {
        logs.save(new AuditLog("예외를 삼킴"));
        try {
            throw new IllegalStateException("삼킬 예외");
        } catch (IllegalStateException e) {
            // 예외를 잡고 아무것도 하지 않는다
        }
    }
}
