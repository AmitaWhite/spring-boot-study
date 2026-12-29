package com.example.demo.notes.tx.domain;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface StockRepository extends JpaRepository<Stock, Long> {

    /** ④ 비관적 FOR UPDATE 에서 쓴다. select ... for update — 읽는 순간 그 행을 잠근다(비관적 잠금). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Stock s where s.id = :id")
    Optional<Stock> findByIdForUpdate(@Param("id") Long id);

    /** ⑥ 원자적 UPDATE 에서 쓴다. 읽지 않고 DB 에게 "남아 있으면 하나 빼라"를 한 문장으로 시킨다. 바뀐 행 수(0 또는 1)를 돌려준다. */
    @Modifying(clearAutomatically = true)
    @Query("update Stock s set s.quantity = s.quantity - 1 where s.id = :id and s.quantity > 0")
    int decreaseIfAvailable(@Param("id") Long id);
}
