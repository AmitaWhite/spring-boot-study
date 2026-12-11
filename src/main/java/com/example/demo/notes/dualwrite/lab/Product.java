package com.example.demo.notes.dualwrite.lab;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Version;

/** version 실험: @Version 이 있는 상품. */
@Entity
public class Product {

    @Id
    private Long id;
    private String name;
    private int price;

    /** 고칠 때마다 Hibernate 가 1씩 올리고, UPDATE … WHERE version = ? 로 검사한다. */
    @Version
    private Long version;

    protected Product() {
    }

    public Product(Long id, String name, int price) {
        this.id = id;
        this.name = name;
        this.price = price;
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public int getPrice() {
        return price;
    }

    public void setPrice(int price) {
        this.price = price;
    }

    public Long getVersion() {
        return version;
    }

    /** 화면에서 받은 버전을 그대로 넣는다 (detached 객체를 merge 할 때). */
    public void setVersion(Long version) {
        this.version = version;
    }
}
