package com.example.demo.notes.fail;

import org.springframework.transaction.interceptor.TransactionAspectSupport;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** 서비스 안에서 "지금 트랜잭션 안인가, 어느 트랜잭션인가"를 찍는다. join 실험에서만 켠다. */
public final class Probe {

    static volatile boolean on;

    private Probe() {
    }

    public static void here(String who) {
        if (!on) {
            return;
        }
        boolean active = TransactionSynchronizationManager.isActualTransactionActive();
        String name = TransactionSynchronizationManager.getCurrentTransactionName();
        System.out.printf("      %-22s 트랜잭션=%-5s 이름=%s%n",
                who, active, name == null ? "-" : shortName(name));
    }

    /** 지금 트랜잭션에 rollback-only 표시가 있나 */
    public static boolean rollbackOnly() {
        return TransactionAspectSupport.currentTransactionStatus().isRollbackOnly();
    }

    static String shortName(String name) {
        int dot = name.lastIndexOf('.', name.lastIndexOf('.') - 1);
        return dot < 0 ? name : name.substring(dot + 1);
    }
}
