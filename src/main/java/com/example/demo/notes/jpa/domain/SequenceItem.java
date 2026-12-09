package com.example.demo.notes.jpa.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;

/**
 * SEQUENCE(pooled, allocationSize 50) id 엔티티 — IdentityItem 과 컬럼이 같고 id 전략만 다르다.
 *
 * 시퀀스를 한 번 부를 때 id 50개를 확보하므로, 1만 행이면 시퀀스 호출은 약 200번이다.
 * id 를 INSERT 전에 알 수 있어서 INSERT 를 flush 때까지 미루고 묶어 보낼 수 있다.
 */
@Entity
@Table(name = "jpa_sequence_items")
public class SequenceItem {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "jpa_sequence_items_gen")
    @SequenceGenerator(name = "jpa_sequence_items_gen", sequenceName = "jpa_sequence_items_seq",
            allocationSize = 50)
    private Long id;

    private String name;

    private int price;

    protected SequenceItem() {
    }

    public SequenceItem(String name, int price) {
        this.name = name;
        this.price = price;
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public int getPrice() {
        return price;
    }
}
