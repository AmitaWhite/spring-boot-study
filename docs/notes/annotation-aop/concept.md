# 내 어노테이션이 안 먹을 때 — 읽는 쪽 · 프록시 · 보존 정책 · 붙인 자리 · 합성 · 인터셉터

> **실무 노트** — [Spring 기초 노트](../spring-fundamentals/concept.md)의 [3절 ⑧ 프록시](../spring-fundamentals/concept.md#이-왜-중요한가--프록시)와 [기초 12 어노테이션](../basics/12-annotations.md)이 "지금은 건너뛰어도 되는 것"으로 미룬 "Spring에서 내 어노테이션이 안 먹을 때"를 다룬다. 직접 만든 `@Timed`를 애스펙트(aspect)와 인터셉터로 읽게 하고, 기초 12의 "먹었다" 세 조건을 하나씩 깨서 **줄이 찍히나**를 센다. 공통 로그 · 권한 · 감사 어노테이션을 만들거나 고칠 때, 그 어노테이션이 PR에 올라왔을 때 본다.

`@Timed`를 붙이고 애스펙트도 만들었다. 앱은 잘 뜨는데 줄이 하나도 안 찍힌다. 어디부터 볼까?
포인트컷에 어노테이션 이름을 잘못 적으면, 앱이 뜰 때 알려 줄까?
`@Retention`을 깜빡한 어노테이션에도 애스펙트가 돌까?
인터페이스 메서드에 붙인 `@Timed`는 구현 클래스에서 먹을까?
인터셉터에서 `getMethodAnnotation`으로 컨트롤러 **클래스**에 붙인 어노테이션도 찾을까?

모두 **누가 그 어노테이션을 읽고, 호출이 그쪽을 지나가나**의 문제라 붙인 코드만 봐서는 답이 안 나온다. 이 노트는 작은 Spring Boot 컨텍스트를 시나리오마다 새로 띄우고, 메서드를 불러 애스펙트가 찍은 줄을 센다. 시간은 재지 않는다. 실행마다 흔들리는 값이라 "찍혔나 · 몇 줄인가"만 본다.

실무와의 거리: 1년 차가 공통 어노테이션을 처음 만들 때 거의 다 한 번씩 밟는다. 가져갈 것은 셋이다. 안 먹을 때 보는 **순서**(2 ~ 6절), 실패가 대개 **조용하다**는 것(오류도 경고도 없이 줄 0), 그리고 값을 꺼낼 때 쓸 **Spring 쪽 도구**(`AopUtils` · `AnnotatedElementUtils` · `HandlerMethod`)다.

절차와 원본 출력은 [runbook.md](runbook.md), 실험 코드는 [`src/aop`](../../../src/aop/java/com/example/demo/notes/aop/README.md). 용어가 막히면 [용어집 어노테이션](../basics/glossary.md#어노테이션)을 본다.

> **먼저 읽으면 좋은 것**
>
> - [기초 12 1-3 "어노테이션이 먹었다"고 말할 수 있을 때](../basics/12-annotations.md#1-3-어노테이션이-먹었다고-말할-수-있을-때) **(가장 중요)** — 이 노트의 2 ~ 6절이 그 표의 조건 ① · ② · ③을 차례로 깬다
> - [기초 12 5-2 프록시를 직접 만든다](../basics/12-annotations.md#5-2-프록시를-직접-만든다--호출-가로채기) — "바깥 호출만 가로챈다"를 Spring 없이 본 곳. 3절이 같은 일을 Spring으로 잰다
> - [트랜잭션 8-1](../transactions/concept.md#8-1-진짜-객체-대신-대리인이-주입된다) · [8-2 자기 호출](../transactions/concept.md#8-2-자기-호출--프록시를-안-거치면-transactional은-없는-것) · [캐시 3절](../cache/concept.md#3-cacheable이-안-걸리는-호출) — `@Transactional` · `@Cacheable`로 이미 잰 자기 호출. 3절에서 숫자를 맞대 본다
>
> 프록시라는 말이 처음이면 [Spring 기초 3절 ⑧](../spring-fundamentals/concept.md#이-왜-중요한가--프록시)을 본다.

환경: MacBook Pro 2018(Intel i5-8259U) · macOS 15.8.3 · JDK 21.0.10(Corretto) · Spring Boot 3.5.15 · Spring Framework 6.2.19 · AspectJ weaver 1.9.25.1 · Tomcat 10.1.55(`web`만). 2026-12-25에 쟀다. 시나리오마다 3번 돌렸고 세 번의 출력이 바이트 단위로 같았다. 시간을 재는 실험은 없다. 버전에 따라 달라질 곳(프록시 클래스 이름, 포인트컷 오류를 다루는 방식)은 본문에 적는다.

나눠 읽는 예: ① 1 · 2절(`first` · `reader`) ② 3 · 4절(`call` · `retention`) ③ 5 · 6절(`where` · `meta`) ④ 7 · 8절(`web`). 매번 1절의 해당 질문부터 다시 본다.

## 목차

1. [먼저 찍어 보기](#1-먼저-찍어-보기)
2. [읽는 쪽이 있나 — 애스펙트 · 포인트컷 · 자동 설정](#2-읽는-쪽이-있나--애스펙트--포인트컷--자동-설정)
3. [호출이 프록시를 거치나 — this · new · private · final · static](#3-호출이-프록시를-거치나--this--new--private--final--static)
4. [살아 있나 — `@Retention`을 깜빡하면](#4-살아-있나--retention을-깜빡하면)
5. [어디에 붙였나 — 인터페이스 · 클래스 · 프록시 클래스](#5-어디에-붙였나--인터페이스--클래스--프록시-클래스)
6. [합성 어노테이션 — `@GetMapping` 위의 `@RequestMapping`](#6-합성-어노테이션--getmapping-위의-requestmapping)
7. [인터셉터에서 읽기 — `HandlerMethod`](#7-인터셉터에서-읽기--handlermethod)
8. [할 수 있다 · PR에서 물어볼 것](#8-할-수-있다--pr에서-물어볼-것)
9. [핵심 정리 · 지금은 건너뛰어도 되는 것](#9-핵심-정리--지금은-건너뛰어도-되는-것)

---

## 1. 먼저 찍어 보기

### 1-1. 정상일 때 한 줄

먼저 말 셋을 정한다. Spring AOP(관점 지향 프로그래밍)에서 쓰는 말이다.

- **애스펙트**(aspect): 어노테이션을 **읽고 일하는 쪽**을 담은 클래스다. `@Aspect`를 붙인다.
- **포인트컷**(pointcut): "어느 메서드에 끼울까"를 고르는 식이다. `@annotation(…Timed)`는 "`@Timed`가 붙은 메서드"라는 뜻이다.
- **어드바이스**(advice): 고른 메서드에 끼워 넣는 코드다. `@Around`는 앞뒤를 감싼다. 안에서 `pjp.proceed()`를 부르면 진짜 메서드가 돈다.

이 노트의 주인공이다(줄였다. 전체는 `Timed.java` · `Aspects.java` · `Services.java`).

```java
@Retention(RUNTIME)
@Target({METHOD, TYPE})
public @interface Timed {
    String value() default "";
}

@Aspect
public static class TimedAspect {
    @Around("@annotation(com.example.demo.notes.aop.Timed)")
    public Object around(ProceedingJoinPoint pjp) throws Throwable {
        long start = System.nanoTime();
        try {
            return pjp.proceed();                 // 진짜 메서드
        } finally {
            // 실무라면 여기서 걸린 시간을 찍는다.
            // 이 실험은 "줄이 찍혔나"만 센다.
            Hits.line("[timed] "
                    + pjp.getSignature().toShortString());
        }
    }
}

public static class OrderService {
    @Timed("주문") public String place()  { return "주문 완료"; }
                  public String cancel() { return "취소 완료"; }
}
```

명령을 치는 곳과 `JAVA_HOME`은 [runbook 준비](runbook.md#준비)에 있다.

```bash
./gradlew -q aopLab -Pscenario=first
```

```text
## (1) 애스펙트 하나 · 서비스 하나
  orders.place()   — @Timed 있음
    [timed] OrderService.place()
    → "주문 완료" · 찍힌 줄 1
  orders.cancel()  — @Timed 없음
    → "취소 완료" · 찍힌 줄 0
  주입받은 orders 의 클래스:
    com.example.demo.notes.aop.Services$OrderService$$SpringCGLIB$$0
```

(마지막 줄은 한 줄인데 지면 때문에 접었다.)

주입받은 `orders`는 `OrderService`가 아니라 `$$SpringCGLIB$$0`이 붙은 **프록시**다. 이 노트의 프록시는 대부분 CGLIB 프록시(클래스를 상속한 자식 클래스를 실행 중에 만든 것)다. 기초 12의 JDK 동적 프록시와 다른 종류이고, 5절에서 둘을 나란히 본다. 프록시가 `place()`를 가로채 어드바이스를 돌리고, 그 안에서 진짜 `place()`를 부른다.

### 1-2. 어디서 줄이 안 찍힐까

읽기 전에 아래에 답을 적는다. 숫자 하나, O · X 하나여도 된다. 틀린 곳이 이 노트에서 가장 오래 남는다. 답은 각 절에 있고, [9절](#9-핵심-정리--지금은-건너뛰어도-되는-것)에서 한 번에 맞춰 본다. 따로 적지 않으면 애스펙트는 1-1의 `TimedAspect`다.

1. `@Aspect`만 붙이고 `@Component`를 빠뜨린 애스펙트를 스캔 범위에 두었다. 줄이 찍힐까? (2-1)
2. 포인트컷의 어노테이션 이름을 `Timd`로 잘못 적었다. ① 앱 시작이 실패한다 ② 앱은 뜨고 줄 0 ③ 경고 로그가 남는다 (2-2)
3. Boot 앱에 `@EnableAspectJAutoProxy`를 안 붙였다. 줄이 찍힐까? (2-3)
4. 같은 클래스 안에서 `this.place()`로 부른 `@Timed` 메서드. 몇 줄? (3절)
5. `protected` 메서드에 `@Timed`를 달고 바깥(같은 패키지)에서 불렀다. 몇 줄? (3절)
6. `final` 메서드에 `@Timed`를 달고 바깥에서 불렀다. ① 1줄 ② 0줄 ③ 예외 (3절)
7. 다른 빈의 `@PostConstruct`에서, 주입받은 빈의 `@Timed` 메서드를 불렀다. 몇 줄? (3절)
8. `@Retention`을 빠뜨린 어노테이션을 포인트컷 `@annotation(그 이름)`으로 고른다. 어드바이스가 돌까? (4절)
9. 8과 같은 어노테이션을 어드바이스의 매개변수로 묶는다(`@annotation(t)`). 어드바이스가 돌까? (4절)
10. 인터페이스 메서드에만 `@Timed`를 붙였다. 구현 클래스 빈을 부르면 몇 줄? 프록시 종류(CGLIB · JDK)에 따라 다를까? (5-1)
11. JDK 프록시에서, 어드바이스가 `signature.getMethod().getAnnotation(Timed.class)`로 값을 꺼낸다. `@Timed`는 구현 메서드에 붙어 있다. 무엇이 나올까? (5-2)
12. 클래스에 `@Timed`를 붙이고 메서드에는 안 붙였다. `@annotation(…Timed)` 포인트컷은 그 메서드를 고를까? (5-3)
13. `@Timed`를 메타 어노테이션으로 단 `@TimedOrder`를 메서드에 붙였다. `@annotation(…Timed)`가 고를까? (6절)
14. 인터셉터에서 `handlerMethod.getMethodAnnotation(Timed.class)`. 컨트롤러 **클래스**에만 `@Timed`가 있으면? (7절)
15. 없는 주소로 요청이 오면, 인터셉터의 `(HandlerMethod) handler`는? 응답 상태는? (7절)

---

## 2. 읽는 쪽이 있나 — 애스펙트 · 포인트컷 · 자동 설정

> 기초 12 1-3의 조건 ① 앞쪽 — **읽는 쪽이 있나.** 어노테이션은 메모일 뿐이고, 일은 애스펙트가 한다. 애스펙트가 없거나 아무 메서드도 못 고르면 줄은 0이다.

### 2-1. 애스펙트가 빈인가

Spring AOP는 **빈인 애스펙트**만 읽는다. `reader` 패키지에 두 클래스를 두고 그 패키지를 스캔했다.

```java
@Aspect                      // @Component 없음
public class NoComponentAspect {
    @Around("@annotation(com.example.demo.notes.aop.Timed)")
    public Object around(ProceedingJoinPoint pjp) throws Throwable { … }
}

@Service
public class ReaderService {
    @Timed public String place() { return "주문"; }
}
```

**예측**: `readerService.place()`를 부르면 줄이 찍힐까? 1절 질문 1이다.

```bash
./gradlew -q aopLab -Pscenario=reader
```

<details>
<summary>답 펼치기 (출력의 (2))</summary>

```text
## (2) @Aspect 만 붙인 클래스 — 스캔 범위 안, @Component 없음
  NoComponentAspect 빈 개수: 0
  readerService.place()
    → "주문" · 찍힌 줄 0
```

</details>

- **0줄이다.** `@Aspect`는 컴포넌트 스캔의 대상이 아니다. 스캔은 `@Component`(와 그것을 메타로 단 `@Service` 등)만 빈으로 만든다. 빈이 아닌 애스펙트는 아무도 모른다.
- 실무 코드라면 `@Aspect`와 `@Component`를 같이 붙인다. 이 실험의 다른 애스펙트에 `@Component`가 없는 것은 시나리오마다 필요한 것만 빈으로 올리려고(`AopLab.start`) 일부러 그렇게 둔 것이다.

### 2-2. 포인트컷을 잘못 적으면 — 조용하다

포인트컷은 **문자열**이다. 컴파일러가 검사하지 않는다. 네 가지로 틀려 봤다.

| 애스펙트                | 포인트컷                                     | 무엇이 틀렸나                                      |
| ----------------------- | -------------------------------------------- | -------------------------------------------------- |
| (3-a) `TypoAspect`      | `@annotation(com.example.demo.notes.aop.Timd)` | 이름 오타                                          |
| (3-b) `ShortNameAspect` | `@annotation(Timed)`                         | 패키지 없이 짧은 이름. 애스펙트와 `Timed`가 같은 패키지 |
| (3-c) `ShortNameOtherAspect` | `@annotation(Timed)`                    | 같은 짧은 이름. 애스펙트는 다른 패키지이고 자바 코드에서 `Timed`를 import했다 |
| (3-d) `BindTypoAspect`  | `@annotation(time)` · 매개변수 `Timed timed` | 묶을 이름과 매개변수 이름이 다르다(5-2의 묶는 모양) |

**예측**: 넷 중 줄이 찍히는 것은? 틀린 것은 앱 시작이 실패할까, 조용히 0줄일까? 1절 질문 2다.

<details>
<summary>답 펼치기 (같은 실행의 (3))</summary>

```text
## (3) 포인트컷을 잘못 썼을 때
 (3-a) 이름 오타 @annotation(com.example.demo.notes.aop.Timd)
  orders.place()
    → "주문 완료" · 찍힌 줄 0
    orders 가 프록시인가: false
 (3-b) 짧은 이름 @annotation(Timed) — 애스펙트가 Timed 와 같은 패키지
  orders.place()
    [short] OrderService.place()
    → "주문 완료" · 찍힌 줄 1
    orders 가 프록시인가: true
 (3-c) 짧은 이름 @annotation(Timed) — 애스펙트가 다른 패키지(Timed 를 import 함)
  orders.place()
    → "주문 완료" · 찍힌 줄 0
    orders 가 프록시인가: false
 (3-d) 묶을 이름 오타 @annotation(time) · 매개변수 Timed timed
  orders.place()
    → "주문 완료" · 찍힌 줄 0
    orders 가 프록시인가: false
```

</details>

- **틀린 셋 모두 앱은 뜨고 0줄이다.** 시작 실패도, WARN 로그도 없었다. `orders`는 프록시조차 아니다. 고를 메서드가 없으니 Spring이 프록시를 만들지 않았다.
- **이유는 DEBUG 로그에만 있다.** `org.springframework.aop.aspectj`를 DEBUG로 켜면 이렇게 찍힌다(runbook ②-2).

  ```text
  DEBUG [AspectJExpressionPointcut] Pointcut parser rejected expression
    [@annotation(com.example.demo.notes.aop.Timd)]:
    java.lang.IllegalArgumentException: error Type referred to is not
    an annotation type: com$example$demo$notes$aop$Timd
  ```

  (한 줄인데 접었다.) Spring 6.2.19의 `AspectJExpressionPointcut.matches`는 포인트컷을 읽다 난 예외를 잡아 DEBUG로만 남기고 "안 맞음"으로 친다(소스 확인). 다른 버전에서도 이렇게 조용한지는 재지 않았다. 버전을 올리거나 내리면 한 번 다시 본다.
- **(3-b)만 된다.** 포인트컷 안의 짧은 이름은 애스펙트와 같은 패키지면 찾았고, 다른 패키지면 자바 코드에서 `import`했어도 못 찾았다((3-c)). `import`는 포인트컷 문자열에 닿지 않는다. 그래서 실무 코드는 포인트컷에 패키지까지 다 쓴다.
- (3-d)의 `time`은 매개변수 이름이 아니니 "`time`이라는 어노테이션 타입"으로 읽혔다. 로그는 (3-a)와 같은 모양(`not an annotation type: time`)이다.

애스펙트를 만들었으면 **프록시가 생겼는지 한 번 확인한다.** 테스트에서 `AopUtils.isAopProxy(빈)`을 단언하거나, 애스펙트가 찍는 줄이 실제로 나오는지 본다. 이 확인이 없으면 오타는 운영에서 "로그가 왜 없지?"로 처음 드러난다.

### 2-3. `@EnableAspectJAutoProxy`가 필요한가

애스펙트를 읽어 프록시를 만드는 일은 **자동 프록시 생성기**라는 빈이 한다. 같은 실행의 (1)과 (4)다.

**예측**: 이 실험의 `Base` 설정에는 `@EnableAspectJAutoProxy`가 없다. 그런데 1-1에서 줄이 찍혔다. 누가 켰을까? `spring.aop.auto=false`를 주면 어떻게 될까? 1절 질문 3이다.

<details>
<summary>답 펼치기 (같은 실행의 (1) · (4))</summary>

```text
## (1) 기준 — 스타터 있음 · @EnableAspectJAutoProxy 없음
  orders.place()
    [timed] OrderService.place()
    → "주문 완료" · 찍힌 줄 1
  자동 프록시 생성기: AnnotationAwareAspectJAutoProxyCreator · proxyTargetClass=true

## (4) spring.aop.auto=false
 (4-a) 스타터 있음 · 설정으로 끔
  orders.place()
    → "주문 완료" · 찍힌 줄 0
    orders 가 프록시인가: false
 (4-b) 끈 채로 @EnableAspectJAutoProxy 를 직접 붙임
  orders.place()
    [timed] OrderService.place()
    → "주문 완료" · 찍힌 줄 1
    orders 가 프록시인가: true
```

</details>

- **Boot에서는 붙이지 않아도 된다.** Boot의 자동 설정 `AopAutoConfiguration`이 대신 켠다. 조건은 둘이다. 클래스패스에 AspectJ weaver(`org.aspectj.weaver.Advice`)가 있고, `spring.aop.auto`가 `false`가 아니다(소스 확인). 켜면서 `proxyTargetClass=true`, 곧 CGLIB 프록시를 기본으로 정한다. 5절에서 이 값을 바꿔 본다.
- **(4-a) `spring.aop.auto=false`면 조용히 0줄이다.** (4-b)처럼 직접 `@EnableAspectJAutoProxy`를 붙이면 다시 켜진다. Boot가 아닌 Spring 앱에서는 이 어노테이션(또는 XML의 같은 설정)이 꼭 있어야 한다.

### 2-4. 스타터가 없으면

`spring-boot-starter-aop`는 `spring-aop`와 `aspectjweaver`를 끌어오는 스타터다. 이 노트의 소스 세트(`src/aop`)에만 넣었다. 같은 실행의 (5)는 클래스패스에서 aspectj jar만 빼고 `TimedAspect`를 컴파일한다.

```text
## (5) aspectj 가 클래스패스에 없을 때 — TimedAspect 를 컴파일해 본다
  [TimedAspect] 컴파일 실패
      1번 줄: package org.aspectj.lang does not exist
      2번 줄: package org.aspectj.lang.annotation does not exist
      3번 줄: package org.aspectj.lang.annotation does not exist
      5번 줄: cannot find symbol
      8번 줄: cannot find symbol
      7번 줄: cannot find symbol
  (클래스패스에서 이름에 aspectj 가 든 jar 만 뺐다: aspectjweaver-1.9.25.1.jar)
```

`@Aspect` · `@Around` · `ProceedingJoinPoint`가 모두 aspectj jar에 있어서, 스타터가 없으면 애스펙트는 **컴파일부터 안 된다.** 2-2와 달리 조용하지 않다.

하나 더. 이 레포의 앱(`src/main`)에는 스타터가 없는데 aspectjweaver는 이미 있다. `spring-boot-starter-data-jpa`가 `spring-aspects`를 거쳐 끌어온다(`./gradlew dependencies`로 확인, runbook ②-3). 그러니 JPA를 쓰는 프로젝트는 스타터 없이도 애스펙트가 컴파일되고, 2-3의 자동 설정 조건도 맞는다(조건으로 본 것이고, 레포 앱을 띄워 확인하지는 않았다). "스타터가 없는데 왜 되지?"는 대개 이것이다.

### 2-5. 직접 해 보기 — 누가 읽는지 찾기

어노테이션이 안 먹을 때 **첫 질문은 "누가 이것을 읽나"**다. 읽는 쪽은 애스펙트 · 인터셉터 · 리플렉션 유틸 어디에든 있을 수 있어서 검색으로 찾는다. `src/aop`에서 `@Timed`를 읽는 곳을 찾아본다. 레포 루트에서 친다(fish · zsh 같다).

```bash
grep -rn --include='*.java' 'notes.aop.Timed)' src/aop/java
```

**예측**: 이 검색이 찾는 읽는 쪽 중에 `TimedValueAspect`(5-2에서 `@Timed`의 값을 꺼내 쓰는 애스펙트)와 `WebApp`의 인터셉터(7절)가 있을까?

<details>
<summary>답 펼치기</summary>

```text
…/reader/NoComponentAspect.java:11:    @Around("@annotation(com.example.demo.notes.aop.Timed)")
…/Aspects.java:23:        @Around("@annotation(com.example.demo.notes.aop.Timed)")
…/Aspects.java:118:        @Around("@annotation(com.example.demo.notes.aop.Timed)")
…/Aspects.java:144:        @Around("@within(com.example.demo.notes.aop.Timed)")
```

(앞의 `src/aop/java/com/example/demo/notes/aop`를 `…`로 줄였다. 파일 순서는 파일 시스템에 따라 다를 수 있다.)

**둘 다 없다.** `TimedValueAspect`의 포인트컷은 `@annotation(timed)`라 패키지 이름이 안 들어 있고, 인터셉터는 포인트컷이 아니라 `Timed.class`로 읽는다. 검색을 둘로 넓힌다.

```bash
grep -rn --include='*.java' -E '"@(annotation|within)\(' src/aop/java
grep -rn --include='*.java' 'Timed.class' src/aop/java
```

첫 검색에서 `Aspects.java:40: @Around("@annotation(timed)")`이 나온다. 괄호 안이 소문자 이름 하나뿐이면 매개변수 이름이니, 그 메서드의 **매개변수 타입**(`Timed timed`)을 봐야 무엇을 읽는지 안다. 둘째 검색에서 `WebApp.java:99: … hm.getMethodAnnotation(Timed.class)`가 나온다. 전체 출력은 [runbook ②-4](runbook.md#-4-누가-읽는지-찾기--grep).

</details>

---

## 3. 호출이 프록시를 거치나 — this · new · private · final · static

> 기초 12 1-3의 조건 ① 뒤쪽 — **호출이 그쪽을 거치나.** 읽는 쪽(애스펙트)이 있어도, 호출이 프록시를 지나가지 않으면 어드바이스는 돌 기회가 없다.

원리는 [기초 12 5-2](../basics/12-annotations.md#5-2-프록시를-직접-만든다--호출-가로채기)에서 Spring 없이 봤다. 프록시는 **바깥에서 프록시로 들어온 호출**만 가로챈다. `@Transactional`로는 [트랜잭션 8-2](../transactions/concept.md#8-2-자기-호출--프록시를-안-거치면-transactional은-없는-것), `@Cacheable`로는 [캐시 3절](../cache/concept.md#3-cacheable이-안-걸리는-호출)이 이미 쟀다. 여기서는 같은 일을 내 `@Timed`로 한 번에 센다.

`CallService`와 `Warmup`이다(줄였다. 진짜 `init`은 찍힌 줄 수도 찍는다).

```java
public static class CallService {
    private final Repo repo;                 // 생성자로 받는다
    @Lazy @Autowired private CallService self;   // 자기 프록시

    @PostConstruct void init() { place(); }      // this.place()

    @Timed public String place()  { return "주문 · " + repo.find(); }
    public String placeTwice()        { place(); return place(); }
    public String placeTwiceViaSelf() { self.place(); return self.place(); }

    @Timed protected String prot() { … repo.find() … }
    @Timed String pkg()            { … repo.find() … }   // package-private
    @Timed private String priv()   { … repo.find() … }
    public String callPriv()       { return priv(); }
    @Timed public final String fin() { return "final · " + repo.find(); }
    @Timed public final String finNoField() { return "final · 필드 안 씀"; }
    @Timed public static String stat()      { return "static"; }
}

public static class Warmup {                 // 다른 빈
    Warmup(CallService calls) { this.calls = calls; }
    @PostConstruct void init() { calls.place(); }
}
```

**예측**: 아래 열 가지 부르기에서 `[timed]`는 각각 몇 줄일까? 1절 질문 4 ~ 7이다. `final`은 1줄 · 0줄 · 예외 중에서 고른다.

| 부르기                                   | 예측 |
| ---------------------------------------- | ---- |
| 바깥에서 `calls.place()`                 |      |
| `calls.placeTwice()` (안에서 `this.` 두 번) |      |
| `calls.placeTwiceViaSelf()` (안에서 `self.` 두 번) |      |
| `new CallService(new Repo()).place()`    |      |
| `calls.prot()` (`protected`)             |      |
| `calls.pkg()` (package-private)          |      |
| `calls.callPriv()` (`private`)           |      |
| `calls.fin()` (`final`, 필드를 씀)       |      |
| `calls.finNoField()` (`final`, 필드 안 씀) |      |
| `CallService.stat()` (`static`)          |      |

시작할 때 도는 `@PostConstruct` 둘(`CallService` 자신, `Warmup`)도 따로 센다.

```bash
./gradlew -q aopLab -Pscenario=call
```

<details>
<summary>답 펼치기</summary>

```text
## 시작
  (시작 중) CallService 의 @PostConstruct 가 this.place() 를 부른다
    → 찍힌 줄 0
  (시작 중) Warmup 의 @PostConstruct 가 주입받은 calls.place() 를 부른다
    [timed] CallService.place()
    → 찍힌 줄 1
  …
## 부르기
  …
  (8) calls.fin()
    → NullPointerException · 찍힌 줄 0
      Cannot invoke "Services$Repo.find()" because "this.repo" is null
  …
## 한 표로 (메서드에는 모두 @Timed)
  바깥에서 calls.place() → [timed] 1줄
  안에서 this.place() 두 번 → [timed] 0줄
  안에서 self.place() 두 번 → [timed] 2줄
  new 로 만든 객체의 place() → [timed] 0줄
  protected · 바깥에서 → [timed] 1줄
  package-private · 바깥에서 → [timed] 1줄
  private · 안에서 → [timed] 0줄
  final · 필드 씀 → [timed] 0줄
  final · 필드 안 씀 → [timed] 0줄
  static → [timed] 0줄
```

전체 출력은 [runbook ③](runbook.md#-호출-경로--call).

</details>

| 부르기                    | 줄                | 왜                                                                                                   |
| ------------------------- | ----------------- | ---------------------------------------------------------------------------------------------------- |
| 바깥에서                  | 1                 | 프록시를 거친다                                                                                      |
| 안에서 `this.`            | 0                 | 진짜 객체 안의 `this`는 프록시가 아니다(기초 12 5-2의 "가로챔 1번")                                  |
| 안에서 `self.`            | 2                 | 주입받은 `self`는 프록시다. 고치는 법 하나                                                           |
| `new`로 만든 객체         | 0                 | Spring이 만든 빈이 아니니 프록시도 없다                                                              |
| `protected` · package-private | 1             | CGLIB 프록시는 `public`이 아닌 메서드도 덮어쓴다. 바깥(같은 패키지)에서 부르면 걸린다                |
| `private`                 | 0                 | 자식 클래스가 덮어쓸 수 없고, 바깥에서 부를 수도 없다. 늘 자기 호출이다                              |
| `final` · 필드 씀         | 0 · **NPE**       | 덮어쓸 수 없어서 호출이 **프록시 객체 자신**의 `fin()`으로 간다. 프록시 객체의 `repo`는 `null`이다   |
| `final` · 필드 안 씀      | 0                 | 같은 길인데 필드를 안 쓰니 멀쩡히 끝난다. 줄만 조용히 빠진다                                        |
| `static`                  | 0                 | 객체를 거치지 않는 호출이라 가로챌 곳이 없다                                                         |
| 자기 `@PostConstruct`에서 | 0                 | `this.` 호출이다. 게다가 그 시점에는 프록시가 아직 없다([Spring 기초 3절 ⑧](../spring-fundamentals/concept.md#이-왜-중요한가--프록시)) |
| 다른 빈의 `@PostConstruct`에서 | 1            | 주입받은 것은 이미 완성된 프록시다. "`@PostConstruct`라서"가 아니라 "자기 호출이라서" 안 된다       |

**`final`이 제일 위험하다.** 결과가 필드에 따라 갈린다. 필드를 안 쓰면 줄만 빠지고, 쓰면 `NullPointerException`이다. 시작할 때 경고도 없다. CGLIB의 검사 결과는 DEBUG로만 남는다.

```text
DEBUG [CglibAopProxy] Final method [public final java.lang.String
  com.example.demo.notes.aop.Services$CallService.fin()] cannot get
  proxied via CGLIB: Calls to this method will NOT be routed to the
  target instance and might lead to NPEs against uninitialized fields
  in the proxy instance.
```

(`-Pargs='--logging.level.org.springframework.aop.framework.CglibAopProxy=debug'`로 켰다. 한 줄인데 접었다. runbook ③-2.) 프록시 객체는 생성자를 거치지 않고 만들어져서 필드가 비어 있다. 메시지가 바로 그 말이다. WARN으로 올라오는 것은 `final` 메서드가 **인터페이스를 구현한** 메서드일 때뿐이다(소스 `CglibAopProxy.doValidateClass`).

**다른 노트와 맞대 보기.** [캐시 3절](../cache/concept.md#3-cacheable이-안-걸리는-호출)의 표와 판정이 모두 같다. 자기 호출 · `private`은 안 걸리고, `protected` · package-private은 걸리고, `final`은 NPE다. 캐시 노트의 NPE도 프록시 객체의 필드(`mapper`)가 `null`이라서였으니 원인도 같다. [트랜잭션 8-2](../transactions/concept.md#8-2-자기-호출--프록시를-안-거치면-transactional은-없는-것)는 `final`을 "동작하지 않는다"고만 적었다. 메서드가 필드를 쓰면 "동작하지 않는다"가 아니라 NPE로 터진다.

**고치는 법.** 어노테이션을 단 메서드를 **다른 빈으로 빼서** 주입받아 부르는 것이 가장 읽기 쉽다(트랜잭션 8-2와 같은 결론). `self` 주입은 (3)처럼 되지만, 읽는 사람이 "왜 자기 자신을 받지?"에서 멈춘다. 덧붙여, 주입받은 `calls`의 클래스 이름 끝이 `$$SpringCGLIB$$1`이다. `@Lazy`가 `self` 자리에 넣은 지연 프록시가 먼저 `$$0`을 가져갔기 때문이다(runbook ③ 첫 줄들). 이름 끝 숫자에 기대는 코드를 짜지 않는다.

---

## 4. 살아 있나 — `@Retention`을 깜빡하면

> 기초 12 1-3의 조건 ② — **읽는 쪽이 보는 시점까지 살아 있나.** 원리는 [기초 12 3절](../basics/12-annotations.md#3-보존-정책--어디까지-살아남나): `@Retention`을 안 쓰면 `CLASS`이고, 실행 중 리플렉션에는 안 보인다.

`@Timed`에서 `@Retention(RUNTIME)` 한 줄만 뺀 `@TimedNoRet`을 만들었다.

```java
@Target(METHOD)
// @Retention 없음
public @interface TimedNoRet { String value() default ""; }

public static class NoRetService {
    @TimedNoRet("감사") public String a() { return "a 본문"; }
}
```

읽는 쪽은 둘이다. 하나는 이름으로 고르고, 안에서 리플렉션으로 값을 꺼낸다. 다른 하나는 값을 매개변수로 묶는다(5-2의 모양).

```java
@Around("@annotation(com.example.demo.notes.aop.TimedNoRet)")    // (2)
public Object around(ProceedingJoinPoint pjp) throws Throwable {
    Method m = ((MethodSignature) pjp.getSignature()).getMethod();
    TimedNoRet ann = m.getAnnotation(TimedNoRet.class);
    Hits.line("[noret] … getAnnotation → " + ann);
    String label = ann.value();
    return pjp.proceed();
}

@Around("@annotation(t)")                                         // (3)
public Object around(ProceedingJoinPoint pjp, TimedNoRet t)
        throws Throwable { … }
```

마지막으로 `@Component`를 메타로 단 내 스테레오타입 둘(`@MyService`는 `RUNTIME`, `@MyServiceNoRet`은 `@Retention` 없음)을 클래스에 붙이고 패키지를 스캔한다.

**예측**: 리플렉션 `a.getAnnotation(TimedNoRet.class)`는 `null`이다(기초 12). 그러면 (2)의 어드바이스는 돌까? (3)은? `@MyServiceNoRet`을 붙인 클래스는 빈이 될까? 1절 질문 8 · 9다.

```bash
./gradlew -q aopLab -Pscenario=retention
```

<details>
<summary>답 펼치기</summary>

```text
## (1) 리플렉션으로 — @TimedNoRet("감사") 이 붙은 a()
  a.getAnnotation(TimedNoRet.class)                     → null
  AnnotatedElementUtils.findMergedAnnotation(a, …)      → null

## (2) 이름으로 매칭하는 애스펙트 @annotation(…TimedNoRet)
  noRet.a()
    [noret] NoRetService.a() · getAnnotation → null
      ann.value() 를 읽는다
    → NullPointerException · 찍힌 줄 1
      Cannot invoke "TimedNoRet.value()" because "ann" is null

## (3) 매개변수로 묶는 애스펙트 @annotation(t) · TimedNoRet t
  noRet.a()
    → "a 본문" · 찍힌 줄 0
    noRet 이 프록시인가: false

## (4) 내 스테레오타입 — @Component 를 메타로 단 어노테이션을 붙인 클래스, 패키지 스캔
  @MyService      (RUNTIME)       → StereoOk    빈 1개
  @MyServiceNoRet (@Retention 없음) → StereoNoRet 빈 0개
```

</details>

- **(2) 어드바이스는 돈다.** 줄이 찍혔다. 그런데 안에서 꺼낸 어노테이션은 `null`이고, `ann.value()`에서 NPE가 나서 **업무 호출 `noRet.a()` 자체가 실패했다.** "줄이 찍히니 됐다"가 아니다.
- 왜 돌까. AspectJ는 찾는 어노테이션이 `RUNTIME`이 아니면 **클래스 파일을 직접 열어** 읽는다(aspectjweaver 소스 `Java15AnnotationFinder.getAnnotations`). 클래스 파일에는 `RuntimeInvisibleAnnotations`로 적혀 있다(`javap`, runbook ④-2). 리플렉션은 그 칸을 안 본다. 같은 어노테이션을 두 읽는 쪽이 다르게 본 것이다.
- **(3) 묶으면 돌지 않는다.** 묶으려면 실행 중에 어노테이션 객체가 있어야 해서다. 이번에도 조용하다. 이유는 2-2와 같은 DEBUG 로그에만 있다. `error Annotation type com.example.demo.notes.aop.TimedNoRet does not have runtime retention`(runbook ④-3).
- **(4) 내 스테레오타입은 빈이 안 된다.** 오류 없이 빈 0개다. 이 실험에는 그 클래스를 주입받는 곳이 없어서 앱도 멀쩡히 떴다. 문제는 그 빈을 쓰는 쪽에서야 드러난다.

세 증상이 다 다르다. 돌다가 NPE, 조용히 0줄, 빈 0개. 그래서 **"안 먹는다"를 보면 `@Retention(RUNTIME)`부터 확인한다.** 가장 싸게 확인할 수 있는 곳이다.

---

## 5. 어디에 붙였나 — 인터페이스 · 클래스 · 프록시 클래스

> 기초 12 1-3의 조건 ③ — **붙인 자리가 읽는 쪽이 찾는 자리인가.** JDK의 `getAnnotation`이 인터페이스 메서드를 안 본다는 것은 [기초 12 6-1](../basics/12-annotations.md#6-1-inherited--클래스와-메서드)의 (사)에서 봤다. 여기서는 Spring AOP가 어디를 보는지 잰다.

```java
public interface PayApi {
    @Timed("인터페이스") String pay();  // 인터페이스 메서드에만
    String charge();
}

@Tagged @TaggedPlain                       // 5-4
public static class PayService implements PayApi {
    public String pay() { return "pay 본문"; }
    // 구현 메서드에만
    @Timed("구현") public String charge() { return "charge 본문"; }
}

@Timed("클래스")                            // 5-3
public static class ClassLevelService {
    public String a() { return "a 본문"; }
}
```

애스펙트 `InspectAspect`는 1-1의 `TimedAspect`와 같은 포인트컷이고, 고른 메서드에서 `@Timed`를 세 가지로 꺼내 찍는다(5-2). 클래스에 붙은 것을 고르는 `WithinAspect`(5-3)도 같이 올린다. 이 묶음을 세 번 띄운다. (1) Boot 기본값(CGLIB), (2) `spring.aop.proxy-target-class=false`(인터페이스가 있으면 JDK 동적 프록시), (3) (2)에서 애스펙트만 값을 매개변수로 묶는 모양으로 바꿈.

```bash
./gradlew -q aopLab -Pscenario=where
```

### 5-1. 인터페이스 메서드에 붙이면

**예측**: `pay.pay()`(인터페이스 메서드에만 `@Timed`)는 몇 줄일까? (1) CGLIB와 (2) JDK 프록시에서 다를까? 1절 질문 10이다. JDK 프록시는 인터페이스를 구현한 객체이니 인터페이스 메서드를 직접 보지 않을까?

<details>
<summary>답 펼치기 (출력의 (1) · (2)에서 pay.pay() 부분)</summary>

```text
## (1) 기본 설정 — CGLIB 프록시 (proxy-target-class=true)
  …
  pay.pay()     — @Timed("인터페이스")는 인터페이스 메서드에만
    → "pay 본문" · 찍힌 줄 0
  …
## (2) spring.aop.proxy-target-class=false — 인터페이스가 있으면 JDK 동적 프록시
  …
  pay.pay()     — @Timed("인터페이스")는 인터페이스 메서드에만
    → "pay 본문" · 찍힌 줄 0
```

</details>

- **둘 다 0줄이다.** `@annotation(…)` 포인트컷은 **실제로 실행되는 메서드**(구현 클래스의 `pay()`)에 붙은 것을 본다. 인터페이스 메서드의 어노테이션은 구현 메서드로 물려 내려오지 않는다. JDK 프록시로 바꿔도 같았다.
- 어느 프레임워크가 인터페이스까지 찾아 주는지는 **읽는 쪽마다 다르다.** 7절의 `HandlerMethod`는 찾는다. Spring의 `@Transactional` · `@Cacheable`처럼 자기 규칙으로 찾는 읽는 쪽도 있다(이 노트에서는 재지 않았다). 내 애스펙트에 기대려면 **구현 클래스의 메서드에** 붙인다.

### 5-2. 값을 꺼낼 때 — 어느 `Method`를 받았나

`charge()`는 구현 메서드에 `@Timed("구현")`이 있으니 줄은 찍힌다. 문제는 어드바이스 **안에서** 값을 꺼낼 때다. `InspectAspect`는 세 가지로 꺼낸다.

```java
Method sig  = ((MethodSignature) pjp.getSignature()).getMethod();
Method most = AopUtils.getMostSpecificMethod(sig, pjp.getTarget().getClass());
sig.getAnnotation(Timed.class);                                  // ①
most.getAnnotation(Timed.class);                                 // ②
AnnotatedElementUtils.findMergedAnnotation(most, Timed.class);   // ③
```

**예측**: JDK 프록시인 (2)에서 ①은 무엇을 줄까? `@Timed("구현")`일까, `null`일까? 1절 질문 11이다.
힌트: JDK 프록시는 `PayApi`를 구현한 객체다. 호출은 어느 클래스의 `charge`로 들어왔을까.

<details>
<summary>답 펼치기 (출력의 (1) · (2) · (3)에서 pay.charge() 부분)</summary>

```text
## (1) 기본 설정 — CGLIB 프록시 (proxy-target-class=true)
  pay.charge()  — @Timed("구현")은 구현 클래스 메서드에만
    [timed] PayService.charge()
      signature.getMethod()   = PayService.charge() · getAnnotation → "구현"
      getMostSpecificMethod   = PayService.charge() · getAnnotation → "구현"
      findMergedAnnotation(위) → "구현"
    → "charge 본문" · 찍힌 줄 1

## (2) spring.aop.proxy-target-class=false — 인터페이스가 있으면 JDK 동적 프록시
  pay.charge()  — @Timed("구현")은 구현 클래스 메서드에만
    [timed] PayApi.charge()
      signature.getMethod()   = PayApi.charge() · getAnnotation → null
      getMostSpecificMethod   = PayService.charge() · getAnnotation → "구현"
      findMergedAnnotation(위) → "구현"
    → "charge 본문" · 찍힌 줄 1

## (3) (2)와 같고, 애스펙트만 값을 매개변수로 묶는 모양 @annotation(timed)
  pay.charge()  — @Timed("구현")은 구현 클래스 메서드에만
    [timed:구현] PayApi.charge()
    → "charge 본문" · 찍힌 줄 1
```

</details>

- **JDK 프록시에서 ①은 `null`이다.** `signature.getMethod()`가 준 것이 인터페이스의 `PayApi.charge()`라서다. 포인트컷은 구현 메서드를 보고 골랐는데, 어드바이스가 받은 `Method`는 인터페이스 것이다. 여기서 `.value()`를 부르면 4절처럼 NPE다.
- **CGLIB에서는 ①도 된다.** 그래서 Boot 기본값(CGLIB)에서 짜고 잘 돌던 애스펙트가, 누가 `proxy-target-class=false`로 바꾸거나 JDK 프록시를 쓰는 환경으로 옮기면 ①에서 `null`을 받아 NPE가 난다.
- **안전한 모양은 둘이다.** ② `AopUtils.getMostSpecificMethod`로 구현 메서드를 다시 찾는다. 또는 (3)처럼 **포인트컷에서 매개변수로 묶는다**(`@annotation(timed)` + `Timed timed`). 묶으면 프록시 종류와 상관없이 값이 들어왔다. 값을 쓰는 애스펙트는 묶는 모양을 기본으로 한다.

### 5-3. 클래스에 붙이면 — `@annotation`과 `@within`

**예측**: `ClassLevelService`는 클래스에만 `@Timed("클래스")`가 있다. `c.a()`를 부르면 `@annotation(…Timed)`(`[timed]`)와 `@within(…Timed)`(`[within]`) 중 어느 줄이 찍힐까? 1절 질문 12다.

<details>
<summary>답 펼치기</summary>

```text
  c.a()
    [within] ClassLevelService.a()
    → "a 본문" · 찍힌 줄 1
```

(1) · (2) · (3) 모두 같았다.

</details>

`@annotation`은 **메서드에 붙은 것**만, `@within`은 **메서드를 선언한 클래스에 붙은 것**을 본다. "클래스에 붙이면 모든 메서드에"를 원하면 포인트컷을 `@annotation(…) || @within(…)`처럼 둘 다 쓴다. 어노테이션의 `@Target`에 `TYPE`도 넣어야 클래스에 붙일 수 있다(1-1의 `@Timed`).

### 5-4. 프록시 클래스에서 클래스 어노테이션 찾기

애스펙트가 아니라 **다른 코드**가 빈의 클래스를 보고 어노테이션을 찾을 때가 있다(감사 · 권한 유틸, 빈 목록을 도는 시작 코드). 그 코드가 받는 것은 프록시다. `PayService`에 `@Tagged`(`@Inherited` 있음)와 `@TaggedPlain`(없음)을 붙였다.

**예측**: CGLIB 프록시인 (1)에서 `pay.getClass().getAnnotation(…)`은 둘 중 무엇을 찾을까? JDK 프록시인 (2)에서는? 힌트: CGLIB 프록시는 `PayService`의 **자식 클래스**다. [기초 12 6-1](../basics/12-annotations.md#6-1-inherited--클래스와-메서드)의 (가)를 떠올린다.

<details>
<summary>답 펼치기</summary>

```text
## (1) 기본 설정 — CGLIB 프록시 (proxy-target-class=true)
  pay 의 클래스: com.example.demo.notes.aop.Services$PayService$$SpringCGLIB$$0
    isAopProxy=true · isCglibProxy=true · isJdkDynamicProxy=false
    AopUtils.getTargetClass(pay)  = PayService
    ClassUtils.getUserClass(pay)  = PayService
    proxiedUserInterfaces         = [SpringProxy]
  …
    pay.getClass().getAnnotation(Tagged)        → @Tagged   (@Inherited 있음)
    pay.getClass().getAnnotation(TaggedPlain)   → null   (@Inherited 없음)
    AnnotationUtils.findAnnotation(그 클래스, TaggedPlain) → @TaggedPlain
    AopUtils.getTargetClass(pay).getAnnotation(TaggedPlain) → @TaggedPlain

## (2) spring.aop.proxy-target-class=false — 인터페이스가 있으면 JDK 동적 프록시
  pay 의 클래스: jdk.proxy2.$Proxy52
    isAopProxy=true · isCglibProxy=false · isJdkDynamicProxy=true
    AopUtils.getTargetClass(pay)  = PayService
    ClassUtils.getUserClass(pay)  = $Proxy52
    proxiedUserInterfaces         = [PayApi]
  …
    pay.getClass().getAnnotation(Tagged)        → null   (@Inherited 있음)
    pay.getClass().getAnnotation(TaggedPlain)   → null   (@Inherited 없음)
    AnnotationUtils.findAnnotation(그 클래스, TaggedPlain) → null
    AopUtils.getTargetClass(pay).getAnnotation(TaggedPlain) → @TaggedPlain
```

</details>

- **CGLIB 프록시의 `getClass()`는 자식 클래스라서, `@Inherited`가 있는 것만 보인다.** `@TaggedPlain`은 `null`이다. 흔히 "프록시에서는 클래스 어노테이션을 놓칠 수 있다"고 하는 것이 이 경우다. 붙인 어노테이션에 `@Inherited`가 있느냐로 갈린다.
- **JDK 프록시의 `getClass()`는 `$Proxy52`라서 둘 다 안 보인다.** `ClassUtils.getUserClass`도 JDK 프록시는 풀지 못하고 `$Proxy52`를 그대로 준다. `AnnotationUtils.findAnnotation`(부모 클래스까지 찾는 Spring 유틸)도 `null`이다.
- **어느 프록시든 되는 것은 `AopUtils.getTargetClass(빈)`이다.** 프록시 뒤의 진짜 클래스(`PayService`)를 준다. 빈의 클래스를 보고 어노테이션을 찾는 코드는 이것부터 부른다.
- **프록시 클래스 이름.** Spring 6.2.19의 CGLIB 프록시는 `원래이름$$SpringCGLIB$$0`이다. Spring 5 시절 글의 `$$EnhancerBySpringCGLIB$$…`는 옛 이름이다. JDK 프록시의 번호(`$Proxy52`)는 그 JVM이 프록시 클래스를 만든 순서로 매긴다. 세 번 돌린 이 실험에서는 같았지만, 코드 · 의존성이 바뀌면 달라진다. 이름 글자로 프록시를 판정하지 말고 `AopUtils.isAopProxy`를 쓴다.

---

## 6. 합성 어노테이션 — `@GetMapping` 위의 `@RequestMapping`

> 조건 ③의 다른 모양 — 어노테이션을 **직접** 붙이지 않고, 다른 어노테이션 **위에** 붙였다(메타 어노테이션). JDK의 `getAnnotation`이 메타 어노테이션을 따라 올라가지 않는다는 것은 [기초 12 6-3](../basics/12-annotations.md#6-3-어노테이션-위의-어노테이션)에서 봤다.

[Spring 기초 6절 조합 공식](../spring-fundamentals/concept.md#조합-공식)에 `@GetMapping` = `@RequestMapping(method = GET)`이 있다. `@GetMapping`의 선언에 `@RequestMapping(method = GET)`이 붙어 있고, `@GetMapping`의 `value` · `path`는 `@AliasFor`로 `@RequestMapping`의 같은 이름 요소에 이어져 있다(spring-web 6.2.19 소스). `@RequestMapping` 안에서는 다시 `value`와 `path`가 서로의 별칭이다. `@AliasFor`는 "이 요소의 값을 저 어노테이션의 저 요소로 넘긴다"는 Spring의 표시다. JDK는 모른다.

이것을 흉내 낸 내 합성 어노테이션이다.

```java
@Timed                                   // 메타 어노테이션
@Retention(RUNTIME) @Target(METHOD)
public @interface TimedOrder {
    @AliasFor(annotation = Timed.class, attribute = "value")
    String value() default "";
}
// TimedOrderNoAlias: 위와 같고 @AliasFor 한 줄만 없다

public static class MetaService {
    @TimedOrder("주문")         public String place()  { … }
    @TimedOrderNoAlias("환불")  public String refund() { … }
    @Timed("직접")              public String direct() { … }
}
```

**예측**: 세 가지를 묻는다. 1절 질문 13이 셋째다.

- `@GetMapping("/orders")`만 붙은 `list()`에서 JDK `getAnnotation(RequestMapping.class)`는? Spring의 `findMergedAnnotation`은 `path`까지 줄까?
- `place()`에서 `findMergedAnnotation(m, Timed.class).value()`는 `"주문"`일까, `""`일까? `refund()`는?
- 애스펙트 셋을 같이 올린다. `@annotation(…Timed)`(`[timed]`), `@annotation(…TimedOrder)`(`[timed-order]`), AspectJ의 메타 문법 `execution(@(@…Timed *) * *(..))`(`[meta-pattern]`, "`@Timed`가 붙은 어노테이션이 붙은 메서드"). `place()` · `refund()` · `direct()`는 각각 어느 줄이 찍힐까?

```bash
./gradlew -q aopLab -Pscenario=meta
```

<details>
<summary>답 펼치기</summary>

```text
## (1) @GetMapping 만 붙은 메서드에서 @RequestMapping 찾기
  OrderController.list() 에 붙은 것: [@GetMapping]
  list.getAnnotation(GetMapping.class)     → @GetMapping(value=[/orders], path=[])
  list.getAnnotation(RequestMapping.class) → null
  AnnotationUtils.findAnnotation(…)        → @RequestMapping(method=[GET], value=[], path=[])
  AnnotatedElementUtils.findMergedAnnotation(…) → @RequestMapping(method=[GET], value=[/orders], path=[/orders])

## (2) 내 합성 어노테이션 — @TimedOrder("주문") · @TimedOrderNoAlias("환불") · @Timed("직접")
  place() getAnnotation(Timed) → null           findMergedAnnotation(Timed) → @Timed("주문")
  refund() getAnnotation(Timed) → null           findMergedAnnotation(Timed) → @Timed("")
  direct() getAnnotation(Timed) → @Timed("직접")   findMergedAnnotation(Timed) → @Timed("직접")

## (3) 애스펙트 셋을 함께 — @annotation(Timed) · @annotation(TimedOrder) · execution(@(@Timed *) …)
  meta.place()   — @TimedOrder("주문")
    [timed-order] MetaService.place()
    [meta-pattern] MetaService.place()
    → "place 본문" · 찍힌 줄 2
  meta.refund()  — @TimedOrderNoAlias("환불")
    [meta-pattern] MetaService.refund()
    → "refund 본문" · 찍힌 줄 1
  meta.direct()  — @Timed("직접")
    [timed] MetaService.direct()
    → "direct 본문" · 찍힌 줄 1
```

</details>

- **(1) JDK는 `null`, Spring의 `findMergedAnnotation`은 `path=[/orders]`까지 준다.** JDK `getAnnotation(GetMapping.class)`도 `path`가 `[]`다. `@AliasFor`로 이어 둔 값을 JDK는 모른다.
- **`AnnotationUtils.findAnnotation`과 `findMergedAnnotation`은 다르다.** 둘 다 `@RequestMapping`을 찾지만, `findAnnotation`은 `@GetMapping`의 선언에 적힌 그대로(`method=[GET]`, `path=[]`)를 준다. 붙인 곳의 값(`/orders`)을 합쳐 주는 것은 `findMergedAnnotation`이다. 값을 읽을 때는 **Merged** 쪽을 쓴다.
- **(2) `@AliasFor`가 없으면 값이 안 넘어간다.** `refund()`의 `@Timed`는 찾았지만 `value`가 `""`다. `"환불"`은 `@TimedOrderNoAlias`에 남았다.
- **(3) `@annotation(…Timed)`는 메타로 붙은 것을 못 고른다.** `place()` · `refund()`에 `[timed]`가 없다. AspectJ의 포인트컷은 Spring의 합성 규칙을 모른다. 고르려면 합성 어노테이션 이름을 따로 적거나(`[timed-order]`) AspectJ의 메타 문법(`[meta-pattern]`)을 쓴다. 메타 문법은 읽는 사람이 드물어서, 합성 어노테이션을 만들 일이 있으면 포인트컷에 이름을 하나씩 `||`로 잇는 쪽이 낫다.

정리하면 **Spring이 읽는 어노테이션(`@GetMapping` · `@Service` · `@Transactional`)은 합성해도 되고, 내 애스펙트가 `@annotation`으로 읽는 어노테이션은 합성하면 빠진다.** 읽는 쪽이 누구냐로 갈린다.

---

## 7. 인터셉터에서 읽기 — `HandlerMethod`

> 읽는 쪽이 애스펙트가 아니라 **인터셉터**일 때. 인터셉터는 디스패처 서블릿 안에서 "어떤 컨트롤러 메서드가 처리할지" 아는 상태로 돈다([Spring 기초 5절 Filter와 Interceptor의 차이](../spring-fundamentals/concept.md#filter와-interceptor의-차이)). 컨트롤러 메서드의 어노테이션으로 권한 · 로그를 정하는 코드가 여기 산다.

`HandlerInterceptor.preHandle(요청, 응답, handler)`의 `handler`는 대개 `HandlerMethod`(컨트롤러 메서드 하나를 감싼 객체)다. 인터셉터가 다섯 가지로 `@Timed`를 찾고 찍는다(응답은 바꾸지 않는다).

```java
public boolean preHandle(HttpServletRequest req, HttpServletResponse res,
                         Object handler) {
    if (!(handler instanceof HandlerMethod hm)) { … return true; }
    hm.getMethod().getAnnotation(Timed.class);        // JDK
    hm.getMethodAnnotation(Timed.class);              // Spring
    hm.hasMethodAnnotation(Timed.class);
    hm.getBeanType().getAnnotation(Timed.class);      // 컨트롤러 클래스
    AnnotatedElementUtils.findMergedAnnotation(hm.getBeanType(), Timed.class);
    return true;
}
```

| 주소       | 컨트롤러 · 붙인 곳                                                   |
| ---------- | -------------------------------------------------------------------- |
| `/a`       | 메서드에 `@Timed("a")`                                               |
| `/b`       | 메서드에 `@TimedOrder("b")`(6절의 합성)                              |
| `/c`       | 없음                                                                 |
| `/admin/x` | 컨트롤러 **클래스**에 `@Timed("클래스")`, 메서드에는 없음            |
| `/spec`    | **인터페이스** `ApiSpec`의 메서드에 `@Timed("spec")` · `@GetMapping` |
| `/nope`    | 없는 주소                                                            |
| `/naive/nope` | 없는 주소. 이 경로에만 **확인 없이** `(HandlerMethod) handler`로 바꾸는 인터셉터를 하나 더 걸었다 |

**예측**: `hm.getMethodAnnotation(Timed.class)`는 `/b` · `/admin/x` · `/spec`에서 각각 찾을까? `/nope`에서 `handler`는 `HandlerMethod`일까? `/naive/nope`의 상태 코드는? 1절 질문 14 · 15다.

실험 서버는 `127.0.0.1:18330`에 뜬다(8080은 쓰지 않는다).

```bash
./gradlew -q aopLab -Pscenario=web
```

<details>
<summary>답 펼치기 (/b · /admin/x · /spec · /nope 부분)</summary>

```text
GET /b
    preHandle REQUEST /b
      handler = OrderController.b()
      hm.getMethod().getAnnotation(Timed)  → null
      hm.getMethodAnnotation(Timed)        → @Timed("b") · hasMethodAnnotation=true
      hm.getBeanType().getAnnotation(Timed) → null
      findMergedAnnotation(beanType, Timed) → null
  → 200
GET /admin/x
    preHandle REQUEST /admin/x
      handler = AdminController.x()
      hm.getMethod().getAnnotation(Timed)  → null
      hm.getMethodAnnotation(Timed)        → null · hasMethodAnnotation=false
      hm.getBeanType().getAnnotation(Timed) → @Timed("클래스")
      findMergedAnnotation(beanType, Timed) → @Timed("클래스")
  → 200
GET /spec
    preHandle REQUEST /spec
      handler = SpecController.spec()
      hm.getMethod().getAnnotation(Timed)  → null
      hm.getMethodAnnotation(Timed)        → @Timed("spec") · hasMethodAnnotation=true
      hm.getBeanType().getAnnotation(Timed) → null
      findMergedAnnotation(beanType, Timed) → null
  → 200
GET /nope
    preHandle REQUEST /nope
      handler = ResourceHttpRequestHandler (HandlerMethod 아님)
      (HandlerMethod) handler → ClassCastException
    preHandle ERROR /error
      handler = BasicErrorController.error()
      hm.getMethod().getAnnotation(Timed)  → null
      hm.getMethodAnnotation(Timed)        → null · hasMethodAnnotation=false
      hm.getBeanType().getAnnotation(Timed) → null
      findMergedAnnotation(beanType, Timed) → null
  → 404
GET /naive/nope
    preHandle REQUEST /naive/nope
      handler = ResourceHttpRequestHandler (HandlerMethod 아님)
      (HandlerMethod) handler → ClassCastException
ERROR [[dispatcherServlet]] Servlet.service() for servlet [dispatcherServlet] …
  threw exception [Request processing failed: java.lang.ClassCastException:
  class …ResourceHttpRequestHandler cannot be cast to class …HandlerMethod …]
    preHandle ERROR /error
      handler = BasicErrorController.error()
      …
  → 500
```

(`ERROR` 줄은 한 줄인데 접고 줄였다. 스택 트레이스는 찍지 않게 했다.) `/a` · `/c`를 포함한 전체는 [runbook ⑦](runbook.md#-인터셉터--web).

</details>

- **`getMethodAnnotation`은 합성(`/b`)과 인터페이스 메서드(`/spec`)까지 찾는다.** JDK `getMethod().getAnnotation`은 둘 다 `null`이다. `HandlerMethod`가 Spring의 "찾아 합치는" 규칙으로 읽기 때문이다. 5-1에서 내 애스펙트가 못 본 인터페이스 메서드를, 같은 Spring 안의 다른 읽는 쪽은 본다. 읽는 쪽마다 규칙이 다르다는 것이 이것이다.
- **클래스에 붙인 것(`/admin/x`)은 `getMethodAnnotation`이 못 찾는다.** 이름 그대로 메서드만 본다. "컨트롤러 전체에 붙이면 메서드마다"를 원하면 `hm.getBeanType()`에서 따로 찾고, 메서드 쪽을 먼저 본다(메서드에 붙인 것이 클래스 것을 이기게).
- **`handler`가 늘 `HandlerMethod`는 아니다.** 없는 주소(`/nope`)는 정적 파일 처리기 `ResourceHttpRequestHandler`가 받는다. 확인 없이 바꾸는 인터셉터를 건 `/naive/nope`은 `ClassCastException`으로 ERROR 로그가 남고, 404여야 할 요청이 **500**이 됐다. `instanceof`로 먼저 거른다.
- **한 요청에 `preHandle`이 두 번 돌 수 있다.** 404가 되자 Tomcat이 Boot가 등록한 `/error`로 한 번 더 보냈고(`ERROR` 디스패치, [예외가 HTTP 응답이 될 때 2절](../error-response/concept.md#2-아무것도-안-했을-때--boot의-기본-응답)), 인터셉터가 그 요청도 받았다. 인터셉터에서 횟수를 세거나 감사 로그를 남긴다면 `DispatcherType`을 본다.

---

## 8. 할 수 있다 · PR에서 물어볼 것

이 노트를 끝내면 손으로 할 수 있는 것. 명령과 출력은 [runbook.md](runbook.md)에 있다.

- [ ] **노트를 닫고**, "애스펙트를 만들었는데 줄이 안 찍힌다"를 받았을 때 볼 순서(애스펙트가 빈인가 → 포인트컷이 고르는가 → 호출이 프록시를 거치나 → `@Retention` → 붙인 자리 · 합성)를 적고, 각 단계에서 실행할 확인 하나(`AopUtils.isAopProxy`, DEBUG 로그, `javap -v`, `getMostSpecificMethod`)를 짝지어 말한다(2 ~ 6절).
- [ ] 2-5의 직접 해 보기처럼, 처음 보는 어노테이션의 읽는 쪽을 `grep` 둘(포인트컷 문자열 · `이름.class`)로 찾고, 이름만 있는 포인트컷(`@annotation(timed)`)은 매개변수 타입으로 읽는다(2-5).
- [ ] 3절의 열 가지 부르기에서 `[timed]` 줄 수를 **노트를 닫고** 적고, `final`이 필드에 따라 0줄 또는 NPE가 되는 이유를 프록시 객체의 빈 필드로 설명한다(3절).
- [ ] 값을 꺼내는 애스펙트를 `@annotation(timed)` + `Timed timed`로 묶는 모양으로 짜고, `-Pscenario=where`의 (2) · (3)으로 JDK 프록시에서도 값이 들어오는 것을 확인한다(5-2).
- [ ] 인터셉터에서 `instanceof HandlerMethod`로 거른 뒤, 메서드 → 컨트롤러 클래스 순서로 `@Timed`를 찾는 `preHandle`을 짠다(7절).

PR에서 이런 코드를 보면 물어볼 것.

| 코드                                                              | 물어볼 것                                                                                                   |
| ----------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------- |
| 새 `@interface` (런타임에 읽힌다)                                 | `@Retention(RUNTIME)`이 있나? 없으면 애스펙트는 돌다가 NPE, 묶기는 0줄, 스테레오타입은 빈 0개(4절)          |
| 새 `@Aspect`                                                      | `@Component`가 있나? 프록시가 생겼는지 확인하는 테스트가 있나?(2-1 · 2-2)                                   |
| 포인트컷 `@annotation(Timed)` 같은 짧은 이름 · 손으로 친 패키지    | 오타 · 다른 패키지면 조용히 0줄이다. 패키지까지 다 썼나?(2-2)                                               |
| 어노테이션을 인터페이스 메서드에만 붙임                           | 읽는 쪽이 인터페이스까지 찾나? 내 `@annotation` 애스펙트라면 0줄이다(5-1, 7)                                |
| 어드바이스 안의 `signature.getMethod().getAnnotation(…)`          | JDK 프록시에서 `null`이다. 매개변수로 묶거나 `getMostSpecificMethod`를 쓰나?(5-2)                           |
| 같은 클래스 안에서 부르는 어노테이션 메서드 · `private` · `final` · `static` | 프록시를 거치나? `final`이 필드를 쓰면 NPE다. 다른 빈으로 뺄 수 있나?(3절)                       |
| 내 어노테이션을 다른 어노테이션 위에 올림(합성)                   | 읽는 쪽이 `@annotation`이면 빠진다. `@AliasFor`가 있나?(6절)                                                |
| 빈 · 프록시의 `getClass()`로 클래스 어노테이션을 찾는 코드         | 프록시면 `@Inherited` 없는 것은 `null`이다. `AopUtils.getTargetClass`를 쓰나?(5-4)                          |
| 인터셉터의 `(HandlerMethod) handler`                              | 정적 파일 · 404면 `ClassCastException` → 500이다. `instanceof`로 거르나? `/error`에서도 도는 것을 아나?(7절) |

---

## 9. 핵심 정리 · 지금은 건너뛰어도 되는 것

<details>
<summary>핵심 정리 (복습용, 1절 답 맞춰 보기)</summary>

1. 안 찍힌다(0줄). `@Aspect`는 스캔 대상이 아니다. `@Component`를 같이 붙인다.
2. **② 앱은 뜨고 0줄.** WARN도 없다. 이유는 `org.springframework.aop.aspectj` DEBUG 로그에만 있다. 짧은 이름은 애스펙트와 같은 패키지에서만 찾는다.
3. 찍힌다. Boot의 `AopAutoConfiguration`이 켠다(aspectjweaver가 있고 `spring.aop.auto`가 `false`가 아니면). `spring.aop.auto=false`면 0줄.
4. 0줄. `this`는 프록시가 아니다. `self` 주입이면 2줄, 다른 빈으로 빼는 것이 가장 읽기 쉽다.
5. 1줄. CGLIB 프록시는 `protected` · package-private도 덮어쓴다. `private` · `static`은 0줄.
6. **0줄, 필드를 쓰면 NPE.** 호출이 프록시 객체 자신의 메서드로 가고, 그 객체의 필드는 비어 있다. 경고는 DEBUG뿐.
7. 1줄. 주입받은 것은 완성된 프록시다. 자기 `@PostConstruct`의 `this.` 호출만 0줄.
8. **돈다(1줄).** AspectJ가 클래스 파일을 직접 읽었다. 그러나 안의 `getAnnotation`은 `null` → 업무 호출이 NPE로 실패.
9. 안 돈다(0줄). 묶으려면 실행 중 객체가 필요하다. 이유는 DEBUG 로그에만(`does not have runtime retention`).
10. 0줄. CGLIB · JDK 모두 같았다. `@annotation`은 실행되는 구현 메서드를 본다.
11. **`null`.** JDK 프록시에서 `signature.getMethod()`는 인터페이스 메서드다. 묶는 모양이나 `getMostSpecificMethod`를 쓴다.
12. 안 고른다. `@within(…)`이 고른다.
13. 안 고른다. 합성 이름을 따로 쓰거나 `execution(@(@…Timed *) * *(..))`. Spring 유틸 `findMergedAnnotation`은 찾고, `@AliasFor`가 있어야 값이 넘어온다.
14. 못 찾는다. `hm.getBeanType()`에서 따로 찾는다. 반면 합성 · 인터페이스 메서드에 붙인 것은 `getMethodAnnotation`이 찾는다.
15. `ResourceHttpRequestHandler`라 `ClassCastException`. 확인 없이 바꾸면 404가 500이 된다(`/naive/nope`). 404 뒤 `/error`로 `preHandle`이 한 번 더 돈다.

</details>

**지금은 건너뛰어도 되는 것**

| 지금은 건너뛰어도 되는 것                                              | 언제 볼까                                                                                                                                  |
| ---------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------ |
| AspectJ 컴파일 타임 · 로드 타임 위빙(ajc · `-javaagent`)               | 자기 호출 · `private` · `final`에도 애스펙트를 꼭 걸어야 할 때. 프록시 없이 바이트코드를 고친다. 재지 않았다                              |
| 포인트컷 문법 전체(`execution` · `within` · `args` · `bean` · `&&` 조합) | 어노테이션 말고 패키지 · 이름 패턴으로 고를 때. Spring 문서 "Declaring a Pointcut"                                                       |
| 애스펙트가 둘 이상일 때의 순서(`@Order`)                               | 같은 메서드에 `@Timed` 애스펙트와 `@Transactional`이 함께 걸려, "시간에 커밋이 들어가나"가 궁금할 때. 이 노트의 6절 (3)은 순서를 정하지 않았다 |
| `AopContext.currentProxy()`(`exposeProxy = true`)                      | 다른 빈으로 빼지 못하는 자기 호출을 프록시로 돌려야 할 때. 3절의 `self` 주입과 같은 목적. 재지 않았다                                     |
| `@Transactional` · `@Cacheable`이 인터페이스 메서드의 어노테이션을 보나 | 인터페이스에 붙인 Spring 어노테이션이 먹는지 헷갈릴 때. 그 읽는 쪽의 규칙이라 이 노트의 5-1과 다를 수 있다. 재지 않았다                    |
| `final class`인 빈에 애스펙트를 걸 때                                  | CGLIB는 자식 클래스를 만들어야 하니 클래스 자체가 `final`이면 막힌다. Kotlin은 기본이 `final`이다([캐시 3-2](../cache/concept.md#3-2-읽는-법)). 재지 않았다 |
| 메서드 매개변수에 붙인 어노테이션 읽기(`@args` · `getParameterAnnotations`) | `@Masked String password` 같은 매개변수 꼬리표를 만들 때                                                                                 |

**이 노트가 확인하지 못한 것**

- **버전에 따른 차이.** 포인트컷 오류가 조용한 것은 Spring 6.2.19에서 잰 결과와 그 버전의 소스다. 언제부터 이렇게 바뀌었는지는 확인하지 않았다.
- **레포 앱(`src/main`)에서 애스펙트.** 2-4의 "JPA가 있으면 스타터 없이도 된다"는 의존성 그래프와 자동 설정 조건으로 본 것이고, 레포 앱을 띄워 애스펙트를 걸어 보지는 않았다.
- **애스펙트와 `@Transactional`이 함께 걸린 메서드.** 두 프록시 일의 순서와 시간 측정 범위는 재지 않았다.
- **WebFlux.** 인터셉터 대신 `WebFilter`를 쓰는 리액티브 스택은 보지 않았다.

**더 보기**

- [runbook.md](runbook.md) — 명령 · 원본 출력 · DEBUG 로그 · `javap` · 확인한 것과 추론
- 실험 코드: [`src/aop/java/com/example/demo/notes/aop/`](../../../src/aop/java/com/example/demo/notes/aop/README.md)
- 관련: [기초 12 어노테이션](../basics/12-annotations.md) — 이 노트가 깨 본 세 조건의 원리 · [트랜잭션 8절](../transactions/concept.md#8-spring-transactional은-어떻게-동작하나--프록시) · [캐시 3절](../cache/concept.md#3-cacheable이-안-걸리는-호출) — 같은 프록시가 `@Transactional` · `@Cacheable`에서 · [예외가 HTTP 응답이 될 때](../error-response/concept.md) — 7절의 `/error` 디스패치

**이전 / 다음**

- 이전: [예외가 HTTP 응답이 될 때](../error-response/concept.md) — 같은 부모(Spring 기초)의 실무 노트. 7절의 `/error` 두 번째 디스패치가 거기서 나온다
- 다음: [스레드 모델](../thread-model/concept.md) — 요청 하나를 누가(어느 스레드가) 처리하나
- 추천 경로로 이어 가면: [트랜잭션 · 동시성](../transactions/concept.md) — 3절의 프록시가 `@Transactional`을 어떻게 동작시키는지
