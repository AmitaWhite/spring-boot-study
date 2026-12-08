package com.example.demo.notes.tx.lab;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.example.demo.notes.tx.domain.AuditLog;
import com.example.demo.notes.tx.domain.AuditLogRepository;

/** 전파(propagation) 실험의 "안쪽" 메서드들. 반드시 다른 빈이어야 프록시를 거친다. */
@Service
@Profile("tx")
public class AuditService {

    private final AuditLogRepository logs;
    private final PoolStats pool;

    public AuditService(AuditLogRepository logs, PoolStats pool) {
        this.logs = logs;
        this.pool = pool;
    }

    @Transactional(propagation = Propagation.REQUIRED)
    public void requiredThenFail(String message) {
        logs.save(new AuditLog(message));
        throw new IllegalStateException("안쪽에서 실패");
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void requiresNew(String message) {
        logs.save(new AuditLog(message));
        logs.flush();
        System.out.printf("    [안쪽] 트랜잭션=%s, 사용 중 커넥션=%d%n",
                TxNames.current(), pool.active());
    }

    /** 위와 같지만 출력 없이 — 커넥션 풀 실험에서 수십 번 불린다. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void requiresNewQuiet(String message) {
        logs.save(new AuditLog(message));
        logs.flush();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void requiresNewThenFail(String message) {
        logs.save(new AuditLog(message));
        throw new IllegalStateException("안쪽(새 트랜잭션)에서 실패");
    }

    @Transactional(propagation = Propagation.NESTED)
    public void nested(String message) {
        logs.save(new AuditLog(message));
    }
}
