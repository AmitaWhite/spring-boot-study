package com.example.demo.notes.valid;

import static java.lang.annotation.ElementType.FIELD;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;
import org.hibernate.validator.constraintvalidation.HibernateConstraintValidatorContext;

/**
 * 6절: 메시지 — {키} 와 ${식}. 키 값은 src/valid/resources/ValidationMessages.properties 에 있다.
 */
public final class Messages {

    private Messages() {
    }

    public record MsgForm(
            @Email String email,                         // jakarta 키로 덮어쓴 메시지
            @Size(min = 2, max = 10) String name,         // javax 키로만 덮어쓴 메시지
            @Max(10) int qty,                             // 덮어쓴 메시지 안에 ${validatedValue}
            @NotNull(message = "{nope.key}") String memo, // 번들에 없는 키
            @Phone String phone) {                        // 내 제약의 {validation.phone}
    }

    // ---- 6-2: 사용자 입력을 메시지에 넣는 세 방법 ----

    /** 입력값을 템플릿 문자열에 이어 붙인다(하면 안 되는 쪽) */
    @Constraint(validatedBy = ConcatValidator.class)
    @Target(FIELD)
    @Retention(RUNTIME)
    public @interface NoAdminConcat {
        String message() default "쓸 수 없는 이름";

        Class<?>[] groups() default {};

        Class<? extends Payload>[] payload() default {};
    }

    /** 입력값을 메시지 매개변수로 넘긴다 */
    @Constraint(validatedBy = ParamValidator.class)
    @Target(FIELD)
    @Retention(RUNTIME)
    public @interface NoAdminParam {
        String message() default "쓸 수 없는 이름";

        Class<?>[] groups() default {};

        Class<? extends Payload>[] payload() default {};
    }

    /** 입력값을 EL 변수로 넘긴다 */
    @Constraint(validatedBy = VarValidator.class)
    @Target(FIELD)
    @Retention(RUNTIME)
    public @interface NoAdminVar {
        String message() default "쓸 수 없는 이름";

        Class<?>[] groups() default {};

        Class<? extends Payload>[] payload() default {};
    }

    static boolean allowed(String v) {
        return v == null || !v.contains("admin");
    }

    public static class ConcatValidator implements ConstraintValidator<NoAdminConcat, String> {
        @Override
        public boolean isValid(String v, ConstraintValidatorContext ctx) {
            if (allowed(v)) {
                return true;
            }
            ctx.disableDefaultConstraintViolation();
            ctx.buildConstraintViolationWithTemplate("쓸 수 없는 이름: " + v)    // ← 입력이 템플릿이 된다
                    .addConstraintViolation();
            return false;
        }
    }

    public static class ParamValidator implements ConstraintValidator<NoAdminParam, String> {
        @Override
        public boolean isValid(String v, ConstraintValidatorContext ctx) {
            if (allowed(v)) {
                return true;
            }
            ctx.disableDefaultConstraintViolation();
            ctx.unwrap(HibernateConstraintValidatorContext.class)
                    .addMessageParameter("input", v)                           // ← 값은 매개변수로
                    .buildConstraintViolationWithTemplate("쓸 수 없는 이름: {input}")
                    .addConstraintViolation();
            return false;
        }
    }

    public static class VarValidator implements ConstraintValidator<NoAdminVar, String> {
        @Override
        public boolean isValid(String v, ConstraintValidatorContext ctx) {
            if (allowed(v)) {
                return true;
            }
            ctx.disableDefaultConstraintViolation();
            ctx.unwrap(HibernateConstraintValidatorContext.class)
                    .addExpressionVariable("input", v)                         // ← 값은 EL 변수로
                    .buildConstraintViolationWithTemplate("쓸 수 없는 이름: ${input}")
                    .addConstraintViolation();
            return false;
        }
    }

    // ---- 6-2: 기본 설정에서 위반 하나만 EL 을 켜면 — enableExpressionLanguage() ----

    @Constraint(validatedBy = ConcatElValidator.class)
    @Target(FIELD)
    @Retention(RUNTIME)
    public @interface NoAdminConcatEl {
        String message() default "쓸 수 없는 이름";

        Class<?>[] groups() default {};

        Class<? extends Payload>[] payload() default {};
    }

    @Constraint(validatedBy = ParamElValidator.class)
    @Target(FIELD)
    @Retention(RUNTIME)
    public @interface NoAdminParamEl {
        String message() default "쓸 수 없는 이름";

        Class<?>[] groups() default {};

        Class<? extends Payload>[] payload() default {};
    }

    public static class ConcatElValidator implements ConstraintValidator<NoAdminConcatEl, String> {
        @Override
        public boolean isValid(String v, ConstraintValidatorContext ctx) {
            if (allowed(v)) {
                return true;
            }
            ctx.disableDefaultConstraintViolation();
            ctx.unwrap(HibernateConstraintValidatorContext.class)
                    .buildConstraintViolationWithTemplate("쓸 수 없는 이름: " + v)
                    .enableExpressionLanguage()                                 // ← 이 위반만 EL 을 켠다
                    .addConstraintViolation();
            return false;
        }
    }

    public static class ParamElValidator implements ConstraintValidator<NoAdminParamEl, String> {
        @Override
        public boolean isValid(String v, ConstraintValidatorContext ctx) {
            if (allowed(v)) {
                return true;
            }
            ctx.disableDefaultConstraintViolation();
            ctx.unwrap(HibernateConstraintValidatorContext.class)
                    .addMessageParameter("input", v)
                    .buildConstraintViolationWithTemplate("쓸 수 없는 이름: {input}")
                    .enableExpressionLanguage()
                    .addConstraintViolation();
            return false;
        }
    }

    public record ElForm(@NoAdminConcatEl String concat, @NoAdminParamEl String param) {
    }

    public record NameForm(@NoAdminConcat String concat, @NoAdminParam String param, @NoAdminVar String var) {
    }
}
