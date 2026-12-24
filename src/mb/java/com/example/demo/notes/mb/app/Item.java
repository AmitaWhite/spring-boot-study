package com.example.demo.notes.mb.app;

/** 대량 insert 용 행. id 는 DB 의 AUTO_INCREMENT 가 정한다(useGeneratedKeys 로 채워지나 본다). */
public class Item {
    private Long id;
    private long orderNo;
    private String name;
    private int price;
    private int qty;

    public Item() {
    }

    public Item(long orderNo, String name, int price, int qty) {
        this.orderNo = orderNo;
        this.name = name;
        this.price = price;
        this.qty = qty;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public long getOrderNo() {
        return orderNo;
    }

    public String getName() {
        return name;
    }

    public int getPrice() {
        return price;
    }

    public int getQty() {
        return qty;
    }
}
