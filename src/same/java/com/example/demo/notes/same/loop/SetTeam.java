package com.example.demo.notes.same.loop;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import java.util.HashSet;
import java.util.Set;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.ToString;

/** 5-1. Team 과 같고 members 만 Set. */
@Entity
@Getter
@NoArgsConstructor
@EqualsAndHashCode
@ToString
public class SetTeam {
    @Id
    @GeneratedValue
    private Long id;

    private String name;

    @OneToMany(mappedBy = "team")
    private Set<SetMember> members = new HashSet<>();

    public SetTeam(String name) {
        this.name = name;
    }
}
