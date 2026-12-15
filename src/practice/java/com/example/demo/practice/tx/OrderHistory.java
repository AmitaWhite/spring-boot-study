package com.example.demo.practice.tx;

import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * 6단계: 주문 "시도" 기록. 주문이 실패해도 남아야 한다. (주어진 것)
 *
 * id 를 IDENTITY(DB 자동 증가)가 아니라 UUID 로 둔 이유: H2 에서는 IDENTITY 행을 INSERT 한 트랜잭션이
 * 커밋될 때까지 다른 트랜잭션의 같은 표 INSERT 가 기다린다. 그러면 고치기 전 OrderService 의 주문들이
 * 우연히 한 줄로 서서, 버그가 있는데도 동시 주문 테스트가 통과해 버린다.
 */
@Entity
@Table(name = "practice_order_history")
public class OrderHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID) // 번호를 DB 가 아니라 자바가 만든다
    private UUID id;

    private Long productId;

    private int quantity;

    protected OrderHistory() {
    }

    public OrderHistory(Long productId, int quantity) {
        this.productId = productId;
        this.quantity = quantity;
    }
}
