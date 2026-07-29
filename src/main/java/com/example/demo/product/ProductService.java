package com.example.demo.product;

import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;

// @Component
@Service
public class ProductService {

    private final ProductRepository productRepository;

    ProductService(ProductRepository productRepository) {
        this.productRepository = productRepository;
    }

    public String getProduct(int productId) {
        return productRepository.getProduct(productId);
    }

    public String getNoteDetails() {
        return productRepository.getNoteProduct();
    }

    public void saveProduct(Product product) {
        productRepository.saveProduct(product);
    }

    public Product getProductDetails(int productId) {
        return productRepository.getProductDetails(productId);
    }
}
