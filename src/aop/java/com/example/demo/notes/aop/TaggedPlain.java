package com.example.demo.notes.aop;

import static java.lang.annotation.ElementType.TYPE;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

import java.lang.annotation.Retention;
import java.lang.annotation.Target;

/** 5-4. Tagged 와 같고 @Inherited 만 없다. */
@Retention(RUNTIME)
@Target(TYPE)
public @interface TaggedPlain {
}
