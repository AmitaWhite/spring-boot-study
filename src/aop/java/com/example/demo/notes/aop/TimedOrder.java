package com.example.demo.notes.aop;

import static java.lang.annotation.ElementType.METHOD;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

import java.lang.annotation.Retention;
import java.lang.annotation.Target;
import org.springframework.core.annotation.AliasFor;

/** 6절. @Timed 를 메타 어노테이션으로 단 합성 어노테이션. value 를 @Timed 의 value 로 넘긴다. */
@Timed
@Retention(RUNTIME)
@Target(METHOD)
public @interface TimedOrder {
    @AliasFor(annotation = Timed.class, attribute = "value")
    String value() default "";
}
