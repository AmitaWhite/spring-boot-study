package com.example.demo.notes.valid;

import static java.lang.annotation.ElementType.FIELD;
import static java.lang.annotation.ElementType.PARAMETER;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import jakarta.validation.ReportAsSingleViolation;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;

/**
 * 5-2: 제약을 묶은 합성 제약. 자기 검사기는 없고(validatedBy = {}) 위의 셋이 검사한다.
 * @ReportAsSingleViolation 이 있으면 셋 중 무엇이 깨지든 이 어노테이션의 message 한 건만 남는다.
 */
@NotBlank
@Size(min = 2, max = 10)
@Pattern(regexp = "^[가-힣a-zA-Z0-9]+$")
@ReportAsSingleViolation
@Constraint(validatedBy = {})
@Target({FIELD, PARAMETER})
@Retention(RUNTIME)
public @interface Nickname {

    String message() default "{validation.nickname}";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    /** 같은 묶음에서 @ReportAsSingleViolation 한 줄만 뺐다 */
    @NotBlank
    @Size(min = 2, max = 10)
    @Pattern(regexp = "^[가-힣a-zA-Z0-9]+$")
    @Constraint(validatedBy = {})
    @Target({FIELD, PARAMETER})
    @Retention(RUNTIME)
    @interface Each {
        String message() default "{validation.nickname}";

        Class<?>[] groups() default {};

        Class<? extends Payload>[] payload() default {};
    }

    record Form(@Nickname String single, @Each String each) {
    }
}
