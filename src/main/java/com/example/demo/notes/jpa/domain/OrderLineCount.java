package com.example.demo.notes.jpa.domain;

/** nplus1 ⑥: 주문별 상품 줄 수를 DB 에서 세어 받는 DTO. */
public record OrderLineCount(Long orderId, Long lineCount) {
}
