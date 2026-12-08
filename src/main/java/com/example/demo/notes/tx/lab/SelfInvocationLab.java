package com.example.demo.notes.tx.lab;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.example.demo.notes.tx.domain.AuditLog;
import com.example.demo.notes.tx.domain.AuditLogRepository;

/** 같은 클래스 안에서 this.메서드() 로 부르면 @Transactional 이 무시된다. */
@Service
@Profile("tx")
public class SelfInvocationLab {

    private final AuditLogRepository logs;

    public SelfInvocationLab(AuditLogRepository logs) {
        this.logs = logs;
    }

    /** 트랜잭션 없는 메서드가 같은 객체의 @Transactional 메서드를 부른다. */
    public void outer(String message) {
        inner(message);              // = this.inner(...) — 프록시를 거치지 않는다
    }

    @Transactional
    public void inner(String message) {
        System.out.println("    inner 안: 트랜잭션 활성=" + TransactionSynchronizationManager.isActualTransactionActive());
        logs.save(new AuditLog(message));
        throw new IllegalStateException("inner 실패");
    }
}
