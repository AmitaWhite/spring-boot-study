package com.example.demo.notes.jpa.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import java.util.ArrayList;
import java.util.List;
import org.hibernate.annotations.FetchMode;
import org.hibernate.annotations.FetchProfile;
import org.hibernate.annotations.FetchProfile.FetchOverride;

/**
 * 주문. ORDER 는 SQL 예약어라 테이블 이름을 jpa_orders 로 둔다.
 *
 * 아래 두 fetch profile 은 nplus1 의 ② 용이다. 세션에서 켜면 그 연관이 "EAGER + 따로 SELECT" 로 바뀐다.
 * 엔티티를 하나 더 만들지 않고도 "@ManyToOne(fetch = EAGER) 를 JPQL 로 조회하면 N+1" 을 재현하려는 장치.
 */
@Entity
@Table(name = "jpa_orders")
@FetchProfile(
        name = PurchaseOrder.EAGER_CUSTOMER,
        fetchOverrides =
                @FetchOverride(
                        entity = PurchaseOrder.class,
                        association = "customer",
                        mode = FetchMode.SELECT,
                        fetch = FetchType.EAGER))
@FetchProfile(
        name = PurchaseOrder.EAGER_LINES,
        fetchOverrides =
                @FetchOverride(
                        entity = PurchaseOrder.class,
                        association = "lines",
                        mode = FetchMode.SELECT,
                        fetch = FetchType.EAGER))
public class PurchaseOrder {

    public static final String EAGER_CUSTOMER = "jpa-order-eager-customer";
    public static final String EAGER_LINES = "jpa-order-eager-lines";

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "jpa_orders_gen")
    @SequenceGenerator(name = "jpa_orders_gen", sequenceName = "jpa_orders_seq", allocationSize = 50)
    private Long id;

    // 기본값(EAGER) 대신 LAZY: 실무에서 ManyToOne 은 거의 항상 LAZY 로 바꿔 둔다
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "customer_id")
    private Customer customer;

    private String status;

    @OneToMany(mappedBy = "order")
    private List<OrderLine> lines = new ArrayList<>();

    protected PurchaseOrder() {}

    public PurchaseOrder(Customer customer, String status) {
        this.customer = customer;
        this.status = status;
    }

    public Long getId() {
        return id;
    }

    public Customer getCustomer() {
        return customer;
    }

    public String getStatus() {
        return status;
    }

    public List<OrderLine> getLines() {
        return lines;
    }
}
