package com.example.demo.notes.valid;

import static java.lang.annotation.ElementType.FIELD;
import static java.lang.annotation.ElementType.PARAMETER;
import static java.lang.annotation.ElementType.TYPE_USE;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;

/**
 * 이 노트의 주인공(1절). 휴대폰 번호 형식만 본다 — 비었는지(필수)는 @NotBlank 가 맡는다(3절).
 * message · groups · payload 셋은 Bean Validation 이 요구하는 필수 요소다. allowHyphen 은 내가 더한 속성.
 */
@Documented
@Constraint(validatedBy = PhoneValidator.class)
@Target({FIELD, PARAMETER, TYPE_USE})
@Retention(RUNTIME)
public @interface Phone {

    String message() default "{validation.phone}";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    /** false 면 숫자만(01012345678) 받는다 */
    boolean allowHyphen() default true;
}
