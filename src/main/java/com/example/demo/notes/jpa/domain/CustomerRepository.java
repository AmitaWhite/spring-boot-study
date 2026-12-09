package com.example.demo.notes.jpa.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CustomerRepository extends JpaRepository<Customer, Long> {

    /** paging ④: 엔티티 그래프로 컬렉션을 가져오면서 Pageable — fetch join + 페이징과 같은 문제가 난다. */
    @EntityGraph(attributePaths = "orders")
    @Query("select c from Customer c")
    Page<Customer> findPageWithOrders(Pageable pageable);

    /** bulk: DB 만 바꾸고 영속성 컨텍스트는 그대로 둔다 → 이미 읽은 엔티티는 옛 값. */
    @Modifying
    @Query("update Customer c set c.grade = :grade")
    int updateAllGrades(@Param("grade") String grade);

    /** bulk: 실행 뒤 영속성 컨텍스트를 비운다 → 다음 조회가 DB 에서 새로 읽는다. */
    @Modifying(clearAutomatically = true)
    @Query("update Customer c set c.grade = :grade")
    int updateAllGradesAndClear(@Param("grade") String grade);
}
