package com.example.demo.notes.aop;

import static java.lang.annotation.ElementType.METHOD;

import java.lang.annotation.Target;

/** 4절. @Retention 을 깜빡한 @Timed. 기본값 CLASS 라 클래스 파일에는 남고, 리플렉션에는 안 보인다. */
@Target(METHOD)
public @interface TimedNoRet {
    String value() default "";
}
