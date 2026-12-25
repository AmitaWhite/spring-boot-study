package com.example.demo.notes.aop;

import java.lang.reflect.Method;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.aop.support.AopUtils;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.annotation.Order;

/**
 * 읽는 쪽(애스펙트) 모음. 시나리오마다 필요한 것만 빈으로 올린다(AopLab.start 의 sources).
 * 그래서 여기에는 @Component 를 붙이지 않았다. 실무 코드라면 @Aspect + @Component 를 같이 붙인다(2-1).
 */
public final class Aspects {

    private Aspects() {
    }

    /** 1절 · 3절. 이 노트의 기준 애스펙트 — @Timed 가 붙은 메서드가 돌면 한 줄. */
    @Aspect
    public static class TimedAspect {
        @Around("@annotation(com.example.demo.notes.aop.Timed)")
        public Object around(ProceedingJoinPoint pjp) throws Throwable {
            long start = System.nanoTime();
            try {
                return pjp.proceed();
            } finally {
                long micros = (System.nanoTime() - start) / 1_000;
                // 실무라면 여기서 걸린 시간(micros)을 로그로 남긴다.
                // 실행마다 흔들리는 값이라 이 실험은 "줄이 찍혔나"만 본다.
                Hits.line("[timed] " + pjp.getSignature().toShortString());
            }
        }
    }

    /** 1-1 · 5-2. 값을 읽는 모양 — 포인트컷의 이름 timed 를 매개변수 Timed timed 에 묶는다. */
    @Aspect
    public static class TimedValueAspect {
        @Around("@annotation(timed)")
        public Object around(ProceedingJoinPoint pjp, Timed timed) throws Throwable {
            try {
                return pjp.proceed();
            } finally {
                Hits.line("[timed:" + timed.value() + "] " + pjp.getSignature().toShortString());
            }
        }
    }

    // ---- 2절 읽는 쪽이 있나 — 포인트컷을 잘못 쓰면 -------------------------------------

    /** 패키지 이름은 맞고 어노테이션 이름에 오타(Timd). */
    @Aspect
    public static class TypoAspect {
        @Around("@annotation(com.example.demo.notes.aop.Timd)")
        public Object around(ProceedingJoinPoint pjp) throws Throwable {
            Hits.line("[typo] " + pjp.getSignature().toShortString());
            return pjp.proceed();
        }
    }

    /** 패키지 없이 짧은 이름만. 애스펙트와 Timed 는 같은 패키지다. */
    @Aspect
    public static class ShortNameAspect {
        @Around("@annotation(Timed)")
        public Object around(ProceedingJoinPoint pjp) throws Throwable {
            Hits.line("[short] " + pjp.getSignature().toShortString());
            return pjp.proceed();
        }
    }

    /**
     * 포인트컷의 묶을 이름(time)과 매개변수 이름(timed)이 다르다.
     * (time 으로 둔 까닭: timed 와 Timed 처럼 대소문자만 다르면 macOS 의 파일 시스템에서
     *  클래스 파일 Timed.class 를 잘못 집어 다른 오류가 난다 — 이 노트의 관심사가 아니다.)
     */
    @Aspect
    public static class BindTypoAspect {
        @Around("@annotation(time)")
        public Object around(ProceedingJoinPoint pjp, Timed timed) throws Throwable {
            Hits.line("[bind-typo] " + pjp.getSignature().toShortString());
            return pjp.proceed();
        }
    }

    /** 8-1 진단. 같은 OrderService 의 다른 메서드(cancel)를 고르는 애스펙트 — 감사 로그 같은 것이라고 치자. */
    @Aspect
    public static class OtherAspect {
        @Around("execution(* com.example.demo.notes.aop.Services.OrderService.cancel(..))")
        public Object around(ProceedingJoinPoint pjp) throws Throwable {
            Hits.line("[other] " + pjp.getSignature().toShortString());
            return pjp.proceed();
        }
    }

    // ---- 3-2 어드바이스가 업무 호출을 바꿀 때 -------------------------------------------

    /** 예외를 잡아 로그만 남기고 null 을 돌려준다(삼킨다). @Order 없음. */
    @Aspect
    public static class SwallowAspect {
        @Around("@annotation(com.example.demo.notes.aop.Timed)")
        public Object around(ProceedingJoinPoint pjp) {
            try {
                return pjp.proceed();
            } catch (Throwable e) {
                Hits.line("[swallow] 예외를 삼킴: " + e.getMessage());
                return null;
            }
        }
    }

    /** 같은 몸통, @Order 로 가장 바깥에 선다. */
    @Aspect
    @Order(Ordered.HIGHEST_PRECEDENCE)
    public static class SwallowOuterAspect extends SwallowAspect {
    }

