package com.example.demo.practice.tx;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** (주어진 것) */
public interface OrderHistoryRepository extends JpaRepository<OrderHistory, UUID> {
}
