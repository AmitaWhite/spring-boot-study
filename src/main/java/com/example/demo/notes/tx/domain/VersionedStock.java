package com.example.demo.notes.tx.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/**
 * 낙관적 잠금용 재고. @Version 이 붙으면 JPA 는 UPDATE 를 이렇게 보낸다:
 * <pre>update tx_versioned_stock set quantity=?, version=version+1 where id=? and version=?</pre>
 * 읽은 뒤 누가 먼저 바꿨다면 where 에 걸리는 행이 0개 → OptimisticLockException(Spring 에서는 ObjectOptimisticLockingFailureException).
 */
@Entity
@Table(name = "tx_versioned_stock")
public class VersionedStock {

    @Id
    private Long id;

    private int quantity;

    @Version
    private long version;

    protected VersionedStock() {}

    public VersionedStock(Long id, int quantity) {
        this.id = id;
        this.quantity = quantity;
    }

    public boolean decrease() {
        if (quantity <= 0) {
            return false;
        }
        quantity--;
        return true;
    }

    public int getQuantity() {
        return quantity;
    }

    public long getVersion() {
        return version;
    }
}
