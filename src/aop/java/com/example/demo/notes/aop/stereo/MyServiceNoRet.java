package com.example.demo.notes.aop.stereo;

import static java.lang.annotation.ElementType.TYPE;

import java.lang.annotation.Target;
import org.springframework.stereotype.Component;

/** 4절. MyService 에서 @Retention 만 뺐다(기본값 CLASS). */
@Component
@Target(TYPE)
public @interface MyServiceNoRet {
}
