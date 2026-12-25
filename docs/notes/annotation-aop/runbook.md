# 내 어노테이션이 안 먹을 때 — 런북

[concept.md](concept.md)의 실험을 돌리는 절차와, 2026-12-25 오후(16:42 ~ 16:46)에 이 맥에서 얻은 출력이다. 시나리오마다 3번 돌렸고, 세 번의 출력이 바이트 단위로 같았다(`md5`로 비교). 시간을 재는 실험은 없다. 애스펙트 · 인터셉터가 찍은 **줄 수**와 찾은 어노테이션만 본다.

## 목차

- [준비](#준비)
- [명령과 옵션](#명령과-옵션)
- [출력 읽는 법](#출력-읽는-법)
- [① 기본 모양 — first](#-기본-모양--first)
- [② 읽는 쪽 — reader](#-읽는-쪽--reader)
- [③ 호출 경로 — call](#-호출-경로--call)
- [④ 보존 정책 — retention](#-보존-정책--retention)
- [⑤ 붙인 자리 — where](#-붙인-자리--where)
- [⑥ 합성 — meta](#-합성--meta)
- [⑦ 인터셉터 — web](#-인터셉터--web)
- [단서 — 확인한 것과 추론](#단서--확인한-것과-추론)

## 준비

- Docker도 DB도 필요 없다. 시나리오마다 작은 Spring Boot 컨텍스트를 띄웠다가 내린다. 웹 서버는 `web`에서만 `127.0.0.1:18330`에 뜬다. 맥의 8080은 건드리지 않는다.
- 새 의존성은 하나다. `spring-boot-starter-aop`(Boot 3.5.15가 버전을 정한다)를 2026-12-25에 받았다. 새로 받은 파일은 스타터의 pom · module · jar(`spring-boot-starter-aop-3.5.15.jar`)뿐이고, 스타터가 끌어오는 `spring-aop` 6.2.19와 `aspectjweaver` 1.9.25.1은 이미 캐시에 있었다. 소스 세트 `aop`(`src/aop`)에만 넣었다. `spring-boot-starter-web`은 다른 소스 세트가 받아 둔 것이다.
- 명령은 레포 루트(`build.gradle`이 있는 곳)에서 친다. Gradle은 JDK 17로 띄우고, 실험 코드는 툴체인 JDK 21로 빌드된다(레포 규칙). fish · zsh 모두에서 도는 `env` 형태다.

```bash
env JAVA_HOME=$HOME/.sdkman/candidates/java/17.0.18-amzn \
  ./gradlew -q aopLab -Pscenario=first
```

`JAVA_HOME`은 이 맥의 sdkman 경로다. 자기 JDK 17 경로로 바꿔 쓴다. 아래에서는 짧게 `./gradlew -q aopLab ...`으로 적는다. 한 시나리오는 컨텍스트를 한 번 ~ 여덟 번 띄우고, 5 ~ 10초쯤 걸린다.

## 명령과 옵션

| 시나리오    | 노트        | 띄우는 것                                                         | 하는 일                                                                        |
| ----------- | ----------- | ----------------------------------------------------------------- | ------------------------------------------------------------------------------ |
| `first`     | 1절         | `TimedAspect` · `OrderService`                                    | `@Timed`가 있는 메서드 · 없는 메서드                                           |
| `reader`    | 2절         | 컨텍스트 여덟 번                                                  | `@Component` 없는 애스펙트, 포인트컷 오타 넷, `spring.aop.auto=false`, aspectj 없이 컴파일 |
| `call`      | 3절         | `TimedAspect` · `Repo` · `CallService` · `Warmup`                 | 열 가지 부르기 + 시작 중 `@PostConstruct` 둘                                   |
| `retention` | 4절         | `NoRetAspect` / `NoRetBindAspect` / `stereo` 스캔                 | `@Retention` 없는 어노테이션을 이름 · 묶기 · 스테레오타입으로                   |
| `where`     | 5절         | `InspectAspect`(또는 `TimedValueAspect`) · `WithinAspect` · `PayService` · `ClassLevelService` | CGLIB · JDK 프록시 · 묶는 모양을 차례로                 |
| `meta`      | 6절         | 리플렉션 + `TimedAspect` · `TimedOrderAspect` · `MetaPatternAspect` · `MetaService` | `@GetMapping`과 `@RequestMapping`, 내 합성 어노테이션          |
| `web`       | 7절         | 컨트롤러 셋 · `TimedInterceptor` · `NaiveInterceptor` (127.0.0.1:18330) | 요청 일곱 개, 인터셉터가 본 것                                           |

앱 설정은 `-Pargs`로 넘긴다. 그 시나리오가 띄우는 **모든** 컨텍스트에 들어간다.

```bash
./gradlew -q aopLab -Pscenario=reader \
  -Pargs='--logging.level.org.springframework.aop.aspectj=debug'
```

## 출력 읽는 법

```text
  orders.place()                     ← 부른 것
    [timed] OrderService.place()     ← 애스펙트가 찍은 줄(들여 쓴 [이름] 줄)
    → "주문 완료" · 찍힌 줄 1        ← 돌려받은 값(또는 예외 이름) · 그동안 찍힌 [ ] 줄 수
      Cannot invoke …                ← 예외라면 그 메시지(패키지 이름은 줄였다)
```

로그는 WARN 이상만 콘솔에 나오게 했다(`logging.level.root=WARN`). 아무 로그도 안 보이면 WARN 이상이 하나도 없었다는 뜻이다.

## ① 기본 모양 — first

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
  주입받은 orders 의 클래스: com.example.demo.notes.aop.Services$OrderService$$SpringCGLIB$$0
```

## ② 읽는 쪽 — reader

```bash
./gradlew -q aopLab -Pscenario=reader
```

```text
## (1) 기준 — 스타터 있음 · @EnableAspectJAutoProxy 없음
  orders.place()
    [timed] OrderService.place()
    → "주문 완료" · 찍힌 줄 1
  자동 프록시 생성기: AnnotationAwareAspectJAutoProxyCreator · proxyTargetClass=true

## (2) @Aspect 만 붙인 클래스 — 스캔 범위 안, @Component 없음
  NoComponentAspect 빈 개수: 0
  readerService.place()
    → "주문" · 찍힌 줄 0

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

### ②-2 DEBUG 로그로 이유 보기

(3-a) · (3-c) · (3-d)는 시작 실패도 WARN도 없이 0줄이었다. 포인트컷을 읽는 쪽의 로그를 DEBUG로 켜고 `rejected`만 골랐다.

```bash
./gradlew -q aopLab -Pscenario=reader \
  -Pargs='--logging.level.org.springframework.aop.aspectj=debug' \
  | grep rejected
```

```text
DEBUG [AspectJExpressionPointcut] Pointcut parser rejected expression [@annotation(com.example.demo.notes.aop.Timd)]: java.lang.IllegalArgumentException: error Type referred to is not an annotation type: com$example$demo$notes$aop$Timd
DEBUG [AspectJExpressionPointcut] Pointcut parser rejected expression [@annotation(Timed)]: java.lang.IllegalArgumentException: error Type referred to is not an annotation type: Timed
DEBUG [AspectJExpressionPointcut] Pointcut parser rejected expression [@annotation(time)]: java.lang.IllegalArgumentException: error Type referred to is not an annotation type: time
```

로그를 켜지 않은 출력(위 ②)과 줄 수 · 결과는 같았다. (4-a)에는 이 로그도 없다. 자동 프록시 생성기가 없으니 애스펙트를 읽는 일 자체가 일어나지 않았다.

### ②-3 레포 앱의 aspectjweaver — dependencies

레포 앱(`src/main`)에는 `spring-boot-starter-aop`가 없다. 그래도 aspectjweaver가 있는지 의존성 그래프로 봤다.

```bash
./gradlew -q dependencies --configuration runtimeClasspath \
  | grep -E "starter-data-jpa|spring-aspects|aspectjweaver"
```

```text
+--- org.springframework.boot:spring-boot-starter-data-jpa -> 3.5.15
|    \--- org.springframework:spring-aspects:6.2.19
|         \--- org.aspectj:aspectjweaver:1.9.22.1 -> 1.9.25.1
```

(사이의 줄은 `grep`이 걸렀다. `spring-aspects`는 `spring-boot-starter-data-jpa` 바로 아래 줄기다.) 이 노트의 소스 세트에서는 스타터가 끌어온다.

```bash
./gradlew -q dependencies --configuration aopRuntimeClasspath \
  | grep -E "starter-aop|aspectjweaver"
```

```text
\--- org.springframework.boot:spring-boot-starter-aop -> 3.5.15
     \--- org.aspectj:aspectjweaver:1.9.25.1
```

### ②-4 누가 읽는지 찾기 — grep

노트 2-5의 직접 해 보기. 결과의 순서는 파일 시스템이 디렉터리를 읽는 순서라 다른 맥 · 리눅스에서는 다를 수 있다.

```bash
grep -rn --include='*.java' 'notes.aop.Timed)' src/aop/java
```

```text
src/aop/java/com/example/demo/notes/aop/reader/NoComponentAspect.java:11:    @Around("@annotation(com.example.demo.notes.aop.Timed)")
src/aop/java/com/example/demo/notes/aop/Aspects.java:23:        @Around("@annotation(com.example.demo.notes.aop.Timed)")
src/aop/java/com/example/demo/notes/aop/Aspects.java:118:        @Around("@annotation(com.example.demo.notes.aop.Timed)")
src/aop/java/com/example/demo/notes/aop/Aspects.java:144:        @Around("@within(com.example.demo.notes.aop.Timed)")
```

```bash
grep -rn --include='*.java' -E '"@(annotation|within)\(' src/aop/java
```

```text
src/aop/java/com/example/demo/notes/aop/AopLab.java:235:                    @Around("@annotation(Timed)")
src/aop/java/com/example/demo/notes/aop/reader/NoComponentAspect.java:11:    @Around("@annotation(com.example.demo.notes.aop.Timed)")
src/aop/java/com/example/demo/notes/aop/Aspects.java:23:        @Around("@annotation(com.example.demo.notes.aop.Timed)")
src/aop/java/com/example/demo/notes/aop/Aspects.java:40:        @Around("@annotation(timed)")
src/aop/java/com/example/demo/notes/aop/Aspects.java:55:        @Around("@annotation(com.example.demo.notes.aop.Timd)")
src/aop/java/com/example/demo/notes/aop/Aspects.java:65:        @Around("@annotation(Timed)")
src/aop/java/com/example/demo/notes/aop/Aspects.java:79:        @Around("@annotation(time)")
src/aop/java/com/example/demo/notes/aop/Aspects.java:91:        @Around("@annotation(com.example.demo.notes.aop.TimedNoRet)")
src/aop/java/com/example/demo/notes/aop/Aspects.java:106:        @Around("@annotation(t)")
src/aop/java/com/example/demo/notes/aop/Aspects.java:118:        @Around("@annotation(com.example.demo.notes.aop.Timed)")
src/aop/java/com/example/demo/notes/aop/Aspects.java:144:        @Around("@within(com.example.demo.notes.aop.Timed)")
src/aop/java/com/example/demo/notes/aop/Aspects.java:156:        @Around("@annotation(com.example.demo.notes.aop.TimedOrder)")
src/aop/java/com/example/demo/notes/aop/other/ShortNameOtherAspect.java:10: * 2절. ShortNameAspect 와 같은 포인트컷 "@annotation(Timed)" 인데, 애스펙트가 다른 패키지에 있다.
src/aop/java/com/example/demo/notes/aop/other/ShortNameOtherAspect.java:17:    @Around("@annotation(Timed)")
```

(`AopLab.java`의 줄은 2절 (5)에서 컴파일만 해 보는 문자열이다. `ShortNameOtherAspect.java:10`은 주석이다.)

```bash
grep -rn --include='*.java' 'Timed.class' src/aop/java
```

```text
src/aop/java/com/example/demo/notes/aop/WebApp.java:97:                    + AopLab.ann(hm.getMethod().getAnnotation(Timed.class)));
src/aop/java/com/example/demo/notes/aop/WebApp.java:99:                    + AopLab.ann(hm.getMethodAnnotation(Timed.class))
src/aop/java/com/example/demo/notes/aop/WebApp.java:100:                    + " · hasMethodAnnotation=" + hm.hasMethodAnnotation(Timed.class));
src/aop/java/com/example/demo/notes/aop/WebApp.java:102:                    + AopLab.ann(hm.getBeanType().getAnnotation(Timed.class)));
src/aop/java/com/example/demo/notes/aop/WebApp.java:104:                    + AopLab.ann(AnnotatedElementUtils.findMergedAnnotation(hm.getBeanType(), Timed.class)));
src/aop/java/com/example/demo/notes/aop/AopLab.java:459:                    name + "()", ann(m.getAnnotation(Timed.class)),
src/aop/java/com/example/demo/notes/aop/AopLab.java:460:                    ann(AnnotatedElementUtils.findMergedAnnotation(m, Timed.class)));
src/aop/java/com/example/demo/notes/aop/TimedOrder.java:15:    @AliasFor(annotation = Timed.class, attribute = "value")
src/aop/java/com/example/demo/notes/aop/other/ShortNameOtherAspect.java:15:    static final Class<?> IMPORTED = Timed.class;   // import 가 쓰이게 둔 줄
src/aop/java/com/example/demo/notes/aop/Aspects.java:75:     *  클래스 파일 Timed.class 를 잘못 집어 다른 오류가 난다 — 이 노트의 관심사가 아니다.)
src/aop/java/com/example/demo/notes/aop/Aspects.java:124:                    + " · getAnnotation → " + value(sig.getAnnotation(Timed.class)));
src/aop/java/com/example/demo/notes/aop/Aspects.java:126:                    + " · getAnnotation → " + value(most.getAnnotation(Timed.class)));
src/aop/java/com/example/demo/notes/aop/Aspects.java:128:                    + value(AnnotatedElementUtils.findMergedAnnotation(most, Timed.class)));
```

## ③ 호출 경로 — call

```bash
./gradlew -q aopLab -Pscenario=call
```

```text
## 시작
  (시작 중) CallService 의 @PostConstruct 가 this.place() 를 부른다
    → 찍힌 줄 0
  (시작 중) Warmup 의 @PostConstruct 가 주입받은 calls.place() 를 부른다
    [timed] CallService.place()
    → 찍힌 줄 1
  주입받은 calls 의 클래스: com.example.demo.notes.aop.Services$CallService$$SpringCGLIB$$1
  (진짜 객체의 self 필드: com.example.demo.notes.aop.Services$CallService$$SpringCGLIB$$0 — @Lazy 가 만든 지연 프록시)

## 부르기
  (1) calls.place()
    [timed] CallService.place()
    → "주문 · 재고 3" · 찍힌 줄 1
  (2) calls.placeTwice()
    → "주문 · 재고 3" · 찍힌 줄 0
  (3) calls.placeTwiceViaSelf()
    [timed] CallService.place()
    [timed] CallService.place()
    → "주문 · 재고 3" · 찍힌 줄 2
  (4) new CallService(new Repo()).place()
    → "주문 · 재고 3" · 찍힌 줄 0
  (5) calls.prot()
    [timed] CallService.prot()
    → "protected · 재고 3" · 찍힌 줄 1
  (6) calls.pkg()
    [timed] CallService.pkg()
    → "package-private · 재고 3" · 찍힌 줄 1
  (7) calls.callPriv() → this.priv()
    → "private · 재고 3" · 찍힌 줄 0
  (8) calls.fin()
    → NullPointerException · 찍힌 줄 0
      Cannot invoke "Services$Repo.find()" because "this.repo" is null
  (9) calls.finNoField()
    → "final · 필드 안 씀" · 찍힌 줄 0
  (10) CallService.stat()
    → "static" · 찍힌 줄 0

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

### ③-2 final 메서드의 DEBUG 로그

시작할 때 WARN은 없었다. CGLIB 프록시를 만드는 쪽의 로그를 DEBUG로 켰다.

```bash
./gradlew -q aopLab -Pscenario=call \
  -Pargs='--logging.level.org.springframework.aop.framework=debug' \
  | grep 'Final method'
```

```text
DEBUG [CglibAopProxy] Final method [public final java.lang.String com.example.demo.notes.aop.Services$CallService.fin()] cannot get proxied via CGLIB: Calls to this method will NOT be routed to the target instance and might lead to NPEs against uninitialized fields in the proxy instance.
DEBUG [CglibAopProxy] Final method [public final java.lang.String com.example.demo.notes.aop.Services$CallService.finNoField()] cannot get proxied via CGLIB: Calls to this method will NOT be routed to the target instance and might lead to NPEs against uninitialized fields in the proxy instance.
```

이 두 줄은 `(시작 중) CallService 의 @PostConstruct …` 줄보다 **앞에** 찍혔다. `self` 자리에 넣을 `@Lazy` 지연 프록시를 만들 때 이미 `CallService` 클래스를 검사했기 때문이다(같은 실행의 `self` 필드 줄: `$$SpringCGLIB$$0`).

## ④ 보존 정책 — retention

```bash
./gradlew -q aopLab -Pscenario=retention
```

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

### ④-2 javap로 본 클래스 파일

`@Retention`을 안 쓴 `@TimedNoRet`이 클래스 파일에 어떻게 남았나. `javap`은 JDK 21 것을 쓴다(클래스 파일이 Java 21 형식이다).

```bash
./gradlew -q compileAopJava
javap -v -p -cp build/classes/java/aop \
  'com.example.demo.notes.aop.Services$NoRetService'
```

```text
  public java.lang.String a();
    descriptor: ()Ljava/lang/String;
    flags: (0x0001) ACC_PUBLIC
    Code:
      stack=1, locals=1, args_size=1
         0: ldc           #7                  // String a 본문
--
    RuntimeInvisibleAnnotations:
      0: #19(#20=s#21)
        com.example.demo.notes.aop.TimedNoRet(
          value="감사"
        )
}
```

(메서드 `a()` 부분만 옮겼다. `--`는 사이를 줄인 자리다.) `RuntimeInvisibleAnnotations`, 곧 "적혀는 있지만 리플렉션에는 안 보이는" 칸이다([기초 12 3-2](../basics/12-annotations.md#3-2-클래스-파일에는-무엇이-남았나)).

### ④-3 DEBUG 로그

```bash
./gradlew -q aopLab -Pscenario=retention \
  -Pargs='--logging.level.org.springframework.aop.aspectj=debug' \
  | grep rejected
```

```text
DEBUG [AspectJExpressionPointcut] Pointcut parser rejected expression [@annotation(t)]: java.lang.IllegalArgumentException: error Annotation type com.example.demo.notes.aop.TimedNoRet does not have runtime retention
```

## ⑤ 붙인 자리 — where

```bash
./gradlew -q aopLab -Pscenario=where
```

```text
## (1) 기본 설정 — CGLIB 프록시 (proxy-target-class=true)
  pay 의 클래스: com.example.demo.notes.aop.Services$PayService$$SpringCGLIB$$0
    isAopProxy=true · isCglibProxy=true · isJdkDynamicProxy=false
    AopUtils.getTargetClass(pay)  = PayService
    ClassUtils.getUserClass(pay)  = PayService
    proxiedUserInterfaces         = [SpringProxy]

  pay.pay()     — @Timed("인터페이스")는 인터페이스 메서드에만
    → "pay 본문" · 찍힌 줄 0
  pay.charge()  — @Timed("구현")은 구현 클래스 메서드에만
    [timed] PayService.charge()
      signature.getMethod()   = PayService.charge() · getAnnotation → "구현"
      getMostSpecificMethod   = PayService.charge() · getAnnotation → "구현"
      findMergedAnnotation(위) → "구현"
    → "charge 본문" · 찍힌 줄 1

  클래스에 붙은 꼬리표를 프록시에서 찾기 (PayService 에 @Tagged · @TaggedPlain)
    pay.getClass().getAnnotation(Tagged)        → @Tagged   (@Inherited 있음)
    pay.getClass().getAnnotation(TaggedPlain)   → null   (@Inherited 없음)
    AnnotationUtils.findAnnotation(그 클래스, TaggedPlain) → @TaggedPlain
    AopUtils.getTargetClass(pay).getAnnotation(TaggedPlain) → @TaggedPlain

  클래스에 @Timed("클래스") — ClassLevelService 의 클래스: com.example.demo.notes.aop.Services$ClassLevelService$$SpringCGLIB$$0
  c.a()
    [within] ClassLevelService.a()
    → "a 본문" · 찍힌 줄 1

## (2) spring.aop.proxy-target-class=false — 인터페이스가 있으면 JDK 동적 프록시
  pay 의 클래스: jdk.proxy2.$Proxy52
    isAopProxy=true · isCglibProxy=false · isJdkDynamicProxy=true
    AopUtils.getTargetClass(pay)  = PayService
    ClassUtils.getUserClass(pay)  = $Proxy52
    proxiedUserInterfaces         = [PayApi]

  pay.pay()     — @Timed("인터페이스")는 인터페이스 메서드에만
    → "pay 본문" · 찍힌 줄 0
  pay.charge()  — @Timed("구현")은 구현 클래스 메서드에만
    [timed] PayApi.charge()
      signature.getMethod()   = PayApi.charge() · getAnnotation → null
      getMostSpecificMethod   = PayService.charge() · getAnnotation → "구현"
      findMergedAnnotation(위) → "구현"
    → "charge 본문" · 찍힌 줄 1

  클래스에 붙은 꼬리표를 프록시에서 찾기 (PayService 에 @Tagged · @TaggedPlain)
    pay.getClass().getAnnotation(Tagged)        → null   (@Inherited 있음)
    pay.getClass().getAnnotation(TaggedPlain)   → null   (@Inherited 없음)
    AnnotationUtils.findAnnotation(그 클래스, TaggedPlain) → null
    AopUtils.getTargetClass(pay).getAnnotation(TaggedPlain) → @TaggedPlain

  클래스에 @Timed("클래스") — ClassLevelService 의 클래스: com.example.demo.notes.aop.Services$ClassLevelService$$SpringCGLIB$$0
  c.a()
    [within] ClassLevelService.a()
    → "a 본문" · 찍힌 줄 1

## (3) (2)와 같고, 애스펙트만 값을 매개변수로 묶는 모양 @annotation(timed)
  pay 의 클래스: jdk.proxy2.$Proxy52
    isAopProxy=true · isCglibProxy=false · isJdkDynamicProxy=true
    AopUtils.getTargetClass(pay)  = PayService
    ClassUtils.getUserClass(pay)  = $Proxy52
    proxiedUserInterfaces         = [PayApi]

  pay.pay()     — @Timed("인터페이스")는 인터페이스 메서드에만
    → "pay 본문" · 찍힌 줄 0
  pay.charge()  — @Timed("구현")은 구현 클래스 메서드에만
    [timed:구현] PayApi.charge()
    → "charge 본문" · 찍힌 줄 1

  클래스에 붙은 꼬리표를 프록시에서 찾기 (PayService 에 @Tagged · @TaggedPlain)
    pay.getClass().getAnnotation(Tagged)        → null   (@Inherited 있음)
    pay.getClass().getAnnotation(TaggedPlain)   → null   (@Inherited 없음)
    AnnotationUtils.findAnnotation(그 클래스, TaggedPlain) → null
    AopUtils.getTargetClass(pay).getAnnotation(TaggedPlain) → @TaggedPlain

  클래스에 @Timed("클래스") — ClassLevelService 의 클래스: com.example.demo.notes.aop.Services$ClassLevelService$$SpringCGLIB$$0
  c.a()
    [within] ClassLevelService.a()
    → "a 본문" · 찍힌 줄 1
```

## ⑥ 합성 — meta

```bash
./gradlew -q aopLab -Pscenario=meta
```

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

## ⑦ 인터셉터 — web

```bash
./gradlew -q aopLab -Pscenario=web
```

```text
GET /a
    preHandle REQUEST /a
      handler = OrderController.a()
      hm.getMethod().getAnnotation(Timed)  → @Timed("a")
      hm.getMethodAnnotation(Timed)        → @Timed("a") · hasMethodAnnotation=true
      hm.getBeanType().getAnnotation(Timed) → null
      findMergedAnnotation(beanType, Timed) → null
  → 200
GET /b
    preHandle REQUEST /b
      handler = OrderController.b()
      hm.getMethod().getAnnotation(Timed)  → null
      hm.getMethodAnnotation(Timed)        → @Timed("b") · hasMethodAnnotation=true
      hm.getBeanType().getAnnotation(Timed) → null
      findMergedAnnotation(beanType, Timed) → null
  → 200
GET /c
    preHandle REQUEST /c
      handler = OrderController.c()
      hm.getMethod().getAnnotation(Timed)  → null
      hm.getMethodAnnotation(Timed)        → null · hasMethodAnnotation=false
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
ERROR [[dispatcherServlet]] Servlet.service() for servlet [dispatcherServlet] in context with path [] threw exception [Request processing failed: java.lang.ClassCastException: class org.springframework.web.servlet.resource.ResourceHttpRequestHandler cannot be cast to class org.springframework.web.method.HandlerMethod (org.springframework.web.servlet.resource.ResourceHttpRequestHandler and org.springframework.web.method.HandlerMethod are in unnamed module of loader 'app')] with root cause
    preHandle ERROR /error
      handler = BasicErrorController.error()
      hm.getMethod().getAnnotation(Timed)  → null
      hm.getMethodAnnotation(Timed)        → null · hasMethodAnnotation=false
      hm.getBeanType().getAnnotation(Timed) → null
      findMergedAnnotation(beanType, Timed) → null
  → 500
```

`→ 404`가 `preHandle` 두 번 뒤에 찍힌 것은 순서가 그렇게 일어나서다. 첫 요청(`REQUEST /nope`)이 404로 끝나자 Tomcat이 같은 요청 안에서 `/error`로 `ERROR` 디스패치를 했고, 그 응답이 클라이언트에 왔다.

`/naive/nope`에는 인터셉터가 둘 걸린다. 모든 경로에 거는 `TimedInterceptor`가 먼저 돌아 위의 네 줄을 찍고, `/naive/**`에만 건 `NaiveInterceptor`가 확인 없이 `(HandlerMethod) handler`를 해서 `ClassCastException`을 던졌다. `ERROR` 줄은 Tomcat(`[dispatcherServlet]`)이 남긴 것이고, 스택 트레이스는 콘솔 패턴의 `%nopex`로 찍지 않게 했다.

## 단서 — 확인한 것과 추론

| 노트의 문장                                                                 | 근거                                                                                                                                                       |
| --------------------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `@Aspect`만으로는 빈이 안 된다                                              | 실측(② (2) 빈 0개)                                                                                                                                         |
| 포인트컷 오류는 조용하다(시작 실패 · WARN 없음)                             | 실측(② (3), ②-2) + 소스 `AspectJExpressionPointcut.matches`(Spring 6.2.19, 예외를 잡아 `pointcutParsingFailed` · DEBUG)                                     |
| 다른 버전에서도 조용한가                                                     | 확인하지 않았다. 이 노트는 Spring 6.2.19만 쟀다                                                                                                            |
| 짧은 이름은 같은 패키지면 찾고, 다른 패키지면 `import`가 있어도 못 찾는다   | 실측(② (3-b) · (3-c)). AspectJ가 짧은 이름을 어디서 찾는지의 규칙은 소스까지 따라가지 않았다                                                              |
| Boot가 `@EnableAspectJAutoProxy`를 대신 켠다 · 조건                         | 실측(② (1) 생성기 이름 · (4)) + 소스 `AopAutoConfiguration`(Boot 3.5.15: `spring.aop.auto` · `@ConditionalOnClass(Advice.class)` · `proxyTargetClass=true` 기본) |
| 레포 앱에 스타터 없이 aspectjweaver가 있다                                  | 실측(②-3 의존성 그래프). 레포 앱을 띄워 애스펙트를 걸어 보지는 않았다                                                                                      |
| `protected` · package-private이 걸린다                                      | 실측(③ (5) · (6)). 바깥 호출은 같은 패키지의 `AopLab`에서 했다                                                                                             |
| `final`은 프록시 객체 자신의 메서드로 가고 필드가 비어 있다                 | 실측(③ (8) NPE 메시지 `this.repo is null` · (9)) + DEBUG 로그(③-2) + 소스 `CglibAopProxy.doValidateClass`(인터페이스 구현 메서드만 WARN)             |
| 캐시 3절과 판정이 같다                                                      | 이 노트 ③과 [캐시 3-1](../cache/concept.md#3-1-실험)의 표를 줄마다 맞대 봤다(자기 호출 · `private` 안 걸림, `protected` · package-private 걸림, `final` NPE) |
| 이름 끝 `$$SpringCGLIB$$1`은 `@Lazy` 지연 프록시가 `$$0`을 먼저 가져가서다  | 실측(③ `self` 필드 줄이 `$$0`). 번호를 매기는 규칙 자체는 소스로 확인하지 않았다                                                                           |
| `@Retention` 없는 어노테이션도 이름 매칭으로 고른다 · AspectJ가 클래스 파일을 연다 | 실측(④ (2)) + aspectjweaver 1.9.25.1 소스 `Java15AnnotationFinder.getAnnotations`(RUNTIME 어노테이션만으로 충분하지 않으면 BCEL로 클래스 파일을 읽는다) + javap(④-2) |
| 묶기는 `RUNTIME`이 아니면 안 된다                                           | 실측(④ (3)) + DEBUG 로그(④-3)                                                                                                                              |
| 내 스테레오타입은 `RUNTIME`이 아니면 빈이 안 된다                           | 실측(④ (4)). 스캔이 클래스 파일을 읽을 때 "실행 중에 보이는 칸"만 본다는 것은 [기초 12 1-2](../basics/12-annotations.md#1-2-읽는-쪽-셋)의 문장이다          |
| `@annotation`은 인터페이스 메서드의 어노테이션을 못 본다(CGLIB · JDK)       | 실측(⑤ (1) · (2) `pay.pay()` 0줄)                                                                                                                          |
| JDK 프록시에서 `signature.getMethod()`는 인터페이스 메서드                  | 실측(⑤ (2) `PayApi.charge()`)                                                                                                                              |
| 묶으면 JDK 프록시에서도 값이 온다                                           | 실측(⑤ (3) `[timed:구현]`)                                                                                                                                 |
| CGLIB 프록시 `getClass()`에서는 `@Inherited`만 보인다 · JDK는 둘 다 안 보인다 | 실측(⑤ (1) · (2)의 꼬리표 줄)                                                                                                                             |
| `ClassUtils.getUserClass`는 JDK 프록시를 못 푼다                            | 실측(⑤ (2) `$Proxy52`)                                                                                                                                     |
| `$Proxy` 번호는 만든 순서로 매긴다                                          | JDK `Proxy` 구현의 일반 규칙으로 쓴 말이다. 이 실험에서는 세 번 모두 `$Proxy52`였다                                                                        |
| `findAnnotation`은 메타 어노테이션의 선언값, `findMergedAnnotation`은 붙인 곳 값까지 | 실측(⑥ (1) `path=[]` 대 `path=[/orders]`)                                                                                                            |
| `@AliasFor`가 없으면 값이 안 넘어간다                                       | 실측(⑥ (2) `refund()` → `@Timed("")`)                                                                                                                      |
| `@annotation`은 메타로 붙은 것을 못 고른다 · AspectJ 메타 문법은 고른다     | 실측(⑥ (3))                                                                                                                                                |
| `getMethodAnnotation`이 합성 · 인터페이스 메서드까지 찾는다 · 클래스는 못 찾는다 | 실측(⑦ `/b` · `/spec` · `/admin/x`)                                                                                                                    |
| 없는 주소는 `ResourceHttpRequestHandler`, 이어서 `/error`로 `preHandle` 한 번 더 | 실측(⑦ `/nope`)                                                                                                                                         |
| 확인 없이 바꾸면 404가 500이 된다                                           | 실측(⑦ `/naive/nope` → 500 · Tomcat ERROR 한 줄)                                                                                                           |
