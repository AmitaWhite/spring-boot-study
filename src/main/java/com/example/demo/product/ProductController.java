package com.example.demo.product;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

@RestController
public class ProductController {

    private final ProductService productService;

    ProductController(ProductService productService) {
        this.productService = productService;
        System.out.println("ProductController constructor called");
    }

    @GetMapping("/products/{productId}")
    public String getProduct(@PathVariable(value = "productId") int productId) {
        System.out.println("ProductController getProduct called with productId: " + productId);
        return productService.getProduct(productId);
    }

    @GetMapping("/productsDetail/{productId}")
    public Product getProductDetail(@PathVariable(value = "productId") int productId) {

        System.out.println("ProductController getProductDetail called with productId: " + productId);
        return productService.getProductDetails(productId);
    }

    @PostMapping("/products")
    public void saveProduct(@RequestBody Product product) {
        productService.saveProduct(product);
    }

    @GetMapping("/note")
    public String getNote() {
        return productService.getNoteDetails();
    }

}
