package com.example.demo.notes.aop;

import static java.lang.annotation.ElementType.METHOD;
import static java.lang.annotation.ElementType.TYPE;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

import java.lang.annotation.Retention;
import java.lang.annotation.Target;

/** 이 노트의 주인공. 붙인 메서드의 실행을 한 줄 찍게 하고 싶다(읽는 쪽은 Aspects.TimedAspect). */
@Retention(RUNTIME)
@Target({METHOD, TYPE})   // TYPE: 클래스에 붙이기(5-3) · 다른 어노테이션 위에 붙이기(6절)
public @interface Timed {
    String value() default "";
}
