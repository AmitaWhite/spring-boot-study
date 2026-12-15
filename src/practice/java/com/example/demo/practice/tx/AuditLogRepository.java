package com.example.demo.practice.tx;

import org.springframework.data.jpa.repository.JpaRepository;

/** (주어진 것) */
public interface AuditLogRepository extends JpaRepository<AuditLog, Long> {
}
