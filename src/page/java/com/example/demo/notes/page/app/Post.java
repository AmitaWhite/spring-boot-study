package com.example.demo.notes.page.app;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;

/** posts 한 행. 열 이름은 Spring Boot 기본 이름 규칙(boardId → board_id)으로 맞는다. 읽기만 한다. */
@Entity
@Table(name = "posts")
public class Post {

    @Id
    private Long id;

    private Integer boardId;
    private Integer authorId;
    private String title;
    private String content;
    private LocalDateTime createdAt;

    protected Post() {}

    public Long getId() {
        return id;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
