package com.example.demo.notes.commit;

/** 주문이 들어왔다는 사건. 6절 (나)에서 메일을 커밋 뒤로 미루는 데 쓴다. */
public record OrderPlaced(String item) {
}
