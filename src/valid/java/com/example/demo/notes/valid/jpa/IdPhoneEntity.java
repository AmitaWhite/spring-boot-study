package com.example.demo.notes.valid.jpa;

import com.example.demo.notes.valid.Phone;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;

/** 11-2: PhoneEntity 와 같고 id 만 IDENTITY(INSERT 를 해야 id 를 안다) */
@Entity
public class IdPhoneEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;

    @Phone
    String phone;

    protected IdPhoneEntity() {
    }

    public IdPhoneEntity(String phone) {
        this.phone = phone;
    }
}
