package com.example.demo.notes.cache.app;

import java.io.Serializable;
import java.time.LocalDateTime;

/** products 한 행. MyBatis 가 세터로 채우고, 캐시에는 이 객체가 직렬화되어 들어간다. */
public class Product implements Serializable {

    private Long id;
    private String name;
    private int price;
    private int stock;
    private String category;
    private long version;
    private LocalDateTime updatedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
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

    public int getStock() {
        return stock;
    }

    public void setStock(int stock) {
        this.stock = stock;
    }

    public String getCategory() {
        return category;
    }

    public void setCategory(String category) {
        this.category = category;
    }

    public long getVersion() {
        return version;
    }

    public void setVersion(long version) {
        this.version = version;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }

    @Override
    public String toString() {
        return "Product{id=" + id + ", price=" + price + ", version=" + version + "}";
    }
}
