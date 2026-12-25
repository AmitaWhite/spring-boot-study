package com.example.demo.notes.valid;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import java.util.regex.Pattern;

/**
 * @Phone 을 검사한다. ConstraintValidator<A, T> — A 는 읽을 어노테이션, T 는 검사할 값의 타입.
 * 8절의 인스턴스 세기는 이 클래스가 아니라 Counting 이 한다(이 파일은 지우고 다시 써 보는 연습 대상, 노트 12-2).
 */
public class PhoneValidator implements ConstraintValidator<Phone, String> {

    private static final Pattern WITH_HYPHEN = Pattern.compile("^01[016789]-?\\d{3,4}-?\\d{4}$");
    private static final Pattern DIGITS_ONLY = Pattern.compile("^01[016789]\\d{7,8}$");

    private Pattern pattern;   // initialize 에서 한 번 정하고, 그 뒤로는 읽기만 한다

    @Override
    public void initialize(Phone ann) {
        pattern = ann.allowHyphen() ? WITH_HYPHEN : DIGITS_ONLY;
    }

    @Override
    public boolean isValid(String value, ConstraintValidatorContext ctx) {
        if (value == null) {
            return true;       // null 은 통과 — 필수인지는 @NotNull · @NotBlank 가 본다(3절)
        }
        return pattern.matcher(value).matches();
    }
}
