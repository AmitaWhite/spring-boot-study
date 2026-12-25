package com.example.demo.notes.aop.reader;

import com.example.demo.notes.aop.Hits;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;

/** 2-1. @Aspect 만 붙이고 @Component 를 빠뜨렸다. 이 패키지는 컴포넌트 스캔 범위 안이다. */
@Aspect
public class NoComponentAspect {
    @Around("@annotation(com.example.demo.notes.aop.Timed)")
    public Object around(ProceedingJoinPoint pjp) throws Throwable {
        Hits.line("[no-component] " + pjp.getSignature().toShortString());
        return pjp.proceed();
    }
}
