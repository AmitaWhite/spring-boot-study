package com.example.demo.notes.replication.lab.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/**
 * RoutingLab 이 쓰는 JPA 엔티티. 표는 Schema 가 원본에 만든다.
 * 이름을 RpProduct · rp_product 로 둔 것은 다른 노트의 Product 엔티티와 겹치지 않게 하려는 것.
 */
@Entity
@Table(name = "rp_product")
public class RpProduct {

    @Id
    private Long id;

    private String name;

    private int stock;

    @Version
    private long version;

    protected RpProduct() {
    }

    public RpProduct(Long id, String name, int stock) {
        this.id = id;
        this.name = name;
        this.stock = stock;
    }

    public Long getId() {
        return id;
    }

    public int getStock() {
        return stock;
    }

    public void setStock(int stock) {
        this.stock = stock;
    }

    public long getVersion() {
        return version;
    }
}
