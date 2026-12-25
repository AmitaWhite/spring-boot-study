package com.example.demo.notes.valid;

import static java.lang.annotation.ElementType.TYPE;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import jakarta.validation.constraints.NotBlank;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;
import java.util.Objects;

/**
 * 4절: 필드 둘을 같이 보는 규칙 — 클래스에 붙이는 @PasswordMatch.
 * 검사 로직은 셋 다 같고, 위반을 "어디에" 남기는지만 다르다.
 *   A  return false 만
 *   B  ① disableDefaultConstraintViolation + ② addPropertyNode("passwordConfirm") + ③ addConstraintViolation
 *   C  ① 없이 ② ③ 만
 */
public final class Pw {

    private Pw() {
    }

    public interface HasPasswords {
        String password();

        String passwordConfirm();
    }

    static boolean same(HasPasswords f) {
        if (f == null || f.password() == null || f.passwordConfirm() == null) {
            return true;   // 비었는지는 @NotBlank 가 본다
        }
        return Objects.equals(f.password(), f.passwordConfirm());
    }

    // ---- A ----
    @Constraint(validatedBy = MatchA.class)
    @Target(TYPE)
    @Retention(RUNTIME)
    public @interface PasswordMatchA {
        String message() default "{validation.password.mismatch}";

        Class<?>[] groups() default {};

        Class<? extends Payload>[] payload() default {};
    }

    public static class MatchA implements ConstraintValidator<PasswordMatchA, HasPasswords> {
        @Override
        public boolean isValid(HasPasswords f, ConstraintValidatorContext ctx) {
            return same(f);
        }
    }

    // ---- B ----
    @Constraint(validatedBy = MatchB.class)
    @Target(TYPE)
    @Retention(RUNTIME)
    public @interface PasswordMatchB {
        String message() default "{validation.password.mismatch}";

        Class<?>[] groups() default {};

        Class<? extends Payload>[] payload() default {};
    }

    public static class MatchB implements ConstraintValidator<PasswordMatchB, HasPasswords> {
        @Override
        public boolean isValid(HasPasswords f, ConstraintValidatorContext ctx) {
            if (same(f)) {
                return true;
            }
            ctx.disableDefaultConstraintViolation();                                   // ①
            ctx.buildConstraintViolationWithTemplate(ctx.getDefaultConstraintMessageTemplate())
                    .addPropertyNode("passwordConfirm")                                // ②
                    .addConstraintViolation();                                         // ③
            return false;
        }
    }

    // ---- C ----
    @Constraint(validatedBy = MatchC.class)
    @Target(TYPE)
    @Retention(RUNTIME)
    public @interface PasswordMatchC {
        String message() default "{validation.password.mismatch}";

        Class<?>[] groups() default {};

        Class<? extends Payload>[] payload() default {};
    }

    public static class MatchC implements ConstraintValidator<PasswordMatchC, HasPasswords> {
        @Override
        public boolean isValid(HasPasswords f, ConstraintValidatorContext ctx) {
            if (same(f)) {
                return true;
            }
            ctx.buildConstraintViolationWithTemplate(ctx.getDefaultConstraintMessageTemplate())
                    .addPropertyNode("passwordConfirm")                                // ②
                    .addConstraintViolation();                                         // ③
            return false;
        }
    }

    @PasswordMatchA
    public record JoinA(@NotBlank String password, @NotBlank String passwordConfirm) implements HasPasswords {
    }

    @PasswordMatchB
    public record JoinB(@NotBlank String password, @NotBlank String passwordConfirm) implements HasPasswords {
    }

    @PasswordMatchC
    public record JoinC(@NotBlank String password, @NotBlank String passwordConfirm) implements HasPasswords {
    }
}
