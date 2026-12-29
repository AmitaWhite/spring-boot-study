package com.example.demo.notes.tx.lab;

import com.example.demo.notes.tx.domain.AuditLog;
import com.example.demo.notes.tx.domain.AuditLogRepository;
import java.io.IOException;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 어떤 예외일 때 롤백되는가. 각 메서드는 저장 하나를 하고 예외를 던진다. */
@Service
@Profile("tx")
public class RollbackLab {

    private final AuditLogRepository logs;

    public RollbackLab(AuditLogRepository logs) {
        this.logs = logs;
    }

    @Transactional
    public void uncheckedException() {
        logs.save(new AuditLog("RuntimeException"));
        throw new IllegalStateException("언체크 예외");
    }

    @Transactional
    public void checkedException() throws IOException {
        logs.save(new AuditLog("IOException(체크 예외)"));
        throw new IOException("체크 예외");
    }

    @Transactional(rollbackFor = Exception.class)
    public void checkedExceptionWithRollbackFor() throws IOException {
        logs.save(new AuditLog("IOException + rollbackFor"));
        throw new IOException("체크 예외");
    }

    @Transactional
    public void exceptionSwallowed() {
        logs.save(new AuditLog("예외를 삼킴"));
        try {
            throw new IllegalStateException("안에서 잡아 버림");
        } catch (IllegalStateException ignored) {
            // 예외를 잡아 로그만 남기고 넘어가는, 흔히 보는 코드
        }
    }
}
