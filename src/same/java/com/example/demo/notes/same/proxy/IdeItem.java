package com.example.demo.notes.same.proxy;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import java.util.Objects;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 5-2. IDE 가 만들어 주는 모양 — getClass() 로 타입을 비교한다. */
@Entity
@Getter
@NoArgsConstructor
public class IdeItem {
    @Id
    @GeneratedValue
    private Long id;

    private String name;

    public IdeItem(String name) {
        this.name = name;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        IdeItem other = (IdeItem) o;
        return Objects.equals(id, other.id) && Objects.equals(name, other.name);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, name);
    }
}
