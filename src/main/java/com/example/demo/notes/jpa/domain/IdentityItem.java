package com.example.demo.notes.jpa.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * IDENTITY(auto_increment) id 엔티티 — batch · pc 시나리오의 비교 대상.
 *
 * id 를 DB 가 INSERT 할 때 정하므로, Hibernate 는 persist 하는 즉시 INSERT 를 실행해 id 를 받아 와야 한다.
 * 그래서 INSERT 를 모아 둘 수 없고, JDBC 배치도 쓰지 않는다.
 */
@Entity
@Table(name = "jpa_identity_items")
public class IdentityItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String name;

    private int price;

    protected IdentityItem() {
    }

    public IdentityItem(String name, int price) {
        this.name = name;
        this.price = price;
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public int getPrice() {
        return price;
    }
}
