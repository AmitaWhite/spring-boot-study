package com.example.demo.practice.tx;

import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 가짜 외부 결제 API. (주어진 것 — 고치지 않는다)
 * 진짜라면 0.3 ~ 1초 걸리는 HTTP 호출이다. 테스트가 확인할 수 있게 두 가지를 기록한다.
 *  - 결제하는 순간 DB 트랜잭션 안이었나 (= 커넥션을 쥐고 있었나)
 *  - 실패하라고 시켰으면 PaymentException
 */
@Component
public class PaymentClient {

    private volatile boolean failNext;
    private volatile Boolean lastCallInTransaction;

    public void pay(Long productId, int quantity) throws PaymentException {
        lastCallInTransaction = TransactionSynchronizationManager.isActualTransactionActive();
        if (failNext) {
            failNext = false;
            throw new PaymentException("카드 한도 초과");
        }
    }

    public void failNext() {
        failNext = true;
    }

    public Boolean lastCallInTransaction() {
        return lastCallInTransaction;
    }

    public void reset() {
        failNext = false;
        lastCallInTransaction = null;
    }
}
