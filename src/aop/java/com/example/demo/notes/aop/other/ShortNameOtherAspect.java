package com.example.demo.notes.aop.other;

import com.example.demo.notes.aop.Hits;
import com.example.demo.notes.aop.Timed;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;

/**
 * 2절. ShortNameAspect 와 같은 포인트컷 "@annotation(Timed)" 인데, 애스펙트가 다른 패키지에 있다.
 * 자바 코드에는 Timed 를 import 했다. 포인트컷 문자열도 그 import 를 볼까?
 */
@Aspect
public class ShortNameOtherAspect {
    static final Class<?> IMPORTED = Timed.class;   // import 가 쓰이게 둔 줄

    @Around("@annotation(Timed)")
    public Object around(ProceedingJoinPoint pjp) throws Throwable {
        Hits.line("[short-other] " + pjp.getSignature().toShortString());
        return pjp.proceed();
    }
}
