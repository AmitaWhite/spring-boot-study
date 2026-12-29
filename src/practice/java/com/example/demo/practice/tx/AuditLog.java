package com.example.demo.practice.tx;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** 5단계: 트랜잭션이 끝난 뒤 "무엇이 남았나"를 세는 로그. (주어진 것) */
@Entity
@Table(name = "practice_audit_log")
public class AuditLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String message;

    protected AuditLog() {}

    public AuditLog(String message) {
        this.message = message;
    }

    public String getMessage() {
        return message;
    }
}
