package com.example.demo.product;

import java.util.HashMap;
import java.util.Map;

import org.springframework.stereotype.Component;
import org.springframework.stereotype.Repository;

// @Component
@Repository
public class ProductRepository {

    private Map<Integer, Product> db = new HashMap<>();
    private int idCounter = 1;

    public String getNoteProduct() {
        return "New Note";
    }

    public void saveProduct(Product product) {
        db.put(idCounter++, product);
    }

    public String getProduct(int productId) {
        return db.get(productId).getName();
    }

    public Product getProductDetails(int productId) {
        return db.get(productId);
    }

}
