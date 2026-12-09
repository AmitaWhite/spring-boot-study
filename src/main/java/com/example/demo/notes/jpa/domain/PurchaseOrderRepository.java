package com.example.demo.notes.jpa.domain;

import java.util.List;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface PurchaseOrderRepository extends JpaRepository<PurchaseOrder, Long> {

    /** nplus1 ④: JPQL 은 그대로 두고 "customer 도 같이 가져와" 만 덧붙인다 → Hibernate 가 join 으로 바꾼다. */
    @EntityGraph(attributePaths = "customer")
    @Query("select o from PurchaseOrder o")
    List<PurchaseOrder> findAllWithCustomer();

    @EntityGraph(attributePaths = "lines")
    @Query("select o from PurchaseOrder o")
    List<PurchaseOrder> findAllWithLines();
}
