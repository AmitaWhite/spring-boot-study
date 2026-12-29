package com.example.demo.practice.tx;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 5단계 · study.md 장면 5(안쪽 실패를 바깥에서 잡으면)의 바깥 서비스. 주문을 저장하고, 포인트 적립 실패는 catch 해서 "주문은 살리려" 한다. (주어진 것) */
@Service
public class OrderLab {

    private final AuditLogRepository logs;
    private final PointService points;

    public OrderLab(AuditLogRepository logs, PointService points) {
        this.logs = logs;
        this.points = points;
    }

    @Transactional
    public void placeOrder() {
        logs.save(new AuditLog("주문 저장"));
        try {
            points.earnThenFail();
        } catch (IllegalStateException e) {
            // 포인트 적립은 실패해도 주문은 살리자
        }
    }

    @Transactional
    public void placeOrderWithNewTxPoint() {
        logs.save(new AuditLog("주문 저장"));
        try {
            points.earnThenFailInNewTx();
        } catch (IllegalStateException e) {
            // 포인트 적립은 실패해도 주문은 살리자
        }
    }
}
