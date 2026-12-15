package com.example.demo.practice.tx;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface StockRepository extends JpaRepository<Stock, Long> {

    // ── TODO 2 ─────────────────────────────────────────────────────────────
    // "남아 있으면 하나 빼라"를 UPDATE 한 문장으로 DB 에게 시킨다. 값을 읽지 않는다.
    //  - default 와 몸통을 지우고 추상 메서드로 바꾼 뒤 아래 셋을 붙인다
    //      @Modifying(clearAutomatically = true)
    //      @Query("update Stock s set ... where ...")      ← JPQL: 테이블이 아니라 엔티티 이름
    //      파라미터에 @Param("id")
    //  - 돌려주는 int 는 바뀐 행 수다. 1 이면 팔았고, 0 이면 품절.
    default int decreaseIfAvailable(Long id) {
        throw new UnsupportedOperationException("TODO 2: StockRepository.decreaseIfAvailable 을 채우세요");
    }

    // ── TODO 3 ─────────────────────────────────────────────────────────────
    // 읽는 순간 그 행을 잠그는 조회 (SELECT ... FOR UPDATE).
    //  - default 와 몸통을 지우고
    //      @Lock(LockModeType.PESSIMISTIC_WRITE)
    //      @Query("select s from Stock s where s.id = :id")
    //  - 메서드 이름만으로 쿼리를 만들 수 없는 이름이라 @Query 가 꼭 필요하다
    default Optional<Stock> findByIdForUpdate(Long id) {
        throw new UnsupportedOperationException("TODO 3: StockRepository.findByIdForUpdate 를 채우세요");
    }

    // 6단계에서 필요한 메서드는 여기에 직접 더한다 (예: 수량만큼 빼기, 되돌리기)
}
