package com.example.demo.notes.valid.jpa;

import com.example.demo.notes.valid.Inject.UniqueEmail;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;

/** 11-2: 빈을 주입받는 검사기(7절의 @UniqueEmail)를 엔티티에 붙인다 */
@Entity
public class EmailEntity {

    @Id
    @GeneratedValue
    Long id;

    @UniqueEmail
    String email;

    protected EmailEntity() {
    }

    public EmailEntity(String email) {
        this.email = email;
    }
}
