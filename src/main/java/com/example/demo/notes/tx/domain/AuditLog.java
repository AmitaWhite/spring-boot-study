package com.example.demo.notes.tx.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** 전파 · 롤백 실험에서 "무엇이 남았나"를 세는 용도의 한 줄짜리 기록. */
@Entity
@Table(name = "tx_audit_log")
public class AuditLog {

    @Id
    @GeneratedValue
    private Long id;

    private String message;

    protected AuditLog() {
    }

    public AuditLog(String message) {
        this.message = message;
    }

    public String getMessage() {
        return message;
    }
}
