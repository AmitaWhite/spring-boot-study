package com.example.demo.notes.tx.lab;

import org.springframework.transaction.support.TransactionSynchronizationManager;

final class TxNames {

    private TxNames() {
    }

    /** 현재 트랜잭션 이름에서 패키지를 떼어 "클래스.메서드" 만. */
    static String current() {
        String name = TransactionSynchronizationManager.getCurrentTransactionName();
        if (name == null) {
            return "(없음)";
        }
        String[] parts = name.split("\\.");
        return parts.length < 2 ? name : parts[parts.length - 2] + "." + parts[parts.length - 1];
    }
}
