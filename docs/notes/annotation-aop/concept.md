# 내 어노테이션이 안 먹을 때 — 읽는 쪽 · 프록시 · 보존 정책 · 붙인 자리 · 합성 · 인터셉터

> **실무 노트** — [Spring 기초 3절 ⑧ 프록시](../spring-fundamentals/concept.md#이-왜-중요한가--프록시)와 [기초 12 어노테이션](../basics/12-annotations.md)이 미뤄 둔 주제다. 직접 만든 `@Timed`를 애스펙트(aspect)와 인터셉터로 읽게 하고, 기초 12의 "먹었다" 세 조건을 하나씩 깨서 **줄이 찍히나**를 센다. 공통 로그 · 권한 · 감사 어노테이션을 만들거나 PR에서 볼 때 쓴다.

`@Timed`를 붙이고 애스펙트도 만들었는데 줄이 하나도 안 찍힌다. **누가 그 어노테이션을 읽고, 호출이 그쪽을 지나가나**의 문제라 붙인 코드만 봐서는 답이 안 나온다. 시나리오마다 작은 Spring Boot 컨텍스트를 띄우고, 애스펙트가 찍은 줄을 센다(시간은 재지 않는다).

가져갈 것은 셋이다. 안 먹을 때 보는 **순서**([8-1 표](#8-1-안-먹을-때-보는-순서)), 실패가 대개 **조용하다**는 것(오류도 경고도 없이 0줄), 값을 꺼낼 때 쓸 **Spring 쪽 도구**(`AopUtils` · `AnnotatedElementUtils` · `HandlerMethod`)다.

절차 · 원본 출력은 [runbook.md](runbook.md), 코드는 [`src/aop`](../../../src/aop/java/com/example/demo/notes/aop/README.md), 용어는 [용어집 어노테이션](../basics/glossary.md#어노테이션).

> **먼저 읽으면 좋은 것**
>
> - [기초 12 1-3 "어노테이션이 먹었다"고 말할 수 있을 때](../basics/12-annotations.md#1-3-어노테이션이-먹었다고-말할-수-있을-때) **(가장 중요)** — 2 ~ 6절이 그 표의 조건 ① · ② · ③을 차례로 깬다
> - [기초 12 5-2](../basics/12-annotations.md#5-2-프록시를-직접-만든다--호출-가로채기) · [캐시 3절](../cache/concept.md#3-cacheable이-안-걸리는-호출) — 프록시는 바깥 호출만 가로챈다. 3절이 기대는 곳

환경: macOS 15.8.3(i5-8259U) · JDK 21.0.10 · Spring Boot 3.5.15 · Spring 6.2.19 · aspectjweaver 1.9.25.1 · Tomcat 10.1.55. 2026-12-25, 시나리오마다 3번 돌려 출력이 바이트 단위로 같았다.

## 목차

1. [먼저 찍어 보기](#1-먼저-찍어-보기)
2. [읽는 쪽이 있나 — 애스펙트 · 포인트컷 · 자동 설정](#2-읽는-쪽이-있나--애스펙트--포인트컷--자동-설정)
3. [호출이 프록시를 거치나 — this · new · private · final · static](#3-호출이-프록시를-거치나--this--new--private--final--static)
4. [살아 있나 — `@Retention`을 깜빡하면](#4-살아-있나--retention을-깜빡하면)
5. [어디에 붙였나 — 인터페이스 · 클래스](#5-어디에-붙였나--인터페이스--클래스)
6. [합성 어노테이션 — `@GetMapping` 위의 `@RequestMapping`](#6-합성-어노테이션--getmapping-위의-requestmapping)
7. [인터셉터에서 읽기 — `HandlerMethod`](#7-인터셉터에서-읽기--handlermethod)
8. [안 먹을 때 보는 순서 · 할 수 있다 · PR에서 물어볼 것](#8-안-먹을-때-보는-순서--할-수-있다--pr에서-물어볼-것)
9. [핵심 정리 · 지금은 건너뛰어도 되는 것](#9-핵심-정리--지금은-건너뛰어도-되는-것)

---

## 1. 먼저 찍어 보기

### 1-1. 정상일 때 한 줄

먼저 말 넷을 정한다. Spring AOP(관점 지향 프로그래밍)에서 쓰는 말이다([Spring Framework 6.2.19 레퍼런스 원본 "AOP Concepts"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/core/aop/introduction-defn.adoc)).

- **애스펙트**(aspect): 어노테이션을 **읽고 일하는 쪽**을 담은 클래스다. `@Aspect`를 붙인다.
- **포인트컷**(pointcut): "어느 메서드에 끼울까"를 고르는 식이다. `@annotation(…Timed)`는 "`@Timed`가 붙은 메서드"라는 뜻이다.
- **어드바이스**(advice): 고른 메서드에 끼워 넣는 코드다. `@Around`는 앞뒤를 감싼다. 안에서 `pjp.proceed()`를 부르면 진짜 메서드가 돈다.
- **묶기**(binding): 포인트컷에 이름을 쓰고 같은 이름의 매개변수를 어드바이스에 두면, 붙은 어노테이션 객체가 그 매개변수로 들어온다([Spring Framework 6.2.19 레퍼런스 원본 "Passing Parameters to Advice"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/core/aop/ataspectj/advice.adoc)). 값(`value()`)을 쓸 때의 모양이다.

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
        try {
            return pjp.proceed();                 // 진짜 메서드
        } finally {
            // 실무라면 여기서 걸린 시간을 찍는다.
            Hits.line("[timed] "
                    + pjp.getSignature().toShortString());
        }
    }
}

@Aspect                                          // 묶는 모양 (5-2)
public static class TimedValueAspect {
    @Around("@annotation(timed)")                // 이름 timed
    public Object around(ProceedingJoinPoint pjp,
                         Timed timed)  // 같은 이름의 매개변수
            throws Throwable { … timed.value() … }
}

public static class OrderService {
    @Timed("주문") public String place()  { return "주문 완료"; }
                  public String cancel() { return "취소 완료"; }
}
```

명령을 치는 곳 · `JAVA_HOME`은 [runbook 준비](runbook.md#준비).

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
  꺼낸 orders 빈의 클래스:
    com.example.demo.notes.aop.Services$OrderService$$SpringCGLIB$$0
```

(마지막 줄은 접었다.) `orders`는 `$$SpringCGLIB$$0`이 붙은 **프록시**다. CGLIB 프록시는 클래스를 상속한 자식 클래스를 실행 중에 만든 것이다([Spring Framework 6.2.19 레퍼런스 원본 "Proxying Mechanisms"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/core/aop/proxying.adoc). 기초 12의 JDK 동적 프록시와 다른 종류, 5절). 프록시가 `place()`를 가로채 어드바이스를 돌리고, 그 안에서 진짜 `place()`를 부른다.

Micrometer(Boot의 지표 라이브러리)에도 `@Timed`와 `TimedAspect`가 있다([Micrometer 1.15.12 `Timed`](https://github.com/micrometer-metrics/micrometer/blob/v1.15.12/micrometer-core/src/main/java/io/micrometer/core/annotation/Timed.java) · [`TimedAspect`](https://github.com/micrometer-metrics/micrometer/blob/v1.15.12/micrometer-core/src/main/java/io/micrometer/core/aop/TimedAspect.java) 소스, Boot 3.5.15가 정하는 판). 패키지가 다른 **다른 타입**이라, 섞어 쓰면 0줄이다. `import` 줄을 본다.

### 1-2. 어디서 줄이 안 찍힐까

읽기 전에 답을 적는다. 숫자 하나, O · X 하나여도 된다. 답은 각 절과 [9절](#9-핵심-정리--지금은-건너뛰어도-되는-것)에 있다. 애스펙트는 따로 적지 않으면 1-1의 `TimedAspect`다.

1. `@Aspect`만 붙이고 `@Component`를 빠뜨린 애스펙트. 줄이 찍힐까? (2-1)
2. 포인트컷의 어노테이션 이름을 `Timd`로 잘못 적었다. ① 앱 시작이 실패한다 ② 앱은 뜨고 WARN 로그가 남는다 ③ 앱은 뜨고 WARN도 없이 0줄 (2-2)
3. 스타터(`spring-boot-starter-aop`)는 있다. `@EnableAspectJAutoProxy`를 안 붙였다. 줄이 찍힐까? (2-3)
4. 같은 클래스 안에서 `this.place()`로 부른 `@Timed` 메서드. 몇 줄? (3-1)
5. `protected` 메서드를 바깥(같은 패키지)에서 불렀다. 몇 줄? (3-1)
6. `final` 메서드를 바깥에서 불렀다. ① 1줄 ② 0줄 ③ 예외 (3-1)
7. 다른 빈의 `@PostConstruct`에서 주입받은 빈의 `@Timed` 메서드를 불렀다. 몇 줄? (3-1)
8. 예외를 잡아 로그만 남기는 애스펙트와 `@Transactional`이 한 메서드에 걸렸다. 본문이 예외를 던지면 커밋일까 롤백일까? (3-2)
9. `@Retention`을 빠뜨린 어노테이션을 `@annotation(그 이름)`으로 고른다. 어드바이스가 돌까? (4절)
10. 같은 어노테이션을 묶는다(`@annotation(t)`). 어드바이스가 돌까? (4절)
11. 인터페이스 메서드에만 `@Timed`를 붙였다. 구현 클래스가 있는 빈이면 몇 줄? 인터페이스만 있는 빈(매퍼 모양)이면? (5-1)
12. JDK 프록시에서 어드바이스가 `signature.getMethod().getAnnotation(Timed.class)`를 부른다. `@Timed`는 구현 메서드에 있다. 무엇이 나올까? (5-2)
13. 클래스에만 `@Timed`를 붙였다. `@annotation(…Timed)`가 그 메서드를 고를까? (5-3)
14. `@Timed`를 메타로 단 `@TimedOrder`를 붙였다. `@annotation(…Timed)`가 고를까? (6절)
15. 인터셉터의 `hm.getMethodAnnotation(Timed.class)`. 컨트롤러 **클래스**에만 `@Timed`가 있으면? (7절)
16. 없는 주소로 요청이 오면, 인터셉터의 `(HandlerMethod) handler`는? 응답 상태는? (7절)

---

## 2. 읽는 쪽이 있나 — 애스펙트 · 포인트컷 · 자동 설정

> 기초 12 1-3의 조건 ① 앞쪽 — **읽는 쪽이 있나.** 어노테이션은 메모일 뿐이고, 일은 애스펙트가 한다. 애스펙트가 없거나 아무 메서드도 못 고르면 줄은 0이다.

이 절의 예측(2-1 · 2-2 · 2-3)을 **먼저 다 적고** 한 번 돌린다.

```bash
./gradlew -q aopLab -Pscenario=reader
```

### 2-1. 애스펙트가 빈인가

Spring AOP는 **빈인 애스펙트**만 읽는다. (2) 스캔하는 `reader` 패키지에 `@Aspect`만 붙인 애스펙트, (2-b) 스캔 **밖** 패키지(`lib`)에 `@Aspect @Component`를 다 붙인 애스펙트(공통 jar 흉내), (2-c) 그것을 `@Import`로 가져온 것을 띄웠다.

**예측**: 셋 중 줄이 찍히는 것은? 1-2 질문 1이다.

<details>
<summary>답 펼치기 (출력의 (2))</summary>

```text
## (2) @Aspect 만 붙인 클래스 — 스캔 범위 안, @Component 없음
  NoComponentAspect 빈 개수: 0
  readerService.place()
    → "주문" · 찍힌 줄 0
 (2-b) @Aspect @Component 를 다 붙였지만 스캔 밖 패키지(lib) — 공통 jar 흉내
    LibAspect 빈 개수: 0
  readerService.place()
    → "주문" · 찍힌 줄 0
 (2-c) 같은 LibAspect 를 @Import 로 가져옴
    LibAspect 빈 개수: 1
  readerService.place()
    [lib] ReaderService.place()
    → "주문" · 찍힌 줄 1
```

</details>

- **`@Aspect`만으로는 빈이 안 된다**([Spring Framework 6.2.19 레퍼런스 원본 "Declaring an Aspect"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/core/aop/ataspectj/at-aspectj.adoc)). 스캔은 `@Component`(와 그것을 메타로 단 `@Service` 등)만 빈으로 만든다. 둘을 같이 붙인다(이 실험의 다른 애스펙트에 없는 것은 일부러다).
- **다 붙여도 스캔 밖이면 빈이 아니다.** 스캔은 `@SpringBootApplication`이 있는 패키지와 그 아래만 본다([Spring Boot 3.5 레퍼런스 "Locating the Main Application Class"](https://docs.spring.io/spring-boot/3.5/reference/using/structuring-your-code.html)). 공통 jar의 애스펙트는 대개 패키지가 달라 (2-b)가 된다. 라이브러리가 자동 설정(`…AutoConfiguration.imports`, [Spring Boot 3.5 레퍼런스 "Locating Auto-configuration Candidates"](https://docs.spring.io/spring-boot/3.5/reference/features/developing-auto-configuration.html))으로 등록하거나 앱이 `@Import`한다. 빈이 되는지는 **스캔 정의**에서 나온다.

### 2-2. 포인트컷을 잘못 적으면 — 조용하다

포인트컷은 **문자열**이다. 컴파일러가 검사하지 않는다. 네 가지로 틀려 봤다.

| 애스펙트                     | 포인트컷                                       | 무엇이 다른가                                         |
| ---------------------------- | ---------------------------------------------- | ----------------------------------------------------- |
| (3-a) `TypoAspect`           | `@annotation(com.example.demo.notes.aop.Timd)` | 이름 오타                                             |
| (3-b) `ShortNameAspect`      | `@annotation(Timed)`                           | 짧은 이름. 애스펙트와 `Timed`가 같은 패키지           |
| (3-c) `ShortNameOtherAspect` | `@annotation(Timed)`                           | 같은 짧은 이름. 애스펙트는 다른 패키지, `Timed`를 import했다 |
| (3-d) `BindTypoAspect`       | `@annotation(time)` · 매개변수 `Timed timed`   | 묶을 이름과 매개변수 이름이 다르다                    |

**예측**: 넷 중 줄이 찍히는 것은? 틀린 것은 앱 시작이 실패할까, 조용히 0줄일까? 1-2 질문 2다.

<details>
<summary>답 펼치기 (같은 실행의 (3), 앞 둘)</summary>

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
```

(3-c) · (3-d)는 (3-a)와 같은 모양(0줄, 프록시 아님)이다. 전체는 [runbook ②](runbook.md#-읽는-쪽--reader).

</details>

- **틀린 셋 모두 앱은 뜨고 0줄이다.** 시작 실패도 WARN도 없고, 프록시도 안 생겼다.
- **이유는 DEBUG 로그에만 있다.** `-Pargs='--logging.level.org.springframework.aop=debug'`로 켜면 이렇게 찍힌다(runbook ②-2).

  ```text
  DEBUG [AspectJExpressionPointcut] Pointcut parser rejected expression
    [@annotation(com.example.demo.notes.aop.Timd)]:
    java.lang.IllegalArgumentException: error Type referred to is not
    an annotation type: com$example$demo$notes$aop$Timd
  ```

  (한 줄인데 접었다.) [`AspectJExpressionPointcut.matches`](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-aop/src/main/java/org/springframework/aop/aspectj/AspectJExpressionPointcut.java#L301-L305)가 포인트컷을 읽다 난 예외를 잡아 DEBUG로만 남기고 "안 맞음"으로 친다. 실행해서 본 것은 Spring 6.2.19뿐이고, 검토 중에 5.3.39 · 6.2.5(바이트코드)와 7.1.0(소스)에도 같은 `catch`가 있는 것을 확인했다.
- **(3-b)만 된다.** 짧은 이름은 같은 패키지면 찾고, 다른 패키지면 `import`가 있어도 못 찾았다. 포인트컷에는 패키지까지 다 쓴다.
- **(3-d)는 묶기 규칙에서 나온다.** 괄호 안의 이름은 **어드바이스 메서드에 같은 이름의 매개변수가 있을 때만** 묶을 이름이 되고, 그때 그 매개변수의 **타입**(`Timed`)이 찾을 어노테이션이다. `time`이라는 매개변수가 없으니 "`time`이라는 어노테이션 타입"으로 읽혔고, 그런 타입은 없다(로그 `not an annotation type: time`).

### 2-3. `@EnableAspectJAutoProxy`가 필요한가

같은 실행의 (1)은 `@EnableAspectJAutoProxy` 없이도 1줄이었다. **Boot에서는 안 붙여도 된다**([Spring Boot 3.5 레퍼런스 "Aspect-Oriented Programming"](https://docs.spring.io/spring-boot/3.5/reference/features/aop.html)). `AopAutoConfiguration`이 aspectjweaver가 있고 `spring.aop.auto`가 `false`가 아니면 켜고, CGLIB 프록시(`proxyTargetClass=true`)를 기본으로 정한다([spring-boot 3.5.15 `AopAutoConfiguration` 소스](https://github.com/spring-projects/spring-boot/blob/v3.5.15/spring-boot-project/spring-boot-autoconfigure/src/main/java/org/springframework/boot/autoconfigure/aop/AopAutoConfiguration.java#L47-L66)). `spring.aop.auto=false`면 조용히 0줄이다(runbook ② (4)).

### 2-4. 직접 해 보기 — 누가 읽는지 찾기

어노테이션이 안 먹을 때 **첫 질문은 "누가 이것을 읽나"**다. 읽는 쪽은 애스펙트 · 인터셉터 · 리플렉션 유틸 어디에든 있을 수 있어서 검색으로 찾는다. 레포 루트에서 친다.

```bash
grep -rn --include='*.java' 'notes.aop.Timed)' src/aop/java | sort
```

**예측**: 이 검색이 `TimedValueAspect`(1-1의 묶는 모양)와 `WebApp`의 인터셉터(7절)를 찾을까?

<details>
<summary>답 펼치기</summary>

```text
…/Aspects.java:102:        @Around("@annotation(com.example.demo.notes.aop.Timed)")
…
…/Aspects.java:24:        @Around("@annotation(com.example.demo.notes.aop.Timed)")
…/lib/LibAspect.java:16:    @Around("@annotation(com.example.demo.notes.aop.Timed)")
…/reader/NoComponentAspect.java:11:    @Around("@annotation(com.example.demo.notes.aop.Timed)")
```

(줄였다. [runbook ②-4](runbook.md#-4-누가-읽는지-찾기--grep).) **둘 다 없다.** `TimedValueAspect`의 포인트컷 `@annotation(timed)`에는 패키지 이름이 없고, 인터셉터는 `Timed.class`로 읽는다. 검색을 둘로 넓힌다.

```bash
grep -rn --include='*.java' -E '"@(annotation|within)\(' src/aop/java | sort
grep -rn --include='*.java' 'Timed.class' src/aop/java | sort
```

첫 검색의 `@annotation(timed)`처럼 괄호 안이 소문자 이름 하나면 묶을 이름이니, **매개변수 타입**(`Timed timed`)을 봐야 무엇을 읽는지 안다. 둘째 검색에서 인터셉터가 나온다. `execution(@(@…Timed *) …)`처럼 `execution` 안에 쓴 포인트컷은 둘 다 못 찾으니, 처음 보는 코드라면 `grep -rn 'Timed'`로 한 번 넓게 본다.

</details>

---

## 3. 호출이 프록시를 거치나 — this · new · private · final · static

> 기초 12 1-3의 조건 ① 뒤쪽 — **호출이 그쪽을 거치나.** 읽는 쪽이 있어도, 호출이 프록시를 지나가지 않으면 어드바이스는 돌 기회가 없다.

### 3-1. 열 가지 부르기

프록시는 **바깥에서 프록시로 들어온 호출**만 가로챈다([기초 12 5-2](../basics/12-annotations.md#5-2-프록시를-직접-만든다--호출-가로채기), [Spring Framework 6.2.19 레퍼런스 원본 "Understanding AOP Proxies"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/core/aop/proxying.adoc)). [캐시 3절](../cache/concept.md#3-cacheable이-안-걸리는-호출)이 `@Cacheable`로 잰 표를 내 `@Timed`로 다시 재도 **겹치는 줄의 판정이 같았다**(바깥 1 · `this.` 0 · `self` 주입 2 · `protected` · package-private 1 · `private` 0). 여기서는 캐시 노트에 없던 것만 본다.

```java
public static class CallService {
    private final Repo repo;                     // 생성자로 받는다
    @Lazy @Autowired private CallService self;   // 자기 프록시

    @PostConstruct void init() { place(); }      // this.place()

    @Timed public String place() { return "주문 · " + repo.find(); }
    @Timed public final String fin() { return "final · " + repo.find(); }
    @Timed public final String finNoField() { … }  // 필드를 안 쓴다
    @Timed public static String stat() { return "static"; }
}

public static class Warmup {                     // 다른 빈
    Warmup(CallService calls) { this.calls = calls; }
    @PostConstruct void init() { calls.place(); }
}
```

`self`에 붙인 `@Lazy`는 "진짜 빈 대신 **지연 프록시**(처음 쓸 때 진짜 빈을 찾아 넘겨주는 대리 객체)를 넣어라"는 뜻이다([Spring 6.2 `@Lazy` 문서](https://docs.spring.io/spring-framework/docs/6.2.x/javadoc-api/org/springframework/context/annotation/Lazy.html)). 자기 자신을 주입받으려니 만드는 중인 빈이 자기를 기다리는 순환이 생기고, 지연 프록시가 그 고리를 끊는다. **직접 지워 보기**: `Services.java`에서 `@Lazy` 한 줄을 지우고 `call`을 돌리면 앱이 뜨지 않는다(`앱 시작 실패: BeanCurrentlyInCreationException`). 다시 넣어 둔다.

**예측**: `fin()`(필드 씀) · `finNoField()` · `new CallService(new Repo()).place()` · `stat()`은 각각 몇 줄일까? 시작할 때 도는 `@PostConstruct` 둘(`CallService` 자신, `Warmup`)은? 1-2 질문 4 ~ 7이다.

```bash
./gradlew -q aopLab -Pscenario=call
```

<details>
<summary>답 펼치기 (줄였다)</summary>

```text
## 시작
  (시작 중) CallService 의 @PostConstruct 가 this.place() 를 부른다
    → 찍힌 줄 0
  (시작 중) Warmup 의 @PostConstruct 가 주입받은 calls.place() 를 부른다
    [timed] CallService.place()
    → 찍힌 줄 1
  …
  (4) new CallService(new Repo()).place()
    → "주문 · 재고 3" · 찍힌 줄 0
  …
  (8) calls.fin()
    → NullPointerException · 찍힌 줄 0
      Cannot invoke "Services$Repo.find()" because "this.repo" is null
  (9) calls.finNoField()
    → "final · 필드 안 씀" · 찍힌 줄 0
  (10) CallService.stat()
    → "static" · 찍힌 줄 0
```

전체는 [runbook ③](runbook.md#-호출-경로--call--advice).

</details>

시나리오는 열 가지를 부른다. 캐시 노트와 겹치는 여섯((1) 바깥 · (2) `this.` · (3) `self` · (5) `protected` · (6) package-private · (7) `private`)은 위 문장으로 대신하고, 아래 표에는 나머지 넷과 시작 중 `@PostConstruct` 둘을 적는다.

| 부르기                         | 줄          | 왜                                                                                                   |
| ------------------------------ | ----------- | ---------------------------------------------------------------------------------------------------- |
| `final` · 필드 씀              | 0 · **NPE** | 덮어쓸 수 없어서 호출이 **프록시 객체 자신**의 `fin()`으로 간다. 프록시 객체의 `repo`는 `null`이다   |
| `final` · 필드 안 씀           | 0           | 같은 길인데 필드를 안 쓰니 멀쩡히 끝난다. 줄만 조용히 빠진다                                        |
| `new`로 만든 객체              | 0           | 빈이 아니니 프록시도 없다                                                                            |
| `static`                       | 0           | 객체를 거치지 않는 호출이라 가로챌 곳이 없다                                                         |
| 자기 `@PostConstruct`에서      | 0           | `this.` 호출이다. 게다가 그 시점에는 프록시가 아직 없다                                              |
| 다른 빈의 `@PostConstruct`에서 | 1           | 주입받은 것은 이미 완성된 프록시다. "`@PostConstruct`라서"가 아니라 "자기 호출이라서" 안 된다       |

**`final`이 제일 위험하다.** Boot 기본 로그 레벨(INFO, [Spring Boot 3.5 레퍼런스 "Console Output"](https://docs.spring.io/spring-boot/3.5/reference/features/logging.html))에서는 시작할 때 아무것도 안 남는다. CGLIB의 검사 결과는 DEBUG에만 "might lead to NPEs against uninitialized fields"로 남는다(runbook ③-2). 프록시 객체는 생성자를 거치지 않고 만들어져 필드가 비어 있다([Spring Framework 6.2.19 레퍼런스 원본 "Proxying Mechanisms"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/core/aop/proxying.adoc): `final` 메서드는 어드바이스할 수 없고, CGLIB 프록시 객체는 Objenesis로 만든다). 캐시 노트의 NPE도 원인이 같고, `@Transactional`을 단 `final` 메서드도 같은 원리로 NPE다([트랜잭션 8-2](../transactions/concept.md#8-2-자기-호출--프록시를-안-거치면-transactional은-없는-것)에서 따로 확인했다).

**고치는 법.** 어노테이션 메서드를 **다른 빈으로 빼서** 주입받아 부르는 것이 가장 읽기 쉽다. `self` 주입은 읽는 사람이 "왜 자기를 받지?"에서 멈춘다.

### 3-2. 어드바이스가 업무 호출을 바꿀 때

어드바이스가 예외를 잡거나 값을 바꾸면 **업무 호출의 결과**가 바뀐다. 시작 · 커밋 · 롤백만 찍는 가짜 트랜잭션 매니저로 봤다.

```java
@Aspect public static class SwallowAspect {       // @Order 없음
    @Around("@annotation(com.example.demo.notes.aop.Timed)")
    public Object around(ProceedingJoinPoint pjp) {
        try { return pjp.proceed(); }
        catch (Throwable e) { Hits.line("[swallow] …"); return null; }
    }
}
public static class Writer {
    @Timed @Transactional
    public String write() { throw new IllegalStateException("저장 실패"); }
}
```

**예측**: `writer.write()`는 커밋일까 롤백일까? 애스펙트에 `@Order(Ordered.HIGHEST_PRECEDENCE)`를 붙이면? 1-2 질문 8이다.

```bash
./gradlew -q aopLab -Pscenario=advice
```

<details>
<summary>답 펼치기 (출력의 (1) · (2))</summary>

```text
## (1) 예외를 삼키는 애스펙트 + @Transactional — 둘 다 @Order 없음
  writer 에 걸린 어드바이저 (바깥 → 안 순서):
    ExposeInvocationInterceptor · order=-2147483647
    TransactionInterceptor · order=LOWEST
    @annotation(com.example.demo.notes.aop.Timed) · order=LOWEST
  writer.write()  — @Timed @Transactional, 본문은 예외를 던진다
      tx 시작
      write 본문 · 트랜잭션 안인가=true
    [swallow] 예외를 삼킴: 저장 실패
      tx COMMIT
    → "null" · 찍힌 줄 1

## (2) 같은 애스펙트에 @Order(Ordered.HIGHEST_PRECEDENCE)
  writer 에 걸린 어드바이저 (바깥 → 안 순서):
    @annotation(com.example.demo.notes.aop.Timed) · order=HIGHEST
    …
  writer.write()  — …
      tx 시작
      write 본문 · 트랜잭션 안인가=true
      tx ROLLBACK
    [swallow] 예외를 삼킴: 저장 실패
    → "null" · 찍힌 줄 1
```

</details>

- **(1) 커밋됐다.** 애스펙트가 트랜잭션 **안쪽**에서 예외를 삼키고 `null`을 돌려주니, 트랜잭션은 정상 반환으로 보고 커밋했다. 저장은 실패했는데 커밋이다.
- **(2) `@Order`로 바깥에 세우면 롤백이다.** 호출자는 여전히 `null`을 받는다.
- order가 같을 때 누가 바깥인지는 **이 구성에서 본 것**이고 일반 규칙이 아니다(레퍼런스도 "정하지 않았다"고 적는다. [Spring Framework 6.2.19 레퍼런스 원본 "Advice Ordering"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/core/aop/ataspectj/advice.adoc)). 순서가 결과를 바꾸는 애스펙트는 `@Order`를 적는다.

같은 실행의 (3): `int` 메서드에 어드바이스가 `null`을 주면 `AopInvocationException`, `throws` 없는 메서드에서 검사 예외(`IOException`)를 던지면 호출자는 `UndeclaredThrowableException`으로 싸인 것을 받는다(runbook ③-3).

공통 애스펙트의 기본은 **예외는 다시 던지고, `proceed()`의 값을 그대로 돌려준다**이다.

---

## 4. 살아 있나 — `@Retention`을 깜빡하면

> 기초 12 1-3의 조건 ② — **읽는 쪽이 보는 시점까지 살아 있나.** 원리는 [기초 12 3절](../basics/12-annotations.md#3-보존-정책--어디까지-살아남나): `@Retention`을 안 쓰면 `CLASS`이고, 실행 중 리플렉션에는 안 보인다.

`@Timed`에서 `@Retention(RUNTIME)` 한 줄만 뺀 `@TimedNoRet`을 만들었다.

`NoRetService.a()`에 `@TimedNoRet("감사")`를 붙였다. 읽는 쪽은 둘이다. 하나는 이름으로 고르고 안에서 리플렉션으로 값을 꺼내고, 다른 하나는 묶는다.

```java
@Around("@annotation(com.example.demo.notes.aop.TimedNoRet)")    // (2)
public Object around(ProceedingJoinPoint pjp) throws Throwable {
    Method m = ((MethodSignature) pjp.getSignature()).getMethod();
    TimedNoRet ann = m.getAnnotation(TimedNoRet.class);
    String label = ann.value();
    return pjp.proceed();
}

@Around("@annotation(t)")                                         // (3)
public Object around(ProceedingJoinPoint pjp, TimedNoRet t)
        throws Throwable { … }
```

(`MethodSignature`는 "지금 불린 것"의 정보를 메서드용으로 본 것이고, `getMethod()`가 그 `Method`를 준다.) 마지막으로 `@Component`를 메타로 단 내 스테레오타입 둘(`RUNTIME` · `@Retention` 없음)을 붙이고 스캔한다.

**예측**: 리플렉션 `a.getAnnotation(TimedNoRet.class)`는 `null`이다(기초 12). 그러면 (2)의 어드바이스는 돌까? (3)은? `@MyServiceNoRet`을 붙인 클래스는 빈이 될까? 1-2 질문 9 · 10이다.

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

- **(2) 어드바이스는 돈다.** 그런데 꺼낸 어노테이션은 `null`이고, `ann.value()`의 NPE로 **업무 호출 `noRet.a()` 자체가 실패했다.** AspectJ는 이름으로 고를 때 클래스 파일의 `RuntimeInvisibleAnnotations` 칸([JVMS 21 4.7.17절](https://docs.oracle.com/javase/specs/jvms/se21/html/jvms-4.html#jvms-4.7.17), `javap`, runbook ④-2)까지 읽고, 리플렉션은 그 칸을 안 본다.
- **(3) 묶으면 돌지 않는다.** 묶으려면 실행 중 어노테이션 객체가 있어야 한다. 이유는 DEBUG 로그에만 있다(`does not have runtime retention`, runbook ④-3).
- **(4) 내 스테레오타입은 오류 없이 빈 0개다.** 쓰는 쪽에서야 드러난다.

세 증상이 다 다르다. 돌다가 NPE, 조용히 0줄, 빈 0개. [8-1의 순서](#8-1-안-먹을-때-보는-순서)로는 3단계지만, 어노테이션 파일 하나만 열면 끝나는 확인이니 **먼저 눈으로 봐도 된다.**

(NPE 메시지가 변수 이름까지 알려 주는 것은 JDK 14에 들어와([JEP 358](https://openjdk.org/jeps/358)) 15부터 기본인([JDK 15 릴리스 노트](https://www.oracle.com/java/technologies/javase/15-relnote-issues.html#JDK-8233014)) "helpful NPE" 덕이다.)

---

## 5. 어디에 붙였나 — 인터페이스 · 클래스

> 기초 12 1-3의 조건 ③ — **붙인 자리가 읽는 쪽이 찾는 자리인가.** JDK의 `getAnnotation`이 인터페이스 메서드를 안 본다는 것은 [기초 12 6-1](../basics/12-annotations.md#6-1-inherited--클래스와-메서드)의 (사)에서 봤다. 여기서는 Spring AOP가 어디를 보는지 잰다.

```java
public interface PayApi {
    @Timed("인터페이스") String pay();  // 인터페이스 메서드에만
    String charge();
}

public static class PayService implements PayApi {
    public String pay() { return "pay 본문"; }
    // 구현 메서드에만
    @Timed("구현") public String charge() { return "charge 본문"; }
}

public interface OrderMapper {           // 구현 클래스가 없다 (5-1)
    @Timed("매퍼") String find();
    String other();
}
```

`OrderMapper`는 `FactoryBean`이 `Proxy.newProxyInstance`로 만든 JDK 프록시를 빈으로 내놓는다. MyBatis 매퍼([MyBatis-Spring "Getting Started"](https://mybatis.org/spring/getting-started.html): 매퍼는 구현 클래스가 아니라 인터페이스여야 한다) · Spring Data 리포지토리처럼 **인터페이스만 있는 빈**의 모양이다(진짜 mybatis-spring은 띄우지 않았다).

`where`는 `PayService` 묶음을 (1) Boot 기본값(CGLIB), (2) `spring.aop.proxy-target-class=false`(JDK 동적 프록시), (3) (2)에서 애스펙트만 묶는 모양으로 띄우고, (4) 매퍼 모양, (5) `@Transactional` · `@Cacheable`의 읽는 쪽을 본다. 이 절의 예측(5-1 ~ 5-3)을 **먼저 다 적고** 한 번 돌린다.

```bash
./gradlew -q aopLab -Pscenario=where
```

### 5-1. 인터페이스 메서드에 붙이면

**예측**: `pay.pay()`(인터페이스 메서드에만 `@Timed`)는 몇 줄일까? (1) CGLIB와 (2) JDK 프록시에서 다를까? (4)의 `mapper.find()`는? 1-2 질문 11이다.

<details>
<summary>답 펼치기 (출력의 (1) · (2) · (4) 일부)</summary>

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
  …
## (4) 구현 클래스가 없는 빈 — 인터페이스만 보고 만든 JDK 프록시(매퍼 모양) · …
  mapper 의 클래스: jdk.proxy2.$Proxy56 · isAopProxy=true
    AopUtils.getTargetClass(mapper) = jdk.proxy2.$Proxy55
  mapper.find()   — @Timed("매퍼")
    [timed:매퍼] OrderMapper.find()
    [timed] OrderMapper.find()
    → "find 본문" · 찍힌 줄 2
  mapper.other()  — @Timed 없음
    → "other 본문" · 찍힌 줄 0
```

</details>

- **구현 클래스가 있는 빈에서는 둘 다 0줄이다.** `@annotation(…)`은 **실제로 실행되는 메서드**(`PayService.pay()`)에 붙은 것을 본다. 인터페이스 메서드의 어노테이션은 물려 내려오지 않는다.
- **인터페이스만 있는 빈(4)에서는 걸린다.** `[timed]` · `[timed:매퍼]` 둘 다 1줄씩이다. 실행되는 메서드가 곧 인터페이스 메서드라서다.

같은 실행의 (5)는 Spring의 다른 읽는 쪽이다. `@Transactional` · `@Cacheable`을 인터페이스 메서드에만 붙이고 속성을 구현 클래스 기준으로 조회했다(조회까지만).

```text
## (5) 다른 읽는 쪽 — @Transactional · @Cacheable 을 인터페이스 메서드에만 (속성 조회만, 컨텍스트 없음)
  구현 메서드 PayTxService.pay() 의 getAnnotation(Transactional) → null
  AnnotationTransactionAttributeSource.getTransactionAttribute(pay, PayTxService)
    → PROPAGATION_REQUIRED,ISOLATION_DEFAULT
  AnnotationCacheOperationSource.getCacheOperations(pay, PayTxService)
    → [CacheableOperation caches=[pay]]
```

**찾는다.** 트랜잭션 · 캐시의 속성 소스는 인터페이스 메서드까지 찾아 올라간다(트랜잭션은 [Spring Framework 6.2.19 레퍼런스 원본 "Using `@Transactional`"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/data-access/transaction/declarative/annotations.adoc)도 5.0부터 된다고 적고, 구체 클래스에 붙이기를 권한다). **어느 자리까지 찾는지는 읽는 쪽마다 다르다**는 것의 가장 친숙한 예다. 내 애스펙트에 기대려면 **구현 클래스의 메서드에** 붙인다.

### 5-2. 값을 꺼낼 때 — 어느 `Method`를 받았나

`charge()`는 구현 메서드에 `@Timed("구현")`이 있으니 줄은 찍힌다. 문제는 어드바이스 **안에서** 값을 꺼낼 때다. (1) · (2)의 애스펙트 `InspectAspect`는 1-1과 같은 포인트컷이고, 받은 `Method`에서 값을 꺼낸다.

```java
Method sig = ((MethodSignature) pjp.getSignature()).getMethod();
sig.getAnnotation(Timed.class);                                  // ①
```

**예측**: JDK 프록시인 (2)에서 ①은 `@Timed("구현")`일까, `null`일까? 1-2 질문 12다. 힌트: JDK 프록시는 `PayApi`를 구현한 객체다. 호출은 어느 타입의 `charge`로 들어왔을까.

<details>
<summary>답 펼치기 (출력의 (2) · (3)에서 pay.charge() 부분)</summary>

```text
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

- **인터페이스를 구현한 빈이 JDK 프록시일 때 ①은 `null`이다.** 포인트컷은 구현 메서드를 보고 골랐는데, 어드바이스가 받은 `Method`는 인터페이스의 `PayApi.charge()`다. `.value()`를 부르면 NPE다.
- **CGLIB인 (1)에서는 ①도 `"구현"`이다.** 그래서 Boot 기본값에서 잘 돌던 애스펙트가, 누가 `proxy-target-class=false`로 바꾸면 NPE가 난다.
- **값을 꺼내는 해결책은 둘이다.** (3)처럼 **묶는다**(`@annotation(timed)` + `Timed timed`). 프록시 종류와 상관없이 값이 들어왔다. 또는 [`AopUtils.getMostSpecificMethod`](https://docs.spring.io/spring-framework/docs/6.2.x/javadoc-api/org/springframework/aop/support/AopUtils.html)`(sig, pjp.getTarget().getClass())`로 구현 메서드를 다시 찾는다(②). 값을 쓰는 애스펙트는 묶는 모양을 기본으로 한다.

### 5-3. 클래스에 붙이면 — `@annotation`과 `@within`

**예측**: `ClassLevelService`는 클래스에만 `@Timed("클래스")`가 있고 메서드 `a()`에는 없다. `c.a()`를 부르면 `@annotation(…Timed)`(`[timed]`)와 `@within(…Timed)`(`[within]`) 중 어느 줄이 찍힐까? 1-2 질문 13이다.

<details>
<summary>답 펼치기</summary>

```text
  c.a()
    [within] ClassLevelService.a()
    → "a 본문" · 찍힌 줄 1
```

(1) · (2) · (3) 모두 같았다.

</details>

`@annotation`은 **메서드에 붙은 것**만, `@within`은 **선언한 클래스에 붙은 것**을 본다([Spring Framework 6.2.19 레퍼런스 원본 "Supported Pointcut Designators"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/core/aop/ataspectj/pointcuts.adoc)). 둘 다 원하면 `@annotation(…) || @within(…)`으로 쓰고, `@Target`에 `TYPE`도 넣는다.

---

## 6. 합성 어노테이션 — `@GetMapping` 위의 `@RequestMapping`

> 조건 ③의 다른 모양 — 어노테이션을 **직접** 붙이지 않고, 다른 어노테이션 **위에** 붙였다(메타 어노테이션). JDK의 `getAnnotation`이 메타 어노테이션을 따라 올라가지 않는다는 것은 [기초 12 6-3](../basics/12-annotations.md#6-3-어노테이션-위의-어노테이션)에서 봤다.

[Spring 기초 6절 조합 공식](../spring-fundamentals/concept.md#조합-공식)의 `@GetMapping` = `@RequestMapping(method = GET)`이 이 모양이다. `@GetMapping`의 `value` · `path`는 `@AliasFor`로 `@RequestMapping`의 같은 요소에 이어져 있다([spring-web 6.2.19 `GetMapping` 소스](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-web/src/main/java/org/springframework/web/bind/annotation/GetMapping.java#L62-L71)). `@AliasFor`는 "이 값을 저 어노테이션의 저 요소로 넘긴다"는 Spring의 표시이고, JDK는 모른다([Spring 6.2 `AnnotatedElementUtils` 문서](https://docs.spring.io/spring-framework/docs/6.2.x/javadoc-api/org/springframework/core/annotation/AnnotatedElementUtils.html): JDK 리플렉션이 주지 않는 기능이라고 적는다).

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

**예측**: `@annotation(…Timed)`(`[timed]`) 애스펙트는 `place()`를 고를까? `findMergedAnnotation(place, Timed.class).value()`는 `"주문"`일까? `refund()`는? 1-2 질문 14다.

```bash
./gradlew -q aopLab -Pscenario=meta
```

<details>
<summary>답 펼치기 (출력의 (2) · (3))</summary>

```text
## (2) 내 합성 어노테이션 — @TimedOrder("주문") · @TimedOrderNoAlias("환불") · @Timed("직접")
  place() getAnnotation(Timed) → null           findMergedAnnotation(Timed) → @Timed("주문")
  refund() getAnnotation(Timed) → null           findMergedAnnotation(Timed) → @Timed("")
  direct() getAnnotation(Timed) → @Timed("직접")   findMergedAnnotation(Timed) → @Timed("직접")

## (3) 애스펙트 셋을 함께 — @annotation(Timed) · @annotation(TimedOrder) · execution(@(@Timed *) …)
  meta.place()   — @TimedOrder("주문")
    [timed-order] MetaService.place()
    [meta-pattern] MetaService.place()
    → "place 본문" · 찍힌 줄 2
  …
  meta.direct()  — @Timed("직접")
    [timed] MetaService.direct()
    → "direct 본문" · 찍힌 줄 1
```

(`[meta-pattern]`은 9절 건너뛰기 표의 AspectJ 메타 문법이다.)

</details>

- **`@annotation(…Timed)`는 메타로 붙은 것을 못 고른다.** AspectJ는 Spring의 합성 규칙을 모른다. 합성 어노테이션 이름을 따로 적고(`[timed-order]`), 여럿이면 `@annotation(…Timed) || @annotation(…TimedOrder)`처럼 잇는다.
- **값은 `@AliasFor` + `findMergedAnnotation`으로 꺼낸다.** JDK `getAnnotation`은 `null`이고, `findMergedAnnotation`은 메타까지 찾아 붙인 곳의 값(`"주문"`)을 합쳐 준다. `@AliasFor`가 없으면 `@Timed`는 찾아도 `value`가 `""`다(`refund()`).
- 같은 실행의 (1)에서 `@GetMapping("/orders")`의 `@RequestMapping`을 찾으면 `findMergedAnnotation`은 `path=[/orders]`, 이름이 비슷한 `AnnotationUtils.findAnnotation`은 선언 그대로 `path=[]`였다(runbook ⑥). 값은 **Merged** 쪽으로 읽는다.

**Spring이 읽는 어노테이션은 합성해도 되고, 내 `@annotation` 애스펙트가 읽는 어노테이션은 합성하면 빠진다.** 읽는 쪽이 누구냐로 갈린다.

---

## 7. 인터셉터에서 읽기 — `HandlerMethod`

> 읽는 쪽이 **인터셉터**일 때. 인터셉터는 디스패처 서블릿 안에서 "어떤 컨트롤러 메서드가 처리할지" 아는 상태로 돈다([Spring 기초 5절 Filter와 Interceptor의 차이](../spring-fundamentals/concept.md#filter와-interceptor의-차이)). 컨트롤러 메서드의 어노테이션으로 권한 · 로그를 정하는 코드가 여기 산다.

`preHandle(요청, 응답, handler)`의 `handler`는 대개 `HandlerMethod`(컨트롤러 메서드 하나를 감싼 객체)다. `TimedInterceptor`가 여러 길로 `@Timed`를 찾아 찍는다(응답은 안 바꾼다).

```java
public boolean preHandle(HttpServletRequest req, HttpServletResponse res,
                         Object handler) {
    if (!(handler instanceof HandlerMethod hm)) {
        … // 확인 없이 바꿨다면? 시험만 하고 넘어간다
        return true;
    }
    hm.getMethod().getAnnotation(Timed.class);        // JDK
    hm.getMethodAnnotation(Timed.class);              // Spring
    hm.getBeanType().getAnnotation(Timed.class);      // 컨트롤러 클래스
    return true;
}
```

| 주소          | 컨트롤러 · 붙인 곳                                                   |
| ------------- | -------------------------------------------------------------------- |
| `/a` · `/c`   | 메서드에 `@Timed("a")` · 없음                                        |
| `/b`          | 메서드에 `@TimedOrder("b")`(6절의 합성)                              |
| `/admin/x`    | 컨트롤러 **클래스**에 `@Timed("클래스")`, 메서드에는 없음            |
| `/spec`       | **인터페이스** `ApiSpec`의 메서드에 `@Timed("spec")` · `@GetMapping` |
| `/nope`       | 없는 주소                                                            |
| `/naive/nope` | 없는 주소. 이 경로에만 **확인 없이** `(HandlerMethod) handler`로 바꾸는 인터셉터를 하나 더 걸었다 |

**예측**: `hm.getMethodAnnotation(Timed.class)`는 `/b` · `/admin/x` · `/spec`에서 각각 찾을까? `/nope`에서 `handler`는 `HandlerMethod`일까? `/naive/nope`의 상태 코드는? 1-2 질문 15 · 16이다.

실험 서버는 `127.0.0.1:18330`에 뜬다(8080은 쓰지 않는다).

```bash
./gradlew -q aopLab -Pscenario=web
```

<details>
<summary>답 펼치기 (/admin/x · /spec · /naive/nope 부분)</summary>

```text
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
      …
GET /nope
    …
  → 404
GET /naive/nope
    preHandle REQUEST /naive/nope
      handler = ResourceHttpRequestHandler (HandlerMethod 아님)
      (확인 없이 바꿨다면) ClassCastException — 시험만 하고 넘어감
ERROR [[dispatcherServlet]] Servlet.service() for servlet [dispatcherServlet] …
  threw exception [Request processing failed: java.lang.ClassCastException:
  class …ResourceHttpRequestHandler cannot be cast to class …HandlerMethod …]
    preHandle ERROR /error
      …
  → 500
```

(`ERROR` 줄은 접고 줄였다.) `/b`는 `/spec`과 같은 모양이고, `/nope`은 `/naive/nope`의 `ERROR` 줄만 없다. 전체는 [runbook ⑦](runbook.md#-인터셉터--web).

</details>

- **`getMethodAnnotation`은 합성(`/b`)과 인터페이스 메서드(`/spec`)까지 찾는다.** JDK `getAnnotation`은 둘 다 `null`이다.
- **클래스에 붙인 것(`/admin/x`)은 `getMethodAnnotation`이 못 찾는다.** `hm.getBeanType()`에서 따로 찾고, 메서드 쪽을 먼저 본다(메서드 것이 클래스 것을 이기게). `getBeanType()`은 `ClassUtils.getUserClass`를 거친 값이라([spring-web 6.2.19 `HandlerMethod` 소스](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-web/src/main/java/org/springframework/web/method/HandlerMethod.java#L121)) 컨트롤러가 CGLIB 프록시여도 원래 클래스다.
- **`handler`가 늘 `HandlerMethod`는 아니다.** Boot 기본 설정(정적 리소스 매핑 `/**`)에서는 없는 주소를 `ResourceHttpRequestHandler`가 받는다([Spring Boot 3.5 레퍼런스 "Static Content" · "Path Matching"](https://docs.spring.io/spring-boot/3.5/reference/web/servlet.html)). 확인 없이 바꾸는 `/naive/nope`은 404여야 할 요청이 **500**이 됐다. `instanceof`로 먼저 거른다.
- **한 요청에 `preHandle`이 두 번 돌 수 있다.** 404 뒤 Tomcat이 `/error`로 한 번 더 보냈고(`ERROR` 디스패치, [예외가 HTTP 응답이 될 때 2절](../error-response/concept.md#2-아무것도-안-했을-때--boot의-기본-응답)), 인터셉터가 그것도 받았다. 횟수 · 감사 로그라면 `DispatcherType`을 본다.

---

## 8. 안 먹을 때 보는 순서 · 할 수 있다 · PR에서 물어볼 것

### 8-1. 안 먹을 때 보는 순서

2 ~ 7절을 보는 순서로 다시 놓았다.

| 단계 | 질문                                 | 확인 하나                                                                                              | 절           |
| ---- | ------------------------------------ | ------------------------------------------------------------------------------------------------------ | ------------ |
| 0    | 정말 안 도나                         | 효과를 단언하는 테스트 · 브레이크포인트. 로그 레벨에 가려진 것은 아닌가                               | 1-1          |
| 1    | 그 빈에 **내 포인트컷**이 걸렸나     | `((Advised) 빈).getAdvisors()`에 내 식이 있나. 있으면 호출 경로(3절)로, 없으면 2단계로                | 3, 아래 출력 |
| 2    | 애스펙트가 빈인가                    | `ctx.getBeansOfType(내애스펙트.class)` · 스캔 범위 · 공통 jar                                         | 2-1          |
| 3    | 포인트컷이 읽혔나                    | `logging.level.org.springframework.aop=debug`에서 `rejected`(오타 · 보존 정책 · 묶을 이름)             | 2-2, 4       |
| 4    | 붙인 자리 · 합성 · `import`          | 인터페이스 메서드? 클래스? 메타로? Micrometer의 `@Timed`를 import하지 않았나                           | 5, 6, 1-1    |

`AopUtils.isAopProxy(빈)`은 "프록시인가"까지만 알려 준다. 같은 빈에 **다른** AOP가 걸려 있으면 내 포인트컷이 오타여도 `true`다. `reader`의 (6)이 그 장면이다. 오타 애스펙트와, 같은 `OrderService`의 `cancel()`을 고르는 애스펙트를 함께 올렸다.

```text
## (6) 진단 — 오타 애스펙트와, 같은 빈의 다른 메서드(cancel)를 고르는 애스펙트가 함께 있으면
  orders.place()   — @Timed 있음
    → "주문 완료" · 찍힌 줄 0
  …
    orders 가 프록시인가: true
    ((Advised) orders).getAdvisors():
      ExposeInvocationInterceptor · order=-2147483647
      execution(* com.example.demo.notes.aop.Services.OrderService.cancel(..)) · order=LOWEST
```

프록시는 맞는데 목록에 `@annotation(…Timed)` 식이 없다. 그래서 1단계는 `isAopProxy`가 아니라 어드바이저 목록을 본다(맞을 때의 목록은 runbook ②의 (비교)).

0단계를 테스트로 할 때: `@WebMvcTest`는 일반 `@Component`(애스펙트 포함)를 올리지 않고([Spring Boot 3.5 레퍼런스 "Auto-configured Spring MVC Tests"](https://docs.spring.io/spring-boot/3.5/reference/testing/spring-boot-applications.html)), Mockito 단위 테스트에는 프록시가 없다. `@SpringBootTest`나, 작은 컨텍스트 + `@EnableAspectJAutoProxy` + `@Import(애스펙트, 대상)`으로 확인한다(문서 근거, 실행하지 않았다).

### 8-2. 할 수 있다

명령과 출력은 [runbook.md](runbook.md)에 있다.

- [ ] **노트를 닫고**, "애스펙트를 만들었는데 줄이 안 찍힌다"를 받았을 때 8-1의 다섯 단계를 적고, 단계마다 확인 하나를 짝지어 말한다.
- [ ] 처음 보는 어노테이션의 읽는 쪽을 `grep` 둘로 찾고, `@annotation(timed)`는 매개변수 타입으로 읽는다(2-4).
- [ ] `final`이 0줄 또는 NPE가 되는 이유(3-1)와, 예외를 삼키는 애스펙트가 커밋을 만드는 순서(3-2)를 그린다.
- [ ] `Aspects.java`의 `TimedValueAspect` 몸통을 지우고 직접 쓴 뒤, `where`의 (3)에 `[timed:구현] PayApi.charge()`가 나오는지 본다(잘못 쓰면 NPE 같은 다른 출력이 나온다).
- [ ] `WebApp.java`의 `TimedInterceptor`를 고쳐 메서드 → 컨트롤러 클래스 순서로 `@Timed`를 찾게 하고, `web`의 `/admin/x`에서 `@Timed("클래스")`를 얻는다.

### 8-3. PR에서 물어볼 것

| 코드                                                         | 물어볼 것                                                                                                   |
| ------------------------------------------------------------ | ----------------------------------------------------------------------------------------------------------- |
| 새 `@interface` (런타임에 읽힌다)                            | `@Retention(RUNTIME)`이 있나? 없으면 애스펙트는 돌다가 NPE, 묶기는 0줄, 스테레오타입은 빈 0개(4절)          |
| 새 `@Aspect`                                                 | `@Component`가 있나? 프록시와 어드바이저를 확인하는 테스트가 있나?(2-1 · 8-1)                               |
| 공통 jar에 든 `@Aspect @Component`                           | 앱의 스캔 범위 안인가? 자동 설정 imports나 `@Import`로 등록하나?(2-1)                                       |
| 포인트컷의 짧은 이름 · 손으로 친 패키지                      | 오타면 조용히 0줄이다. 패키지까지 다 썼나?(2-2)                                                             |
| 예외를 잡는 어드바이스                                       | 다시 던지나? `@Transactional`과 같이 걸리면 커밋이 될 수 있다. `@Order`를 적었나?(3-2)                      |
| 어노테이션을 인터페이스 메서드에만 붙임                      | 구현 클래스가 있는 빈이면 내 `@annotation` 애스펙트는 0줄이다. 읽는 쪽이 인터페이스까지 찾나?(5-1, 7)       |
| 어드바이스 안의 `signature.getMethod().getAnnotation(…)`     | JDK 프록시에서 `null`이다. 매개변수로 묶었나?(5-2)                                                          |
| 같은 클래스 안에서 부르기 · `private` · `final` · `static`   | 프록시를 거치나? `final`이 필드를 쓰면 NPE다. 다른 빈으로 뺄 수 있나?(3-1)                                  |
| 내 어노테이션을 다른 어노테이션 위에 올림(합성)              | 읽는 쪽이 `@annotation`이면 빠진다. `@AliasFor`가 있나?(6절)                                                |
| 빈 · 프록시의 `getClass()`로 클래스 어노테이션을 찾는 코드   | 프록시면 `@Inherited` 없는 것은 `null`이다. `AopUtils.getTargetClass`를 쓰나?(9절 건너뛰기 표)              |
| 인터셉터의 `(HandlerMethod) handler`                         | 없는 주소면 `ClassCastException` → 500이다. `instanceof`로 거르나? `/error`에서도 도는 것을 아나?(7절)      |

---

## 9. 핵심 정리 · 지금은 건너뛰어도 되는 것

<details>
<summary>핵심 정리 (복습용, 1-2 답 맞춰 보기)</summary>

1. 0줄. `@Aspect`는 스캔 대상이 아니다. `@Component`를 붙여도 스캔 밖이면 빈이 아니다.
2. **③ WARN도 없이 0줄.** 이유는 DEBUG 로그(`rejected`)에만 있다.
3. 찍힌다. `AopAutoConfiguration`이 켠다. `spring.aop.auto=false`면 0줄.
4. 0줄. `this`는 프록시가 아니다. 다른 빈으로 뺀다.
5. 1줄. CGLIB는 `protected` · package-private도 덮어쓴다([Spring Framework 6.2.19 레퍼런스 원본 "Supported Pointcut Designators"의 NOTE](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/core/aop/ataspectj/pointcuts.adoc)).
6. **0줄, 필드를 쓰면 NPE.** 프록시 객체 자신의 메서드로 가고, 그 필드는 비어 있다.
7. 1줄. 자기 `@PostConstruct`의 `this.` 호출만 0줄.
8. **이 구성에서는 커밋.** 애스펙트가 트랜잭션 안쪽에서 예외를 삼켰다. `@Order`로 바깥에 세우면 롤백.
9. **돈다(1줄).** 그러나 안의 `getAnnotation`은 `null` → 업무 호출이 NPE.
10. 안 돈다(0줄).
11. 구현 클래스가 있으면 **0줄**(CGLIB · JDK 모두), 인터페이스만 있는 빈이면 **1줄**. 트랜잭션 · 캐시 속성 소스는 인터페이스까지 찾는다.
12. **`null`.** 인터페이스 메서드를 받았다. 묶는다.
13. 안 고른다. `@within(…)`이 고른다.
14. 안 고른다. 이름을 `||`로 따로 쓴다. 값은 `@AliasFor` + `findMergedAnnotation`.
15. 못 찾는다. `hm.getBeanType()`에서 따로 찾는다.
16. `ResourceHttpRequestHandler`라 `ClassCastException`. 확인 없이 바꾸면 404가 500. `/error`로 `preHandle`이 한 번 더.

</details>

**지금은 건너뛰어도 되는 것**

| 지금은 건너뛰어도 되는 것                                                  | 언제 볼까                                                                                                                                  |
| -------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------ |
| "스타터가 없는데 왜 애스펙트가 되지?"                                      | 이 레포 앱은 data-jpa 스타터 → `spring-aspects`가 aspectjweaver를 끌어온다(runbook ②-3). MyBatis 스타터는 안 끌어온다([mybatis-spring 3.0.5 pom](https://github.com/mybatis/spring/blob/mybatis-spring-3.0.5/pom.xml#L160-L166)에서 optional). Boot 4에서는 `spring-boot-starter-aop`가 `spring-boot-starter-aspectj`로 이름이 바뀌었다([Spring Boot 4.0 Migration Guide "AOP Starter POM"](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-4.0-Migration-Guide#aop-starter-pom)). aspectj가 없으면 애스펙트는 컴파일부터 안 된다(runbook ② (5)) |
| 빈 목록을 돌며 클래스 어노테이션 찾기(감사 · 권한 유틸)                    | 받은 빈은 프록시다. CGLIB 프록시의 `getClass()`에서는 `@Inherited`인 것만, JDK 프록시에서는 아무것도 안 보였다. `AopUtils.getTargetClass(빈)`부터 부른다(runbook ⑤) |
| 프록시 클래스 이름(`$$SpringCGLIB$$0` · `jdk.proxy2.$Proxy54`)             | `$$EnhancerBySpringCGLIB$$`는 Spring 5 시절 이름([5.3.39](https://github.com/spring-projects/spring-framework/blob/v5.3.39/spring-core/src/main/java/org/springframework/cglib/core/SpringNamingPolicy.java#L36) · [6.2.19](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-core/src/main/java/org/springframework/cglib/core/SpringNamingPolicy.java#L35) `SpringNamingPolicy` 소스), `jdk.proxyN` 패키지는 JDK 16+([JDK 16 릴리스 노트](https://www.oracle.com/java/technologies/javase/16-relnote-issues.html) "Proxy Classes Are Not Open for Reflective Access". 이름 자체는 [`Proxy` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/reflect/Proxy.html)상 정해지지 않았다). 번호는 만든 순서라 바뀐다. 판정은 `AopUtils.isAopProxy`로 |
| AspectJ 메타 문법 `execution(@(@…Timed *) * *(..))`                         | "`@Timed`가 붙은 어노테이션이 붙은 메서드"를 한 식으로 고른다(6절의 `[meta-pattern]`). 읽는 사람이 드물어 `\|\|`로 잇는 쪽을 권한다 |
| AspectJ 위빙(ajc · `-javaagent`) · `AopContext.currentProxy()`             | 다른 빈으로 못 뺄 때. 자기 호출은 `currentProxy()`로도 풀리지만 `private` · `final`은 위빙만 푼다. 재지 않았다                             |
| `final class`인 빈                                                          | CGLIB는 자식 클래스를 만들어야 하니 막힌다([Spring Framework 6.2.19 레퍼런스 원본 "Proxying Mechanisms"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/core/aop/proxying.adoc)). Kotlin은 기본이 `final`이다([캐시 3-2](../cache/concept.md#3-2-읽는-법), [Kotlin 문서 "Inheritance"](https://kotlinlang.org/docs/inheritance.html)). 재지 않았다         |
| 메서드 매개변수에 붙인 어노테이션(`@args` · `getParameterAnnotations`)     | `@Masked String password` 같은 매개변수 꼬리표를 만들 때                                                                                   |

**이 노트가 확인하지 못한 것**

- **다른 버전.** 실행은 Spring 6.2.19뿐이다(다른 버전은 같은 `catch`를 코드로 본 것까지).
- **레포 앱(`src/main`)에 애스펙트를 걸어 띄우기**, **진짜 MyBatis 매퍼 · 실제 DB 트랜잭션**(5-1은 흉내 · 속성 조회, 3-2는 가짜 매니저로 이 구성 하나), 애스펙트와 `@Transactional`의 시간 측정 범위, 테스트 슬라이스(문서 근거), WebFlux.

**더 보기**

- [runbook.md](runbook.md) — 명령 · 원본 출력 · DEBUG 로그 · `javap` · 확인한 것과 추론
- 관련: [기초 12 어노테이션](../basics/12-annotations.md) · [트랜잭션 8절](../transactions/concept.md#8-spring-transactional은-어떻게-동작하나--프록시) · [캐시 3절](../cache/concept.md#3-cacheable이-안-걸리는-호출) — 같은 프록시가 `@Transactional` · `@Cacheable`에서

**이전 / 다음**

- 이전: [검증 규칙을 직접 만들 때](../validation-custom/concept.md) — 색인에서 바로 앞 실무 노트. 그 노트 2-2절 · 10-1절이 이 노트 4 · 3절과 같은 뿌리다. 7절의 `/error` 두 번째 디스패치는 [예외가 HTTP 응답이 될 때](../error-response/concept.md)에서 나온다
- 다음: [스레드 모델](../thread-model/concept.md) — 요청 하나를 어느 스레드가 처리하나
- 추천 경로: [트랜잭션 · 동시성](../transactions/concept.md) — 3절의 프록시가 `@Transactional`을 어떻게 동작시키나
