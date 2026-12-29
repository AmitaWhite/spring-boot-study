package com.example.demo.notes.tx.lab;

import com.example.demo.notes.tx.domain.AuditLog;
import com.example.demo.notes.tx.domain.AuditLogRepository;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 전파 실험의 "바깥" 메서드들. "안쪽" 메서드는 다른 빈인 AuditService 에 있다. */
@Service
@Profile("tx")
public class PropagationLab {

    private final AuditLogRepository logs;
    private final AuditService inner;
    private final PoolStats pool;

    public PropagationLab(AuditLogRepository logs, AuditService inner, PoolStats pool) {
        this.logs = logs;
        this.inner = inner;
        this.pool = pool;
    }

    /** REQUIRED 안쪽이 던진 예외를 바깥이 잡고 "없던 일"로 하면 어떻게 되는지 본다(study.md 장면 5 ①번). */
    @Transactional
    public void requiredInnerFailsOuterCatches() {
        logs.save(new AuditLog("바깥: 주문 저장"));
        try {
            inner.requiredThenFail("안쪽: 포인트 적립");
        } catch (IllegalStateException e) {
            System.out.println("    바깥이 catch: " + e.getMessage());
            System.out.println("    현재 트랜잭션 rollback-only = " + currentRollbackOnly());
        }
        System.out.println("    바깥 메서드 정상 종료 → 프록시가 커밋 시도");
    }

    /** REQUIRES_NEW 안쪽이 실패하고 바깥이 그 예외를 잡으면 어떻게 되는지 본다(study.md 장면 5 ②번). */
    @Transactional
    public void requiresNewInnerFailsOuterCatches() {
        logs.save(new AuditLog("바깥: 주문 저장"));
        try {
            inner.requiresNewThenFail("안쪽: 알림 기록");
        } catch (IllegalStateException e) {
            System.out.println("    바깥이 catch: " + e.getMessage());
            System.out.println("    현재 트랜잭션 rollback-only = " + currentRollbackOnly());
        }
    }

    /** 감사 로그를 REQUIRES_NEW 로 먼저 커밋한 뒤 바깥이 실패하면, 무엇이 남는지 본다. */
    @Transactional
    public void auditThenOuterFails() {
        logs.save(new AuditLog("바깥: 주문 저장"));
        System.out.printf("    [바깥] 트랜잭션=%s, 사용 중 커넥션=%d%n", TxNames.current(), pool.active());
        inner.requiresNew("안쪽: 감사 로그(시도 기록)");
        throw new IllegalStateException("바깥에서 실패");
    }

    @Transactional
    public void nested() {
        logs.save(new AuditLog("바깥: 주문 저장"));
        inner.nested("안쪽: NESTED");
    }

    private static boolean currentRollbackOnly() {
        return org.springframework.transaction.interceptor.TransactionAspectSupport.currentTransactionStatus()
                .isRollbackOnly();
    }
}
