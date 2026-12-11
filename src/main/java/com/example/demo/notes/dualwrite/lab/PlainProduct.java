package com.example.demo.notes.dualwrite.lab;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

/** version 실험: 버전 없는 상품. */
@Entity
public class PlainProduct {

    @Id
    private Long id;
    private String name;
    private int price;

    protected PlainProduct() {
    }

    public PlainProduct(Long id, String name, int price) {
        this.id = id;
        this.name = name;
        this.price = price;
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
}