    /** int 를 돌려주는 메서드에 null 을, 다른 메서드에서는 검사 예외를 던진다. */
    @Aspect
    public static class BadAspect {
        @Around("@annotation(com.example.demo.notes.aop.Timed) && execution(int *(..))")
        public Object returnsNull(ProceedingJoinPoint pjp) {
            Hits.line("[bad] null 을 돌려줌 " + pjp.getSignature().toShortString());
            return null;
        }

        @Around("@annotation(com.example.demo.notes.aop.Timed)"
                + " && execution(String com.example.demo.notes.aop.Services.Calc.name())")
        public Object throwsChecked(ProceedingJoinPoint pjp) throws Throwable {
            Hits.line("[bad] 검사 예외를 던짐 " + pjp.getSignature().toShortString());
            throw new java.io.IOException("애스펙트의 검사 예외");
        }
    }

    // ---- 4절 보존 정책 ---------------------------------------------------------------

    /** @Retention 이 없는 @TimedNoRet 을 이름으로 매칭하고, 안에서 리플렉션으로 값을 꺼낸다. */
    @Aspect
    public static class NoRetAspect {
        @Around("@annotation(com.example.demo.notes.aop.TimedNoRet)")
        public Object around(ProceedingJoinPoint pjp) throws Throwable {
            Method m = ((MethodSignature) pjp.getSignature()).getMethod();
            TimedNoRet ann = m.getAnnotation(TimedNoRet.class);
            Hits.line("[noret] " + pjp.getSignature().toShortString() + " · getAnnotation → " + ann);
            System.out.println("      ann.value() 를 읽는다");
            String label = ann.value();                         // ann 이 null 이면 여기서 NPE
            System.out.println("      label=" + label);
            return pjp.proceed();
        }
    }

    /** 같은 @TimedNoRet 을 매개변수로 묶는다. */
    @Aspect
    public static class NoRetBindAspect {
        @Around("@annotation(t)")
        public Object around(ProceedingJoinPoint pjp, TimedNoRet t) throws Throwable {
            Hits.line("[noret-bind] " + pjp.getSignature().toShortString() + " · t=" + t);
            return pjp.proceed();
        }
    }

    // ---- 5절 어디에 붙였나 ------------------------------------------------------------

    /** @Timed 매칭 + 어드바이스 안에서 "그 메서드"를 어떻게 얻느냐에 따라 값이 보이나. */
    @Aspect
    public static class InspectAspect {
        @Around("@annotation(com.example.demo.notes.aop.Timed)")
        public Object around(ProceedingJoinPoint pjp) throws Throwable {
            Hits.line("[timed] " + pjp.getSignature().toShortString());
            Method sig = ((MethodSignature) pjp.getSignature()).getMethod();
            Method most = AopUtils.getMostSpecificMethod(sig, pjp.getTarget().getClass());
            System.out.println("      signature.getMethod()   = " + where(sig)
                    + " · getAnnotation → " + value(sig.getAnnotation(Timed.class)));
            System.out.println("      getMostSpecificMethod   = " + where(most)
                    + " · getAnnotation → " + value(most.getAnnotation(Timed.class)));
            System.out.println("      findMergedAnnotation(위) → "
                    + value(AnnotatedElementUtils.findMergedAnnotation(most, Timed.class)));
            return pjp.proceed();
        }

        static String where(Method m) {
            return m.getDeclaringClass().getSimpleName() + "." + m.getName() + "()";
        }

        static String value(Timed t) {
            return t == null ? "null" : "\"" + t.value() + "\"";
        }
    }

    /** 클래스에 붙은 @Timed 를 본다. @annotation 과 비교한다. */
    @Aspect
    public static class WithinAspect {
        @Around("@within(com.example.demo.notes.aop.Timed)")
        public Object around(ProceedingJoinPoint pjp) throws Throwable {
            Hits.line("[within] " + pjp.getSignature().toShortString());
            return pjp.proceed();
        }
    }

    // ---- 6절 합성 어노테이션 ----------------------------------------------------------

    /** 합성 어노테이션 자체의 이름으로 매칭. */
    @Aspect
    public static class TimedOrderAspect {
        @Around("@annotation(com.example.demo.notes.aop.TimedOrder)")
        public Object around(ProceedingJoinPoint pjp) throws Throwable {
            Hits.line("[timed-order] " + pjp.getSignature().toShortString());
            return pjp.proceed();
        }
    }

    /** AspectJ 문법으로 "@Timed 가 붙은 어노테이션이 붙은 메서드"를 매칭. */
    @Aspect
    public static class MetaPatternAspect {
        @Around("execution(@(@com.example.demo.notes.aop.Timed *) * *(..))")
        public Object around(ProceedingJoinPoint pjp) throws Throwable {
            Hits.line("[meta-pattern] " + pjp.getSignature().toShortString());
            return pjp.proceed();
        }
    }
}
