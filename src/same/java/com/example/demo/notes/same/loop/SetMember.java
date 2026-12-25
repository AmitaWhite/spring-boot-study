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

/** 5-1. SetTeam 의 반대편. 저장할 때는 주인 쪽(team)만 채운다. */
@Entity
@Getter
@NoArgsConstructor
@EqualsAndHashCode
@ToString
public class SetMember {
    @Id
    @GeneratedValue
    private Long id;

    private String name;

    @ManyToOne(fetch = FetchType.LAZY)
    private SetTeam team;

    public SetMember(String name, SetTeam team) {
        this.name = name;
        this.team = team;
    }
}
