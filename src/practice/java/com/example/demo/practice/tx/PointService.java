package com.example.demo.practice.tx;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 5단계 · study.md 장면 5(안쪽 실패를 바깥에서 잡으면)의 안쪽 서비스. 포인트 적립을 기록하고 실패한다. (주어진 것) */
@Service
public class PointService {

    private final AuditLogRepository logs;

    public PointService(AuditLogRepository logs) {
        this.logs = logs;
    }

    @Transactional // 기본 전파 REQUIRED: 바깥 트랜잭션이 있으면 거기에 참여
    public void earnThenFail() {
        logs.save(new AuditLog("포인트 적립"));
        throw new IllegalStateException("포인트 적립 실패");
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW) // 바깥을 잠시 멈추고 새 트랜잭션
    public void earnThenFailInNewTx() {
        logs.save(new AuditLog("포인트 적립"));
        throw new IllegalStateException("포인트 적립 실패");
    }
}
