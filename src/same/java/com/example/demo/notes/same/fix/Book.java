package com.example.demo.notes.same.fix;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.ToString;
import org.hibernate.proxy.HibernateProxy;

/** 6절 A. id 기반 equals + 프록시의 실제 클래스 + 클래스 상수 hashCode. 연관은 비교하지 않는다. */
@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@ToString(onlyExplicitlyIncluded = true)
public class Book {
    @Id @GeneratedValue
    @ToString.Include
    private Long id;
    @ToString.Include
    private String title;
    @ManyToOne(fetch = FetchType.LAZY)
    private Shelf shelf;

    public Book(String title, Shelf shelf) {
        this.title = title;
        this.shelf = shelf;
        if (shelf != null) shelf.getBooks().add(this);
    }

    @Override
    public final boolean equals(Object o) {
        if (this == o) return true;
        if (o == null) return false;
        if (realClass(this) != realClass(o)) return false;
        Book other = (Book) o;
        return getId() != null && getId().equals(other.getId());   // id 가 없으면 '다르다'
    }

    @Override
    public final int hashCode() {
        return realClass(this).hashCode();   // persist 전후로 안 바뀐다
    }

    /** 프록시면 프록시가 대신하는 엔티티 클래스. 초기화하지 않는다. */
    static Class<?> realClass(Object o) {
        return o instanceof HibernateProxy p
                ? p.getHibernateLazyInitializer().getPersistentClass()
                : o.getClass();
    }
}
