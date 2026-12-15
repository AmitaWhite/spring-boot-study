package com.example.demo.practice.tx;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** 낙관적 잠금 연습용 재고. */
@Entity
@Table(name = "practice_optimistic_stock")
public class OptimisticStock {

    @Id
    private Long id;

    private int quantity;

    // ── TODO 4-1 ───────────────────────────────────────────────────────────
    // 버전 필드를 하나 더한다: @Version 이 붙은 long 필드 (getter 도).
    // 이게 있으면 Hibernate 는 UPDATE 를 이렇게 보낸다.
    //   update ... set quantity=?, version=? where id=? and version=?   ← 내가 읽은 버전일 때만
    // 바뀐 행이 0 이면 그새 누가 고친 것 → ObjectOptimisticLockingFailureException

    protected OptimisticStock() {
    }

    public OptimisticStock(Long id, int quantity) {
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
}
