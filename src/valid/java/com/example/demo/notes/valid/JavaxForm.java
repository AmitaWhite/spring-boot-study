package com.example.demo.notes.valid;

/**
 * 10-1: javax 어노테이션(Boot 2 시절 패키지)과 jakarta 어노테이션을 한 DTO 에.
 * 이 레포의 검증기는 jakarta(Hibernate Validator 8)다.
 */
public record JavaxForm(
        @javax.validation.constraints.NotBlank String javaxName,
        @jakarta.validation.constraints.NotBlank String jakartaName) {
}
