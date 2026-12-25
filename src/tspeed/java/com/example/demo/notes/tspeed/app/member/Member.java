package com.example.demo.notes.tspeed.app.member;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

@Entity
@Table(name = "members")
public class Member {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String email;

    @Column(nullable = false)
    private String name;

    @ManyToOne(fetch = FetchType.LAZY)
    private Team team;

    protected Member() {}

    public Member(String email, String name, Team team) {
        this.email = email;
        this.name = name;
        this.team = team;
        if (team != null) {
            team.getMembers().add(this); // 양쪽을 같이 맞춘다(연관관계 편의 메서드)
        }
    }

    public Long getId() {
        return id;
    }

    public String getEmail() {
        return email;
    }

    public String getName() {
        return name;
    }

    public void changeEmail(String email) {
        this.email = email;
    }

    public void rename(String name) {
        this.name = name;
    }
}
