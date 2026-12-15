package com.example.demo.practice.tx;

import org.springframework.data.jpa.repository.JpaRepository;

/** (주어진 것 — 고치지 않는다) */
public interface OptimisticStockRepository extends JpaRepository<OptimisticStock, Long> {
}
