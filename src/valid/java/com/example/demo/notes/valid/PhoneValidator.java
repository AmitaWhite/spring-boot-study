package com.example.demo.notes.valid;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

/**
 * @Phone 을 검사한다. ConstraintValidator<A, T> — A 는 읽을 어노테이션, T 는 검사할 값의 타입.
 * 실험용으로 만들어진 인스턴스와 initialize 횟수를 센다(8절). 실무 코드라면 static 카운터는 없다.
 */
public class PhoneValidator implements ConstraintValidator<Phone, String> {

    /** 8절: isValid 를 부른 인스턴스들(같은 객체면 하나로 센다) */
    static final Set<Object> INSTANCES = Collections.synchronizedSet(Collections.newSetFromMap(new IdentityHashMap<>()));
    static final AtomicInteger INITS = new AtomicInteger();

    private static final Pattern WITH_HYPHEN = Pattern.compile("^01[016789]-?\\d{3,4}-?\\d{4}$");
    private static final Pattern DIGITS_ONLY = Pattern.compile("^01[016789]\\d{7,8}$");

    private Pattern pattern;   // initialize 에서 한 번 정하고, 그 뒤로는 읽기만 한다

    @Override
    public void initialize(Phone ann) {
        INITS.incrementAndGet();
        pattern = ann.allowHyphen() ? WITH_HYPHEN : DIGITS_ONLY;
    }

    @Override
    public boolean isValid(String value, ConstraintValidatorContext ctx) {
        INSTANCES.add(this);
        if (value == null) {
            return true;       // null 은 통과 — 필수인지는 @NotNull · @NotBlank 가 본다(3절)
        }
        return pattern.matcher(value).matches();
    }

    static void reset() {
        INSTANCES.clear();
        INITS.set(0);
    }
}
