package com.example.demo.notes.same.loop;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderColumn;
import java.util.ArrayList;
import java.util.List;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.ToString;

/** 5-1. Team 과 같고 members 에 @OrderColumn 만 더했다(순서를 저장하는 List). */
@Entity
@Getter
@NoArgsConstructor
@EqualsAndHashCode
@ToString
public class ListTeam {
    @Id
    @GeneratedValue
    private Long id;

    private String name;

    @OneToMany(mappedBy = "team")
    @OrderColumn
    private List<ListMember> members = new ArrayList<>();

    public ListTeam(String name) {
        this.name = name;
    }
}
