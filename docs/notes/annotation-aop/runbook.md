# 내 어노테이션이 안 먹을 때 — 런북

[concept.md](concept.md)의 실험을 돌리는 절차와, 2026-12-25 오후(17:11 ~ 17:12)에 이 맥에서 얻은 출력이다. 시나리오마다 3번 돌렸고, 세 번의 출력이 바이트 단위로 같았다(`md5`로 비교). 시간을 재는 실험은 없다. 애스펙트 · 인터셉터가 찍은 **줄 수**와 찾은 어노테이션만 본다.

## 목차

- [준비](#준비)
- [명령과 옵션](#명령과-옵션)
- [출력 읽는 법](#출력-읽는-법)
- [① 기본 모양 — first](#-기본-모양--first)
- [② 읽는 쪽 — reader](#-읽는-쪽--reader)
- [③ 호출 경로 — call · advice](#-호출-경로--call--advice)
- [④ 보존 정책 — retention](#-보존-정책--retention)
- [⑤ 붙인 자리 — where](#-붙인-자리--where)
- [⑥ 합성 — meta](#-합성--meta)
- [⑦ 인터셉터 — web](#-인터셉터--web)
- [단서 — 확인한 것과 추론](#단서--확인한-것과-추론)

## 준비

- Docker도 DB도 필요 없다. 시나리오마다 작은 Spring Boot 컨텍스트를 띄웠다가 내린다. 웹 서버는 `web`에서만 `127.0.0.1:18330`에 뜬다. 맥의 8080은 건드리지 않는다.
- 새로 받은 의존성은 하나다. `spring-boot-starter-aop`(Boot 3.5.15가 버전을 정한다)를 2026-12-25에 받았다. 새로 받은 파일은 스타터의 pom · module · jar(`spring-boot-starter-aop-3.5.15.jar`)뿐이고, 스타터가 끌어오는 `spring-aop` 6.2.19와 `aspectjweaver` 1.9.25.1은 이미 캐시에 있었다. 3-2 · 5-1의 `@Transactional` · `@Cacheable`용 `spring-tx` 6.2.19도 캐시에 있던 것이다(`--offline`으로 빌드해 새로 받지 않은 것을 확인했다). 모두 소스 세트 `aop`(`src/aop`)에만 넣었다.
- 명령은 레포 루트(`build.gradle`이 있는 곳)에서 친다. Gradle은 JDK 17로 띄우고, 실험 코드는 툴체인 JDK 21로 빌드된다(레포 규칙). fish · zsh 모두에서 도는 `env` 형태다.

```bash
env JAVA_HOME=$HOME/.sdkman/candidates/java/17.0.18-amzn \
  ./gradlew -q aopLab -Pscenario=first
```

`JAVA_HOME`은 이 맥의 sdkman 경로다. 자기 JDK 17 경로로 바꿔 쓴다. 아래에서는 짧게 `./gradlew -q aopLab ...`으로 적는다. 한 시나리오는 컨텍스트를 한 번 ~ 열한 번 띄우고, 5 ~ 15초쯤 걸린다.

## 명령과 옵션

| 시나리오    | 노트   | 띄우는 것                                                                        | 하는 일                                                                                       |
| ----------- | ------ | -------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------- |
| `first`     | 1절    | `TimedAspect` · `OrderService`                                                   | `@Timed`가 있는 메서드 · 없는 메서드                                                          |
| `reader`    | 2 · 8절 | 컨텍스트 열한 번                                                                 | `@Component` 없는 애스펙트 · 스캔 밖 애스펙트, 포인트컷 오타 넷, `spring.aop.auto=false`, aspectj 없이 컴파일, 어드바이저 목록 |
| `call`      | 3-1    | `TimedAspect` · `Repo` · `CallService` · `Warmup`                                | 열 가지 부르기 + 시작 중 `@PostConstruct` 둘                                                  |
| `advice`    | 3-2    | 삼키는 애스펙트 · 가짜 트랜잭션 매니저 · `Writer` / `BadAspect` · `Calc`         | 예외를 삼키는 애스펙트와 `@Transactional`의 순서, 어드바이스의 `null` · 검사 예외              |
| `retention` | 4절    | `NoRetAspect` / `NoRetBindAspect` / `stereo` 스캔                                | `@Retention` 없는 어노테이션을 이름 · 묶기 · 스테레오타입으로                                  |
| `where`     | 5절    | `InspectAspect`(또는 `TimedValueAspect`) · `WithinAspect` · `PayService` · `ClassLevelService` / 매퍼 / 속성 소스 | CGLIB · JDK 프록시 · 묶는 모양 · 매퍼 모양 · `@Transactional` · `@Cacheable` 조회 |
| `meta`      | 6절    | 리플렉션 + `TimedAspect` · `TimedOrderAspect` · `MetaPatternAspect` · `MetaService` | `@GetMapping`과 `@RequestMapping`, 내 합성 어노테이션                                       |
| `web`       | 7절    | 컨트롤러 셋 · `TimedInterceptor` · `NaiveInterceptor` (127.0.0.1:18330)          | 요청 일곱 개, 인터셉터가 본 것                                                                |

앱 설정은 `-Pargs`로 넘긴다. 그 시나리오가 띄우는 **모든** 컨텍스트에 들어간다. DEBUG 로그는 이 런북 전체에서 한 모양으로 켠다.

```bash
./gradlew -q aopLab -Pscenario=reader \
  -Pargs='--logging.level.org.springframework.aop=debug'
```

## 출력 읽는 법

```text
  orders.place()                     ← 부른 것
    [timed] OrderService.place()     ← 애스펙트가 찍은 줄(들여 쓴 [이름] 줄)
      tx 시작                        ← 세지 않는 줄(본문 · 가짜 트랜잭션 매니저)
    → "주문 완료" · 찍힌 줄 1        ← 돌려받은 값(또는 예외 이름) · 그동안 찍힌 [ ] 줄 수
      Cannot invoke …                ← 예외라면 그 메시지(패키지 이름은 줄였다)
```

로그는 WARN 이상만 콘솔에 나오게 했다(`logging.level.root=WARN`). 아무 로그도 안 보이면 WARN 이상이 하나도 없었다는 뜻이다. 스택 트레이스는 콘솔 패턴의 `%nopex`로 찍지 않게 했다.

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
  꺼낸 orders 빈의 클래스: com.example.demo.notes.aop.Services$OrderService$$SpringCGLIB$$0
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
 (2-b) @Aspect @Component 를 다 붙였지만 스캔 밖 패키지(lib) — 공통 jar 흉내
    LibAspect 빈 개수: 0
  readerService.place()
    → "주문" · 찍힌 줄 0
 (2-c) 같은 LibAspect 를 @Import 로 가져옴
    LibAspect 빈 개수: 1
  readerService.place()
    [lib] ReaderService.place()
    → "주문" · 찍힌 줄 1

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

## (5) aspectj 가 클래스패스에 없을 때 — TimedAspect 와 같은 모양의 작은 클래스를 컴파일해 본다
 (5-a) 클래스패스 그대로
  [TimedAspect] 컴파일 성공
 (5-b) 이름에 aspectj 가 든 jar 만 뺌
  [TimedAspect] 컴파일 실패
      1번 줄: package org.aspectj.lang does not exist
      2번 줄: package org.aspectj.lang.annotation does not exist
      3번 줄: package org.aspectj.lang.annotation does not exist
      5번 줄: cannot find symbol
      8번 줄: cannot find symbol
      7번 줄: cannot find symbol
  (뺀 jar: aspectjweaver-1.9.25.1.jar)

## (6) 진단 — 오타 애스펙트와, 같은 빈의 다른 메서드(cancel)를 고르는 애스펙트가 함께 있으면
  orders.place()   — @Timed 있음
    → "주문 완료" · 찍힌 줄 0
  orders.cancel()  — @Timed 없음
    [other] OrderService.cancel()
    → "취소 완료" · 찍힌 줄 1
    orders 가 프록시인가: true
    ((Advised) orders).getAdvisors():
      ExposeInvocationInterceptor · order=-2147483647
      execution(* com.example.demo.notes.aop.Services.OrderService.cancel(..)) · order=LOWEST
 (비교) 포인트컷이 맞는 TimedAspect 만 있을 때
    ((Advised) orders).getAdvisors():
      ExposeInvocationInterceptor · order=-2147483647
      @annotation(com.example.demo.notes.aop.Timed) · order=LOWEST
```

(5)에서 컴파일한 클래스는 노트 1-1의 `TimedAspect`와 같은 모양의 작은 클래스다(`AopLab.MINI_ASPECT`). 줄 번호는 이 소스의 줄이다.

```java
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;

@Aspect
class TimedAspect {
    @Around("@annotation(Timed)")
    public Object around(ProceedingJoinPoint pjp) throws Throwable {
        return pjp.proceed();
    }
}
```

(6)의 `ExposeInvocationInterceptor`는 AspectJ 애스펙트가 있으면 Spring이 맨 앞에 넣는 도우미이고, order는 `Ordered.HIGHEST_PRECEDENCE + 1`(-2147483647)이다.

### ②-2 DEBUG 로그로 이유 보기

(3-a) · (3-c) · (3-d)와 (6)의 오타는 시작 실패도 WARN도 없이 0줄이었다. DEBUG로 켜고 `rejected`만 골랐다.

```bash
./gradlew -q aopLab -Pscenario=reader \
  -Pargs='--logging.level.org.springframework.aop=debug' \
  | grep rejected
```

```text
DEBUG [AspectJExpressionPointcut] Pointcut parser rejected expression [@annotation(com.example.demo.notes.aop.Timd)]: java.lang.IllegalArgumentException: error Type referred to is not an annotation type: com$example$demo$notes$aop$Timd
DEBUG [AspectJExpressionPointcut] Pointcut parser rejected expression [@annotation(Timed)]: java.lang.IllegalArgumentException: error Type referred to is not an annotation type: Timed
DEBUG [AspectJExpressionPointcut] Pointcut parser rejected expression [@annotation(time)]: java.lang.IllegalArgumentException: error Type referred to is not an annotation type: time
DEBUG [AspectJExpressionPointcut] Pointcut parser rejected expression [@annotation(com.example.demo.notes.aop.Timd)]: java.lang.IllegalArgumentException: error Type referred to is not an annotation type: com$example$demo$notes$aop$Timd
```

로그를 켜지 않은 출력(위 ②)과 줄 수 · 결과는 같았다. 넷째 줄은 (6)의 `TypoAspect`다. (4-a)에는 이 로그도 없다. 자동 프록시 생성기가 없으니 애스펙트를 읽는 일 자체가 일어나지 않았다.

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
+--- org.springframework.boot:spring-boot-starter-aop -> 3.5.15
|    \--- org.aspectj:aspectjweaver:1.9.25.1
```

### ②-4 누가 읽는지 찾기 — grep

노트 2-4의 직접 해 보기. `grep -r`의 순서는 파일 시스템이 디렉터리를 읽는 순서라 실행마다 달라질 수 있어서(이 맥에서도 바뀌었다) `sort`로 정렬했다. 글자 순이라 `:103`이 `:25`보다 앞에 온다.

```bash
grep -rn --include='*.java' 'notes.aop.Timed)' src/aop/java | sort
```

```text
src/aop/java/com/example/demo/notes/aop/Aspects.java:102:        @Around("@annotation(com.example.demo.notes.aop.Timed)")
src/aop/java/com/example/demo/notes/aop/Aspects.java:121:        @Around("@annotation(com.example.demo.notes.aop.Timed) && execution(int *(..))")
src/aop/java/com/example/demo/notes/aop/Aspects.java:127:        @Around("@annotation(com.example.demo.notes.aop.Timed)"
src/aop/java/com/example/demo/notes/aop/Aspects.java:167:        @Around("@annotation(com.example.demo.notes.aop.Timed)")
src/aop/java/com/example/demo/notes/aop/Aspects.java:193:        @Around("@within(com.example.demo.notes.aop.Timed)")
src/aop/java/com/example/demo/notes/aop/Aspects.java:24:        @Around("@annotation(com.example.demo.notes.aop.Timed)")
src/aop/java/com/example/demo/notes/aop/lib/LibAspect.java:16:    @Around("@annotation(com.example.demo.notes.aop.Timed)")
src/aop/java/com/example/demo/notes/aop/reader/NoComponentAspect.java:11:    @Around("@annotation(com.example.demo.notes.aop.Timed)")
```

```bash
grep -rn --include='*.java' -E '"@(annotation|within)\(' src/aop/java | sort
```

```text
src/aop/java/com/example/demo/notes/aop/AopLab.java:305:                    @Around("@annotation(Timed)")
src/aop/java/com/example/demo/notes/aop/Aspects.java:102:        @Around("@annotation(com.example.demo.notes.aop.Timed)")
src/aop/java/com/example/demo/notes/aop/Aspects.java:121:        @Around("@annotation(com.example.demo.notes.aop.Timed) && execution(int *(..))")
src/aop/java/com/example/demo/notes/aop/Aspects.java:127:        @Around("@annotation(com.example.demo.notes.aop.Timed)"
src/aop/java/com/example/demo/notes/aop/Aspects.java:140:        @Around("@annotation(com.example.demo.notes.aop.TimedNoRet)")
src/aop/java/com/example/demo/notes/aop/Aspects.java:155:        @Around("@annotation(t)")
src/aop/java/com/example/demo/notes/aop/Aspects.java:167:        @Around("@annotation(com.example.demo.notes.aop.Timed)")
src/aop/java/com/example/demo/notes/aop/Aspects.java:193:        @Around("@within(com.example.demo.notes.aop.Timed)")
src/aop/java/com/example/demo/notes/aop/Aspects.java:205:        @Around("@annotation(com.example.demo.notes.aop.TimedOrder)")
src/aop/java/com/example/demo/notes/aop/Aspects.java:24:        @Around("@annotation(com.example.demo.notes.aop.Timed)")
src/aop/java/com/example/demo/notes/aop/Aspects.java:41:        @Around("@annotation(timed)")
src/aop/java/com/example/demo/notes/aop/Aspects.java:56:        @Around("@annotation(com.example.demo.notes.aop.Timd)")
src/aop/java/com/example/demo/notes/aop/Aspects.java:66:        @Around("@annotation(Timed)")
src/aop/java/com/example/demo/notes/aop/Aspects.java:80:        @Around("@annotation(time)")
src/aop/java/com/example/demo/notes/aop/lib/LibAspect.java:16:    @Around("@annotation(com.example.demo.notes.aop.Timed)")
src/aop/java/com/example/demo/notes/aop/other/ShortNameOtherAspect.java:10: * 2절. ShortNameAspect 와 같은 포인트컷 "@annotation(Timed)" 인데, 애스펙트가 다른 패키지에 있다.
src/aop/java/com/example/demo/notes/aop/other/ShortNameOtherAspect.java:17:    @Around("@annotation(Timed)")
src/aop/java/com/example/demo/notes/aop/reader/NoComponentAspect.java:11:    @Around("@annotation(com.example.demo.notes.aop.Timed)")
```

(`AopLab.java`의 줄은 ② (5)에서 컴파일만 해 보는 문자열이다. `ShortNameOtherAspect.java:10`은 주석이다. `Aspects.java:127`는 줄이 둘로 나뉜 포인트컷의 앞부분이다.)

```bash
grep -rn --include='*.java' 'Timed.class' src/aop/java | sort
```

```text
src/aop/java/com/example/demo/notes/aop/AopLab.java:631:                    ann(m.getAnnotation(Timed.class)),
src/aop/java/com/example/demo/notes/aop/AopLab.java:632:                    ann(AnnotatedElementUtils.findMergedAnnotation(m, Timed.class)));
src/aop/java/com/example/demo/notes/aop/Aspects.java:173:                    + value(sig.getAnnotation(Timed.class)));
src/aop/java/com/example/demo/notes/aop/Aspects.java:175:                    + value(most.getAnnotation(Timed.class)));
src/aop/java/com/example/demo/notes/aop/Aspects.java:177:                    + value(AnnotatedElementUtils.findMergedAnnotation(most, Timed.class)));
src/aop/java/com/example/demo/notes/aop/Aspects.java:76:     *  클래스 파일 Timed.class 를 잘못 집어 다른 오류가 난다 — 이 노트의 관심사가 아니다.)
src/aop/java/com/example/demo/notes/aop/TimedOrder.java:15:    @AliasFor(annotation = Timed.class, attribute = "value")
src/aop/java/com/example/demo/notes/aop/WebApp.java:100:                    + " · hasMethodAnnotation=" + hm.hasMethodAnnotation(Timed.class));
src/aop/java/com/example/demo/notes/aop/WebApp.java:102:                    + AopLab.ann(hm.getBeanType().getAnnotation(Timed.class)));
src/aop/java/com/example/demo/notes/aop/WebApp.java:104:                    + AopLab.ann(AnnotatedElementUtils.findMergedAnnotation(hm.getBeanType(), Timed.class)));
src/aop/java/com/example/demo/notes/aop/WebApp.java:97:                    + AopLab.ann(hm.getMethod().getAnnotation(Timed.class)));
src/aop/java/com/example/demo/notes/aop/WebApp.java:99:                    + AopLab.ann(hm.getMethodAnnotation(Timed.class))
src/aop/java/com/example/demo/notes/aop/other/ShortNameOtherAspect.java:15:    static final Class<?> IMPORTED = Timed.class; // import 가 쓰이게 둔 줄
```

## ③ 호출 경로 — call · advice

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
  꺼낸 calls 빈의 클래스: com.example.demo.notes.aop.Services$CallService$$SpringCGLIB$$1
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

(5) · (6)의 바깥 호출은 같은 패키지의 `AopLab`에서 했다. package-private 메서드를 CGLIB가 덮어쓰려면 프록시 클래스가 원래 클래스와 **같은 클래스 로더 · 같은 패키지**에 있어야 한다. 이 실험은 클래스 로더가 하나라 걸렸다. 개발 도구가 클래스 로더를 나누는 환경(예: devtools 재시작)에서는 다를 수 있다(재지 않았다).

### ③-2 final 메서드의 DEBUG 로그

```bash
./gradlew -q aopLab -Pscenario=call \
  -Pargs='--logging.level.org.springframework.aop=debug' \
  | grep 'Final method'
```

```text
DEBUG [CglibAopProxy] Final method [public final java.lang.String com.example.demo.notes.aop.Services$CallService.fin()] cannot get proxied via CGLIB: Calls to this method will NOT be routed to the target instance and might lead to NPEs against uninitialized fields in the proxy instance.
DEBUG [CglibAopProxy] Final method [public final java.lang.String com.example.demo.notes.aop.Services$CallService.finNoField()] cannot get proxied via CGLIB: Calls to this method will NOT be routed to the target instance and might lead to NPEs against uninitialized fields in the proxy instance.
```

이 두 줄은 `(시작 중) CallService 의 @PostConstruct …` 줄보다 **앞에** 찍혔다. `self` 자리에 넣을 `@Lazy` 지연 프록시를 만들 때 이미 `CallService` 클래스를 검사했기 때문이다. 같은 이유로 꺼낸 `calls`의 클래스 이름 끝이 `$$SpringCGLIB$$1`이다(지연 프록시가 `$$0`). 이름 끝 숫자에 기대는 코드를 짜지 않는다.

Boot 기본과 같은 INFO로 두면 이 줄은 없다. `aop=info`로 돌린 출력은 로그를 켜지 않은 위 ③과 바이트 단위로 같았고, `grep -c 'Final method'`는 `0`이었다.

```bash
./gradlew -q aopLab -Pscenario=call \
  -Pargs='--logging.level.org.springframework.aop=info' \
  | grep -c 'Final method'
```

### ③-3 어드바이스가 업무 호출을 바꿀 때 — advice

노트 3-2. 가짜 트랜잭션 매니저(`Services.FakeTxManager`)는 DB 없이 시작 · 커밋 · 롤백만 찍는다. 트랜잭션 설정은 Boot 자동 설정(`TransactionAutoConfiguration`)이 켠 것이다.

```bash
./gradlew -q aopLab -Pscenario=advice
```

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
    ExposeInvocationInterceptor · order=-2147483647
    TransactionInterceptor · order=LOWEST
  writer.write()  — @Timed @Transactional, 본문은 예외를 던진다
      tx 시작
      write 본문 · 트랜잭션 안인가=true
      tx ROLLBACK
    [swallow] 예외를 삼킴: 저장 실패
    → "null" · 찍힌 줄 1

## (3) 어드바이스가 돌려준 값 · 던진 예외가 메서드 선언과 안 맞을 때
  calc.count()  — int 를 돌려주는 메서드에 어드바이스가 null
    [bad] null 을 돌려줌 Calc.count()
    → AopInvocationException · 찍힌 줄 1
      Null return value from advice does not match primitive return type for: public int Services$Calc.count()
  calc.name()   — throws 없는 메서드에서 어드바이스가 IOException
    [bad] 검사 예외를 던짐 Calc.name()
      잡힌 예외: UndeclaredThrowableException · 원인: java.io.IOException: 애스펙트의 검사 예외
    → UndeclaredThrowableException · 찍힌 줄 1
```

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

(메서드 `a()` 부분만 옮겼다. `--`는 사이를 줄인 자리다.) `RuntimeInvisibleAnnotations`, 곧 "적혀는 있지만 리플렉션에는 안 보이는" 칸이다([기초 12 3-2](../basics/12-annotations.md#3-2-클래스-파일에는-무엇이-남았나)). AspectJ는 찾는 어노테이션이 `RUNTIME`이 아니면 이 칸까지 읽으려고 클래스 파일을 직접 연다(aspectjweaver 1.9.25.1 소스 `Java15AnnotationFinder.getAnnotations`).

### ④-3 DEBUG 로그

```bash
./gradlew -q aopLab -Pscenario=retention \
  -Pargs='--logging.level.org.springframework.aop=debug' \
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
  pay 의 클래스: jdk.proxy2.$Proxy54
    isAopProxy=true · isCglibProxy=false · isJdkDynamicProxy=true
    AopUtils.getTargetClass(pay)  = PayService
    ClassUtils.getUserClass(pay)  = $Proxy54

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
  pay 의 클래스: jdk.proxy2.$Proxy54
    isAopProxy=true · isCglibProxy=false · isJdkDynamicProxy=true
    AopUtils.getTargetClass(pay)  = PayService
    ClassUtils.getUserClass(pay)  = $Proxy54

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

## (4) 구현 클래스가 없는 빈 — 인터페이스만 보고 만든 JDK 프록시(매퍼 모양) · 인터페이스 메서드에만 @Timed
  mapper 의 클래스: jdk.proxy2.$Proxy56 · isAopProxy=true
    AopUtils.getTargetClass(mapper) = jdk.proxy2.$Proxy55
  mapper.find()   — @Timed("매퍼")
    [timed:매퍼] OrderMapper.find()
    [timed] OrderMapper.find()
    → "find 본문" · 찍힌 줄 2
  mapper.other()  — @Timed 없음
    → "other 본문" · 찍힌 줄 0

## (5) 다른 읽는 쪽 — @Transactional · @Cacheable 을 인터페이스 메서드에만 (속성 조회만, 컨텍스트 없음)
  구현 메서드 PayTxService.pay() 의 getAnnotation(Transactional) → null
  AnnotationTransactionAttributeSource.getTransactionAttribute(pay, PayTxService)
    → PROPAGATION_REQUIRED,ISOLATION_DEFAULT
  AnnotationCacheOperationSource.getCacheOperations(pay, PayTxService)
    → [CacheableOperation caches=[pay]]
```

(4)의 `getTargetClass`가 `$Proxy55`인 것은 프록시 뒤의 진짜 객체가 `FactoryBean`이 만든 JDK 프록시이기 때문이다. 그 위에 AOP 프록시(`$Proxy56`)가 한 겹 더 씌워졌다. 번호는 이 JVM이 프록시 클래스를 만든 순서다.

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
      (확인 없이 바꿨다면) ClassCastException — 시험만 하고 넘어감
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
      (확인 없이 바꿨다면) ClassCastException — 시험만 하고 넘어감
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

`/naive/nope`에는 인터셉터가 둘 걸린다. 모든 경로에 거는 `TimedInterceptor`가 먼저 돌아 위의 세 줄을 찍고, `/naive/**`에만 건 `NaiveInterceptor`가 확인 없이 `(HandlerMethod) handler`를 해서 `ClassCastException`을 던졌다. `ERROR` 줄은 Tomcat(`[dispatcherServlet]`)이 남긴 것이다.

## 단서 — 확인한 것과 추론

| 노트의 문장                                                                 | 근거                                                                                                                                                       |
| --------------------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `@Aspect`만으로는 빈이 안 된다 · 스캔 밖이면 `@Component`가 있어도 빈이 아니다 | 실측(② (2) · (2-b) 빈 0개, (2-c) `@Import`로 1개)                                                                                                       |
| 포인트컷 오류는 조용하다(시작 실패 · WARN 없음)                             | 실측(② (3), ②-2) + 소스 `AspectJExpressionPointcut.matches`(Spring 6.2.19, 예외를 잡아 `pointcutParsingFailed` · DEBUG)                                     |
| 다른 버전에서도 같은 `catch`가 있다                                          | 검토 중 5.3.39 · 6.2.5(바이트코드)와 7.1.0(소스)에서 확인. 실행은 6.2.19만                                                                                  |
| 짧은 이름은 같은 패키지면 찾고, 다른 패키지면 `import`가 있어도 못 찾는다   | 실측(② (3-b) · (3-c)). AspectJ가 짧은 이름을 어디서 찾는지의 규칙은 소스까지 따라가지 않았다                                                              |
| 묶을 이름은 같은 이름의 매개변수가 있을 때만 · 그 타입을 본다               | 실측(② (3-d) · ②-2의 `not an annotation type: time`)                                                                                                       |
| Boot가 `@EnableAspectJAutoProxy`를 대신 켠다 · 조건                         | 실측(② (1) 생성기 이름 · (4)) + 소스 `AopAutoConfiguration`(Boot 3.5.15: `spring.aop.auto` · `@ConditionalOnClass(Advice.class)` · `proxyTargetClass=true` 기본) |
| `isAopProxy`는 다른 AOP가 걸린 빈이면 오타여도 `true`                       | 실측(② (6) · (비교)의 어드바이저 목록)                                                                                                                     |
| aspectj가 없으면 컴파일부터 안 된다                                         | 실측(② (5-a) 성공 · (5-b) 실패)                                                                                                                            |
| 레포 앱에 스타터 없이 aspectjweaver가 있다                                  | 실측(②-3 의존성 그래프). 레포 앱을 띄워 애스펙트를 걸어 보지는 않았다                                                                                      |
| MyBatis 스타터는 aspectjweaver를 안 끌어온다 · Boot 4는 `spring-boot-starter-aspectj` | pom 근거(검토 중 mybatis-spring pom의 optional, 로컬 Boot 4.0.5 pom). Boot 4에서 `starter-aop`는 `starter-aspectj`로 이름이 바뀌었다([Spring Boot 4.0 Migration Guide "AOP Starter POM"](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-4.0-Migration-Guide#aop-starter-pom)) |
| `final`은 프록시 객체 자신의 메서드로 가고 필드가 비어 있다                 | 실측(③ (8) NPE 메시지 `this.repo is null` · (9)) + DEBUG 로그(③-2) + 소스 `CglibAopProxy.doValidateClass`(인터페이스 구현 메서드만 WARN)                   |
| INFO에서는 `final` 경고가 없다                                              | 실측(③-2 `aop=info`, `grep -c` 0)                                                                                                                          |
| `@Transactional`을 단 `final`도 필드를 쓰면 NPE일 것이다                    | 추론(같은 CGLIB 프록시 원리). 재지 않았다                                                                                                                 |
| 캐시 3절과 겹치는 줄의 판정이 같다                                          | 이 노트 ③과 [캐시 3-1](../cache/concept.md#3-1-실험)의 표를 줄마다 맞대 봤다(자기 호출 · `private` 안 걸림, `protected` · package-private 걸림, `final` NPE) |
| `@Lazy`를 지우면 앱이 안 뜬다                                               | 실측(`@Lazy` 한 줄을 지우고 `call`을 돌려 `BeanCurrentlyInCreationException`, 되돌림)                                                                     |
| 예외를 삼키는 애스펙트 + `@Transactional`은 커밋, `@Order(HIGHEST)`면 롤백  | 실측(③-3 (1) · (2), 가짜 매니저). order가 같을 때 누가 바깥인지는 이 구성에서 본 것이고 일반 규칙이 아니다                                                 |
| 어드바이스의 `null` → `AopInvocationException` · 검사 예외 → `UndeclaredThrowableException` | 실측(③-3 (3))                                                                                                                                  |
| `@Retention` 없는 어노테이션도 이름 매칭으로 고른다 · AspectJ가 클래스 파일을 연다 | 실측(④ (2)) + aspectjweaver 1.9.25.1 소스 `Java15AnnotationFinder.getAnnotations` + javap(④-2)                                                      |
| 묶기는 `RUNTIME`이 아니면 안 된다                                           | 실측(④ (3)) + DEBUG 로그(④-3)                                                                                                                              |
| 내 스테레오타입은 `RUNTIME`이 아니면 빈이 안 된다                           | 실측(④ (4)) + 소스 `MergedAnnotationReadingVisitor.get`(spring-core 6.2.19, 클래스 파일을 읽다 보이지 않는 어노테이션이면 `if (!visible) return null`)      |
| helpful NPE 메시지 · `jdk.proxyN` 패키지                                    | JDK 문서 근거: 메시지는 JDK 14에 들어와 15부터 기본, `jdk.proxyN`은 JDK 16부터. 이 노트는 21만 돌렸다                                                      |
| 구현 클래스가 있는 빈에서 `@annotation`은 인터페이스 메서드를 못 본다(CGLIB · JDK) | 실측(⑤ (1) · (2) `pay.pay()` 0줄)                                                                                                                    |
| 인터페이스만 있는 빈(매퍼 모양)에서는 걸린다                                | 실측(⑤ (4) 이름 · 묶기 둘 다 1줄). 실제 mybatis-spring · Spring Data는 띄우지 않았다                                                                       |
| `@Transactional` · `@Cacheable`은 인터페이스 메서드까지 찾는다              | 실측(⑤ (5) 속성 조회). 실제 트랜잭션 · 캐시는 돌리지 않았다                                                                                                |
| JDK 프록시에서 `signature.getMethod()`는 인터페이스 메서드                  | 실측(⑤ (2) `PayApi.charge()`)                                                                                                                              |
| 묶으면 JDK 프록시에서도 값이 온다                                           | 실측(⑤ (3) `[timed:구현]`)                                                                                                                                 |
| CGLIB 프록시 `getClass()`에서는 `@Inherited`만 보인다 · JDK는 둘 다 안 보인다 | 실측(⑤ (1) · (2)의 꼬리표 줄)                                                                                                                             |
| `ClassUtils.getUserClass`는 JDK 프록시를 못 푼다                            | 실측(⑤ (2) `$Proxy54`)                                                                                                                                     |
| `$Proxy` 번호는 만든 순서로 매긴다                                          | JDK `Proxy` 구현의 일반 규칙으로 쓴 말이다. 이 실험에서는 세 번 모두 같았고, 실험 코드와 의존성을 바꾸자 `$Proxy52`에서 `$Proxy54`로 바뀌었다                          |
| `findAnnotation`은 메타 어노테이션의 선언값, `findMergedAnnotation`은 붙인 곳 값까지 | 실측(⑥ (1) `path=[]` 대 `path=[/orders]`)                                                                                                            |
| `@AliasFor`가 없으면 값이 안 넘어간다                                       | 실측(⑥ (2) `refund()` → `@Timed("")`)                                                                                                                      |
| `@annotation`은 메타로 붙은 것을 못 고른다 · AspectJ 메타 문법은 고른다     | 실측(⑥ (3))                                                                                                                                                |
| `getMethodAnnotation`이 합성 · 인터페이스 메서드까지 찾는다 · 클래스는 못 찾는다 | 실측(⑦ `/b` · `/spec` · `/admin/x`)                                                                                                                    |
| `getBeanType()`은 CGLIB 컨트롤러여도 원래 클래스                            | 소스 `HandlerMethod`(spring-web 6.2.19, 생성자에서 `ClassUtils.getUserClass`). 이 실험의 컨트롤러는 프록시가 아니라 실행으로는 확인하지 않았다              |
| 없는 주소는 `ResourceHttpRequestHandler`, 이어서 `/error`로 `preHandle` 한 번 더 | 실측(⑦ `/nope`, Boot 기본 정적 리소스 매핑)                                                                                                             |
| 확인 없이 바꾸면 404가 500이 된다                                           | 실측(⑦ `/naive/nope` → 500 · Tomcat ERROR 한 줄)                                                                                                           |
| `@WebMvcTest`는 애스펙트를 안 올린다 · Mockito 단위 테스트엔 프록시가 없다  | Spring · Boot 문서 근거. 실행하지 않았다                                                                                                                   |
| Micrometer에도 `@Timed` · `TimedAspect`가 있다                              | 라이브러리 이름 근거. 이 소스 세트에는 Micrometer가 없어 실행하지 않았다                                                                                   |
