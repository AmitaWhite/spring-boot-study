package com.example.demo.notes.tx.domain;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AuditLogRepository extends JpaRepository<AuditLog, Long> {

    default List<String> messages() {
        return findAll().stream().map(AuditLog::getMessage).toList();
    }
}
