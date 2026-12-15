package com.example.demo.practice.tx;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** 재고. (주어진 것 — 고치지 않는다) */
@Entity
@Table(name = "practice_stock")
public class Stock {

    @Id
    private Long id;

    private int quantity;

    protected Stock() {
    }

    public Stock(Long id, int quantity) {
        this.id = id;
        this.quantity = quantity;
    }

    /** 하나 판다. 남은 게 없으면 false. 자바 객체만 바뀐다 — DB 반영은 커밋 때 JPA 변경 감지가 한다. */
    public boolean decrease() {
        if (quantity <= 0) {
            return false;
        }
        quantity--;
        return true;
    }

    public Long getId() {
        return id;
    }

    public int getQuantity() {
        return quantity;
    }

    public void setQuantity(int quantity) {
        this.quantity = quantity;
    }
}
