package com.example.demo.notes.valid.jpa;

import com.example.demo.notes.valid.Phone;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;

/** 11-2: 엔티티 필드에 내 제약을 붙인다. id 는 기본 @GeneratedValue(H2 에서 SEQUENCE) */
@Entity
public class PhoneEntity {

    @Id
    @GeneratedValue
    Long id;

    @Phone
    String phone;

    protected PhoneEntity() {
    }

    public PhoneEntity(String phone) {
        this.phone = phone;
    }
}
