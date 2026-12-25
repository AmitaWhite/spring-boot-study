package com.example.demo.notes.valid;

import static java.lang.annotation.ElementType.FIELD;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;

/**
 * 2-1 · 2-2: 필수 요소 하나를 빼거나 @Retention 을 뺀 @Phone. 모두 컴파일은 된다.
 * 검사 로직은 @Phone 과 같다(01 로 시작하는 번호 모양).
 */
public final class Broken {

    private Broken() {
    }

    static boolean looksLikePhone(String v) {
        return v == null || v.matches("^01[016789]-?\\d{3,4}-?\\d{4}$");
    }

    /** message() 가 없다 */
    @Constraint(validatedBy = NoMessageValidator.class)
    @Target(FIELD)
    @Retention(RUNTIME)
    public @interface PhoneNoMessage {
        Class<?>[] groups() default {};

        Class<? extends Payload>[] payload() default {};
    }

    /** groups() 가 없다 */
    @Constraint(validatedBy = NoGroupsValidator.class)
    @Target(FIELD)
    @Retention(RUNTIME)
    public @interface PhoneNoGroups {
        String message() default "전화번호 형식이 아니다";

        Class<? extends Payload>[] payload() default {};
    }

    /** payload() 가 없다 */
    @Constraint(validatedBy = NoPayloadValidator.class)
    @Target(FIELD)
    @Retention(RUNTIME)
    public @interface PhoneNoPayload {
        String message() default "전화번호 형식이 아니다";

        Class<?>[] groups() default {};
    }

    /** @Retention 이 없다 → 기본값 CLASS (실행 중 리플렉션에 안 보인다) */
    @Constraint(validatedBy = NoRetValidator.class)
    @Target(FIELD)
    public @interface PhoneNoRet {
        String message() default "전화번호 형식이 아니다";

        Class<?>[] groups() default {};

        Class<? extends Payload>[] payload() default {};
    }

    public static class NoMessageValidator implements ConstraintValidator<PhoneNoMessage, String> {
        @Override
        public boolean isValid(String v, ConstraintValidatorContext ctx) {
            return looksLikePhone(v);
        }
    }

    public static class NoGroupsValidator implements ConstraintValidator<PhoneNoGroups, String> {
        @Override
        public boolean isValid(String v, ConstraintValidatorContext ctx) {
            return looksLikePhone(v);
        }
    }

    public static class NoPayloadValidator implements ConstraintValidator<PhoneNoPayload, String> {
        @Override
        public boolean isValid(String v, ConstraintValidatorContext ctx) {
            return looksLikePhone(v);
        }
    }

    public static class NoRetValidator implements ConstraintValidator<PhoneNoRet, String> {
        @Override
        public boolean isValid(String v, ConstraintValidatorContext ctx) {
            return looksLikePhone(v);
        }
    }

    public record FormNoMessage(@PhoneNoMessage String phone) {
    }

    public record FormNoGroups(@PhoneNoGroups String phone) {
    }

    public record FormNoPayload(@PhoneNoPayload String phone) {
    }

    public record FormNoRet(@PhoneNoRet String phone) {
    }

    /** 2-3: @Phone 을 Long 에 붙인 실수. PhoneValidator 의 T 는 String 이다 */
    public record FormLong(@Phone Long phone) {
    }
}
