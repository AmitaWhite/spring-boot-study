package com.example.demo.notes.aop;

import static java.lang.annotation.ElementType.METHOD;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

import java.lang.annotation.Retention;
import java.lang.annotation.Target;

/** 6절. TimedOrder 에서 @AliasFor 만 뺐다. value 가 @Timed 로 넘어가나? */
@Timed
@Retention(RUNTIME)
@Target(METHOD)
public @interface TimedOrderNoAlias {
    String value() default "";
}
