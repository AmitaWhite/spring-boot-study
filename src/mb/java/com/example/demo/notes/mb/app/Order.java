package com.example.demo.notes.mb.app;

import java.util.List;

/** 주문 하나에 주문상품 여럿(1:N). toString 은 items 를 쓰지 않는다. */
public class Order {
    private Long id;
    private String customer;
    private List<OrderItem> items;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getCustomer() {
        return customer;
    }

    public void setCustomer(String customer) {
        this.customer = customer;
    }

    public List<OrderItem> getItems() {
        return items;
    }

    public void setItems(List<OrderItem> items) {
        this.items = items;
    }

    @Override
    public String toString() {
        return "Order#" + id;
    }
}
