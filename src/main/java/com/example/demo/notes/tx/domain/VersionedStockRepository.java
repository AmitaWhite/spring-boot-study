package com.example.demo.notes.tx.domain;

import org.springframework.data.jpa.repository.JpaRepository;

public interface VersionedStockRepository extends JpaRepository<VersionedStock, Long> {
}
