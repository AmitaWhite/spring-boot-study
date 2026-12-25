package com.example.demo.notes.same.gen;

import lombok.Builder;
import lombok.Getter;

/** 7절. @Builder 만 붙였다 — 생성자는 어떤 모양인가. */
@Builder
@Getter
public class Built {
    private Long id;
    private String name;
}
