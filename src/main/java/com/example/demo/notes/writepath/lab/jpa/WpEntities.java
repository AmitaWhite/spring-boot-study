package com.example.demo.notes.writepath.lab.jpa;

import java.time.LocalDateTime;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;
import org.springframework.data.domain.Persistable;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;

/**
 * JPA 로 같은 행을 저장하는 다섯 가지 방법. 행 모양은 다른 실험과 같다(user_id · created_at · payload).
 */
public final class WpEntities {

    private WpEntities() {
    }

    @MappedSuperclass
    public abstract static class Row {
        public long userId;
        @Column(nullable = false)
        public LocalDateTime createdAt;
        @Column(length = 100, nullable = false)
        public String payload;

        void fill(long userId, String payload) {
            this.userId = userId;
            this.createdAt = LocalDateTime.now();
            this.payload = payload;
        }
    }

    /** ① DB 가 번호를 매긴다. INSERT 를 보내야 id 를 알 수 있어서 Hibernate 가 배치를 못 한다. */
    @Entity
    @Table(name = "j_identity")
    public static class Identity extends Row {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        public Long id;
    }

    /** ④ Hibernate 가 UUIDv4 를 만든다. id 가 비어 있어 save() 가 persist 로 간다. */
    @Entity
    @Table(name = "j_uuid_random")
    public static class UuidRandom extends Row {
        @Id
        @GeneratedValue
        @UuidGenerator(style = UuidGenerator.Style.RANDOM)
        public UUID id;
    }

    /** ③ 생성자에서 UUIDv7 을 넣는다. Persistable 이 없으면 save() 가 "이미 있는 행"으로 보고 merge(먼저 SELECT)한다. */
    @Entity
    @Table(name = "j_v7_plain")
    public static class V7Plain extends Row {
        @Id
        public UUID id;
    }

    /** ③ 생성자에서 UUIDv7 + Persistable: "새 행"이라고 알려 줘서 save() 가 persist 로 간다. */
    @Entity
    @Table(name = "j_v7_persistable")
    public static class V7Persistable extends Row implements Persistable<UUID> {
        @Id
        public UUID id;
        @Transient
        boolean isNew = true;

        @Override
        public UUID getId() {
            return id;
        }

        @Override
        public boolean isNew() {
            return isNew;
        }

        @PostPersist
        @PostLoad
        void markNotNew() {
            isNew = false;
        }
    }

    /** ② 앱이 만드는 시간순 BIGINT + Persistable. */
    @Entity
    @Table(name = "j_tsid")
    public static class Tsid extends Row implements Persistable<Long> {
        @Id
        public Long id;
        @Transient
        boolean isNew = true;

        @Override
        public Long getId() {
            return id;
        }

        @Override
        public boolean isNew() {
            return isNew;
        }

        @PostPersist
        @PostLoad
        void markNotNew() {
            isNew = false;
        }
    }
}
