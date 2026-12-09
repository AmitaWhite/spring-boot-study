package com.example.demo.notes.jpa.domain;

import java.util.LinkedHashSet;
import java.util.Set;

import org.hibernate.annotations.Immutable;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;

/**
 * bags 시나리오 전용: 같은 jpa_customers 테이블을 컬렉션만 Set 으로 바꿔 읽는 읽기 전용 엔티티.
 *
 * Customer 의 컬렉션을 Set 으로 바꾸면 다른 시나리오(List 기준)가 흔들리므로 따로 둔다.
 * mappedBy 는 PurchaseOrder.customer(→ Customer)를 가리켜야 해서 못 쓰고,
 * 대신 자식 테이블의 FK 컬럼(customer_id)을 @JoinColumn 으로 직접 지정한다. 쓰기는 막는다.
 */
@Entity
@Immutable
@Table(name = "jpa_customers")
public class CustomerSetView {

    @Id
    private Long id;

    private String name;

    @OneToMany
    @JoinColumn(name = "customer_id", insertable = false, updatable = false)
    private Set<PurchaseOrder> orders = new LinkedHashSet<>();

    @OneToMany
    @JoinColumn(name = "customer_id", insertable = false, updatable = false)
    private Set<Coupon> coupons = new LinkedHashSet<>();

    protected CustomerSetView() {
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public Set<PurchaseOrder> getOrders() {
        return orders;
    }

    public Set<Coupon> getCoupons() {
        return coupons;
    }
}
