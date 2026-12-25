package com.example.demo.notes.same.data;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import lombok.Data;

/** 7절. 엔티티에 @Data. final 필드가 있어 생성자는 (id, code) 하나뿐이다. */
@Entity
@Data
public class Coupon {
    @Id
    private final Long id;

    private final String code;
    private String owner;
}
