package com.example.demo.notes.valid;

import static java.lang.annotation.ElementType.FIELD;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 7절: 검사기 안에서 빈을 쓴다 — 이미 있는 이메일인지 저장소에 묻는다.
 * 검사기 클래스에는 @Component 가 없다.
 */
public final class Inject {

    private Inject() {
    }

    /** 저장소 흉내(빈으로 올린다). 실제라면 리포지토리 · 매퍼다 */
    public static class MemberRepo {
        private final Set<String> emails = Set.of("kim@example.com");

        public boolean exists(String email) {
            return emails.contains(email);
        }
    }

    @Constraint(validatedBy = UniqueEmailValidator.class)
    @Target(FIELD)
    @Retention(RUNTIME)
    public @interface UniqueEmail {
        String message() default "이미 가입한 이메일이다";

        Class<?>[] groups() default {};

        Class<? extends Payload>[] payload() default {};
    }

    public static class UniqueEmailValidator implements ConstraintValidator<UniqueEmail, String> {

        static final Set<Object> INSTANCES = Collections.synchronizedSet(Collections.newSetFromMap(new IdentityHashMap<>()));

        @Autowired
        private MemberRepo repo;     // 누가 이 검사기를 만들었느냐에 따라 채워지거나 null 이다

        @Override
        public boolean isValid(String email, ConstraintValidatorContext ctx) {
            INSTANCES.add(this);
            return email == null || !repo.exists(email);
        }
    }

    public record JoinForm(@UniqueEmail String email) {
    }
}
