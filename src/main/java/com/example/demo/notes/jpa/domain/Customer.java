package com.example.demo.notes.jpa.domain;

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;

/**
 * 고객. 컬렉션 두 개가 둘 다 List(= Hibernate 의 bag)라서 bags 시나리오의 재료가 된다.
 *
 * id 는 SEQUENCE(pooled, 50개씩): persist 때 INSERT 를 미룰 수 있고(쓰기 지연) JDBC 배치도 된다.
 * MySQL 에는 시퀀스가 없어서 Hibernate 가 jpa_customers_seq 테이블로 흉내 낸다.
 */
@Entity
@Table(name = "jpa_customers")
public class Customer {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "jpa_customers_gen")
    @SequenceGenerator(name = "jpa_customers_gen", sequenceName = "jpa_customers_seq", allocationSize = 50)
    private Long id;

    private String name;

    private String grade;

    @OneToMany(mappedBy = "customer")
    private List<PurchaseOrder> orders = new ArrayList<>();

    @OneToMany(mappedBy = "customer")
    private List<Coupon> coupons = new ArrayList<>();

    protected Customer() {
    }

    public Customer(String name, String grade) {
        this.name = name;
        this.grade = grade;
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public void changeName(String name) {
        this.name = name;
    }

    public String getGrade() {
        return grade;
    }

    public List<PurchaseOrder> getOrders() {
        return orders;
    }

    public List<Coupon> getCoupons() {
        return coupons;
    }
}
