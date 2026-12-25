package com.example.demo.notes.valid;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.ConstraintValidatorFactory;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 8절 실험 전용: PhoneValidator 를 고치지 않고 인스턴스 수 · initialize 호출 수를 센다.
 * 검사기를 만드는 공장(ConstraintValidatorFactory)을 바꿔서, PhoneValidator 자리에 세는 하위 클래스를 넣는다.
 * HV 가 검사기를 언제 만들고 몇 번 다시 쓰는지는 공장을 바꿔도 같은 규칙을 따른다.
 */
public final class Counting {

    private Counting() {}

    /** isValid 를 부른 인스턴스들(같은 객체면 하나로 센다) */
    static final Set<Object> INSTANCES =
            Collections.synchronizedSet(Collections.newSetFromMap(new IdentityHashMap<>()));

    static final AtomicInteger INITS = new AtomicInteger();

    static void reset() {
        INSTANCES.clear();
        INITS.set(0);
    }

    public static class CountingPhoneValidator extends PhoneValidator {
        @Override
        public void initialize(Phone ann) {
            INITS.incrementAndGet();
            super.initialize(ann);
        }

        @Override
        public boolean isValid(String value, ConstraintValidatorContext ctx) {
            INSTANCES.add(this);
            return super.isValid(value, ctx);
        }
    }

    /** PhoneValidator 를 달라고 하면 CountingPhoneValidator 를 주는 ValidatorFactory 하나를 새로 만든다 */
    static ValidatorFactory factory() {
        var conf = Validation.byDefaultProvider().configure();
        ConstraintValidatorFactory base = conf.getDefaultConstraintValidatorFactory();
        return conf.constraintValidatorFactory(new ConstraintValidatorFactory() {
                    @Override
                    @SuppressWarnings("unchecked")
                    public <T extends ConstraintValidator<?, ?>> T getInstance(Class<T> key) {
                        if (key == PhoneValidator.class) {
                            return (T) new CountingPhoneValidator();
                        }
                        return base.getInstance(key);
                    }

                    @Override
                    public void releaseInstance(ConstraintValidator<?, ?> instance) {
                        base.releaseInstance(instance);
                    }
                })
                .buildValidatorFactory();
    }
}
