package com.example.demo.practice.tx;

import org.springframework.data.jpa.repository.JpaRepository;

/** OptimisticStock 저장소. (주어진 것 — 고치지 않는다) */
public interface OptimisticStockRepository extends JpaRepository<OptimisticStock, Long> {}
