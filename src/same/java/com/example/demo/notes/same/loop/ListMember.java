package com.example.demo.notes.same.loop;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.ToString;

/** 5-1. ListTeam 의 반대편. */
@Entity
@Getter
@NoArgsConstructor
@EqualsAndHashCode
@ToString
public class ListMember {
    @Id
    @GeneratedValue
    private Long id;

    private String name;

    @ManyToOne(fetch = FetchType.LAZY)
    private ListTeam team;

    public ListMember(String name, ListTeam team) {
        this.name = name;
        this.team = team;
        team.getMembers().add(this);
    }
}
