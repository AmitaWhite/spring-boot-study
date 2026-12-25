package com.example.demo.notes.aop.lib;

import com.example.demo.notes.aop.Hits;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.stereotype.Component;

/**
 * 2-1. 공통 라이브러리(jar)에 든 애스펙트라고 치자. @Aspect @Component 를 다 붙였지만
 * 앱이 스캔하는 패키지(reader) 밖에 있다.
 */
@Aspect
@Component
public class LibAspect {
    @Around("@annotation(com.example.demo.notes.aop.Timed)")
    public Object around(ProceedingJoinPoint pjp) throws Throwable {
        Hits.line("[lib] " + pjp.getSignature().toShortString());
        return pjp.proceed();
    }
}
