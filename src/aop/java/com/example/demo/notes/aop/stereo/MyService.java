package com.example.demo.notes.aop.stereo;

import static java.lang.annotation.ElementType.TYPE;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

import java.lang.annotation.Retention;
import java.lang.annotation.Target;
import org.springframework.stereotype.Component;

/** 4절. 내 스테레오타입 — @Component 를 메타 어노테이션으로 달았다. */
@Component
@Retention(RUNTIME)
@Target(TYPE)
public @interface MyService {
}
