package com.example.demo.notes.jpa.domain;

/** nplus1 ⑥: 엔티티 대신 필요한 컬럼만 담는 DTO (select new ...). */
public record OrderCustomerName(Long orderId, String customerName) {
}
