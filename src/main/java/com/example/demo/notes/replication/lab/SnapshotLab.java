package com.example.demo.notes.replication.lab;

import javax.sql.DataSource;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.demo.notes.replication.common.Rig;

/**
 * 6절 — "조금 기다렸다가 다시 읽으면 되지 않나?" 같은 트랜잭션 안에서라면 안 된다.
 *
 * 레플리카의 readOnly 트랜잭션에서 옛 값을 읽은 뒤, 레플리카가 다 따라잡을 때까지 기다려 같은 트랜잭션에서 다시 읽는다.
 * REPEATABLE READ(MySQL 기본)는 첫 읽기의 스냅숏을 끝까지 쓰고, READ COMMITTED 는 읽을 때마다 새로 찍는다.
 */
@Component
@Profile("replication")
public class SnapshotLab {

    static final int REPS = 10;

    private final Rig rig;
    private final DataSourceTransactionManager tm;

    public SnapshotLab(Rig rig, @Qualifier("replica") DataSource replica) {
        this.rig = rig;
        this.tm = new DataSourceTransactionManager(replica);
    }

    public void run() {
        System.out.println();
        System.out.println("== snapshot — 레플리카 readOnly 트랜잭션에서 기다렸다가 다시 읽으면 (각 " + REPS + "번)");
        System.out.println("   격리 수준          첫 읽기   따라잡은 뒤 같은 트랜잭션   새 트랜잭션");
        print("REPEATABLE READ", TransactionDefinition.ISOLATION_REPEATABLE_READ);
        print("READ COMMITTED", TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    private void print(String name, int isolation) {
        TransactionTemplate tx = new TransactionTemplate(tm);
        tx.setReadOnly(true);
        tx.setIsolationLevel(isolation);
        JdbcTemplate rep = new JdbcTemplate(tm.getDataSource());
        int[] old = new int[3];
        for (int i = 0; i < REPS; i++) {
            long before = rig.src().queryForObject("SELECT v FROM probe WHERE id = 1", Long.class);
            rig.stopApplier();
            rig.src().update("UPDATE probe SET v = ? WHERE id = 1", before + 1);
            long[] seen = tx.execute(st -> {
                long first = rep.queryForObject("SELECT v FROM probe WHERE id = 1", Long.class);
                // 다른 스레드에서 돌린다. 이 스레드에서 부르면 트랜잭션에 묶인 커넥션으로 START REPLICA 가 나가고,
                // 복제 명령은 암묵적 커밋을 일으켜 트랜잭션이 거기서 끝나 버린다.
                Thread helper = Thread.ofVirtual().start(() -> {
                    rig.startApplier();
                    rig.awaitCaughtUp(10);
                });
                try {
                    helper.join();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                long second = rep.queryForObject("SELECT v FROM probe WHERE id = 1", Long.class);
                return new long[] { first, second };
            });
            long third = rep.queryForObject("SELECT v FROM probe WHERE id = 1", Long.class);
            old[0] += seen[0] == before ? 1 : 0;
            old[1] += seen[1] == before ? 1 : 0;
            old[2] += third == before ? 1 : 0;
        }
        System.out.printf("   %-17s  옛 값 %2d   옛 값 %2d                    옛 값 %2d%n", name, old[0], old[1], old[2]);
    }
}
