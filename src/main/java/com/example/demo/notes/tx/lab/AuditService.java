package com.example.demo.notes.tx.lab;

import com.example.demo.notes.tx.domain.AuditLog;
import com.example.demo.notes.tx.domain.AuditLogRepository;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 전파(propagation) 실험의 "안쪽" 메서드들. 바깥(PropagationLab · PoolLab)과 다른 빈이어야 프록시를 거쳐 전파 설정이 걸린다. */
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
        System.out.printf("    [안쪽] 트랜잭션=%s, 사용 중 커넥션=%d%n", TxNames.current(), pool.active());
    }

    /** 위 requiresNew 와 같은 일을 출력 없이 한다. 커넥션 풀 실험에서 수십 번 불려 출력이 너무 많아지기 때문이다. */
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
