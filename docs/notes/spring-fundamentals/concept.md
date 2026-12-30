# Spring Boot 개념 정리

이 프로젝트(`com.example.demo`)의 실제 코드를 예제로 삼아 정리한 문서다.
따라 하며 확인하는 절차는 [runbook.md](runbook.md), 그림으로 보려면 [visual.html](visual.html)을 브라우저로 열면 된다.

예제는 이 프로젝트의 두 패키지다. `coffee`는 커피를 JPA로 저장한다. 엔티티 `Coffee`, 인터페이스 `CoffeeRepository`, 시작할 때 커피 세 잔을 넣는 `DataLoader`, `/api/coffees`를 받는 `RestApiDemoController`(`Coffee.java` 안에 같이 있다), `/greeting`을 받는 `GreetingController`가 있다. `product`는 상품을 DB 없이 `HashMap`에 담는다. `ProductController` → `ProductService` → `ProductRepository`이고, 값 객체 `Product`를 쓴다. 1 ~ 5절(IoC · 부팅 · 생명주기 · 초기화 훅 · 요청 흐름)은 주로 `coffee`로, 6절 스테레오타입 · 7절 싱글톤 상태 · 9절 진단은 주로 `product`로 본다. 로그를 찍는 실습용 빈(`LifecycleDemoBean` · `StartupOrderRunner` 등)은 `notes/lifecycle` 패키지에 따로 있다.

> **먼저 읽으면 좋은 것** — 이 노트는 아래 기초를 안다고 치고 진행한다. 낯선 단어가 나오면 건너가 보자.
>
> - [07. 웹 3절 요청이 서블릿에 닿기까지](../basics/07-web.md#3-요청이-서블릿에-닿기까지) — Tomcat → 필터 → 서블릿. [5절 요청 처리 흐름](#5-요청-처리-흐름--dispatcherservlet)의 `DispatcherServlet`이 그 위에 선다 (**가장 중요**)
> - [03. JVM 4절 JVM 메모리 구조](../basics/03-jvm.md#4-jvm-메모리-구조--힙--스택--그-밖) — 힙과 스택. 빈 객체가 어디에 사는가
> - [06. 동시성 9절 스레드 안전하게 짜는 습관](../basics/06-concurrency.md#9-스레드-안전하게-짜는-습관) — 싱글톤 빈 하나를 여러 요청 스레드가 같이 쓴다. [7절 스코프](#7-스코프)에서 다시 만난다
> - 용어가 막히면 [용어집](../basics/glossary.md)

처음이라면 [0절](#0-먼저-찍어-보기)의 질문에 답을 먼저 적고, 본문을 읽으며 [runbook](runbook.md)을 돌린 뒤, [10절 할 수 있다](#10-할-수-있다--pr에서-물어볼-것)와 [11절 핵심 정리](#11-핵심-정리-복습용)로 끝낸다.

## 목차

0. [먼저 찍어 보기](#0-먼저-찍어-보기)
1. [IoC와 DI — 왜 내가 `new` 하지 않는가](#1-ioc와-di--왜-내가-new-하지-않는가)
2. [애플리케이션 부팅 순서](#2-애플리케이션-부팅-순서)
3. [Bean 생명주기 전 단계](#3-bean-생명주기-전-단계)
4. [초기화 훅 3종 비교](#4-초기화-훅-3종-비교)
5. [요청 처리 흐름 — DispatcherServlet](#5-요청-처리-흐름--dispatcherservlet)
6. [어노테이션 지도 — 무엇 + 무엇 = 무엇](#6-어노테이션-지도--무엇--무엇--무엇)
7. [스코프](#7-스코프)
8. [주입 방식 3종 비교](#8-주입-방식-3종-비교)
9. [이 프로젝트 코드 진단](#9-이-프로젝트-코드-진단)
10. [할 수 있다 · PR에서 물어볼 것](#10-할-수-있다--pr에서-물어볼-것)
11. [핵심 정리 (복습용)](#11-핵심-정리-복습용)

---

## 0. 먼저 찍어 보기

읽기 전에 아래 아홉 질문에 답을 적는다. 맞혀야 하는 게 아니라, 틀린 곳이 이 노트에서 가장 오래 남는 곳이다. 답은 괄호 속 절과 runbook 실습에서 하나씩 나오고, [11절 핵심 정리](#11-핵심-정리-복습용)에서 한 번에 맞춰 본다.

예제는 이 프로젝트의 코드다. `DataLoader`는 생성자로 `CoffeeRepository`를 받아 `final` 필드에 두고, `@PostConstruct` 메서드에서 커피 세 잔을 저장한다. 7번의 `ProductService` · `ProductRepository`는 `product` 패키지의 서비스와 저장소다(`ProductRepository`는 상품을 `HashMap`에 담는다).

1. `DataLoader` 생성자의 인자를 지우면 어디서 실패할까? 필드에 `final`을 둔 채라면, `final`까지 뗐다면? 컴파일 · 기동 · 첫 요청 중에서 고른다. ([1절](#1-ioc와-di--왜-내가-new-하지-않는가) · runbook 실습 1)
2. `com.example.demo` 밖의 패키지(예: `com.other.something`)에 둔 클래스에 `@Component`를 붙이면 빈이 될까? ([2절](#2-애플리케이션-부팅-순서))
3. 생성자로 의존성을 받는 빈이 있다. 생성자 **안에서** 그 의존성을 찍으면 값이 있을까, `null`일까? 필드 주입이었다면? ([3절](#3-bean-생명주기-전-단계) · runbook 실습 2)
4. `@PostConstruct` 메서드 안에서 같은 클래스의 `@Transactional` 메서드를 부르면 트랜잭션이 걸릴까? ([3절](#이-왜-중요한가--프록시))
5. `ApplicationReadyEvent` 리스너에서 예외가 났다. 이미 `Started DemoApplication` 로그가 찍힌 뒤라면 앱은 계속 돌까? ([4절](#applicationreadyevent에서-예외가-나면))
6. `@RestController`의 메서드가 `Iterable<Coffee>`를 돌려주면 누가 JSON으로 바꿀까? `@Controller`만 붙이고 `String`을 돌려주면 그 문자열은 어떻게 될까? ([5절](#5-요청-처리-흐름--dispatcherservlet) · [6절](#6-어노테이션-지도--무엇--무엇--무엇))
7. `@Service`를 붙인 `ProductService`와 `@Repository`를 붙인 `ProductRepository`는 컨테이너 안에서 똑같은 모습일까? `/actuator/beans`의 `type`이 같을까? ([6절](#스테레오타입-4형제--실제-차이) · runbook 실습 4)
8. prototype 스코프 빈을 싱글톤 컨트롤러에 `@Autowired`로 주입했다. 요청마다 새 객체를 받을까? ([7절](#prototype의-문제))
9. A와 B가 서로를 생성자로 받는다(순환 참조). 기동될까? `spring.main.allow-circular-references=true`를 켜면? 둘 다 필드 주입이었다면? ([8절](#순환-참조) · runbook 실습 9)

---

## 1. IoC와 DI — 왜 내가 `new` 하지 않는가

### 출발점이 된 코드

```java
// src/main/java/com/example/demo/coffee/DataLoader.java · 클래스 · 일부
@Component
public class DataLoader {
    private final CoffeeRepository coffeeRepository;

    public DataLoader(CoffeeRepository coffeeRepository) {   // ← 이 인자
        this.coffeeRepository = coffeeRepository;
    }

    @PostConstruct
    public void loadData() {
        coffeeRepository.saveAll(List.of(new Coffee("Espresso"), ...));
    }
}
```

### 생성자 인자를 없애면 왜 에러가 나는가

두 가지 서로 다른 실패가 있고, `final` 유무에 따라 갈린다.

**실험 준비** — [runbook 실습 1 생성자 인자를 없애면 무슨 일이 생기는가](runbook.md#실습-1--생성자-인자를-없애면-무슨-일이-생기는가)에서 `DataLoader.java`를 아래처럼 잠깐 고친다. (1)은 `./gradlew compileJava`, (2)는 `./gradlew bootRun`으로 확인하고 원래대로 되돌린다. 아래 출력은 runbook에 실린 출력의 주요 줄이다.

**(1) `final`을 유지한 채 인자를 없앤 경우 → 컴파일 에러**

```java
// 실습 1-A로 고친 DataLoader.java (레포에 없음) · 필드와 생성자
private final CoffeeRepository coffeeRepository;

public DataLoader() { }   // coffeeRepository에 값을 넣을 방법이 없음
```

```text
error: variable coffeeRepository might not have been initialized
```

`final` 필드는 **생성자가 끝나는 시점까지 반드시 값이 할당돼야 한다**는 Java 언어 규칙이 있다([JLS 21 8.3.1.2절](https://docs.oracle.com/javase/specs/jls/se21/html/jls-8.html#jls-8.3.1.2)). Spring과 무관하게 컴파일러가 먼저 막는다.

**(2) `final`을 떼고 인자를 없앤 경우 → 런타임 NPE(`NullPointerException`)**

```java
// 실습 1-B로 고친 DataLoader.java (레포에 없음) · 필드와 생성자
private CoffeeRepository coffeeRepository;   // final 제거

public DataLoader() { }                       // 컴파일은 통과
```

기동은 되지만 `@PostConstruct`가 붙은 `loadData()`에서 터진다.

```text
java.lang.NullPointerException:
  Cannot invoke "CoffeeRepository.saveAll(Iterable)"
  because "this.coffeeRepository" is null
```

### 그러면 직접 `new` 하면 되지 않나

```java
// 설명용 예시 (레포에 없음) — 실제 코드는 DataLoader.java · 생성자
this.coffeeRepository = new CoffeeRepository();   // 불가능
```

`CoffeeRepository`는 **인터페이스**다.

```java
// src/main/java/com/example/demo/coffee/CoffeeRepository.java · 전체
public interface CoffeeRepository extends CrudRepository<Coffee, String> {
}
```

메서드 본문이 한 줄도 없는데 `findAll()`, `saveAll()`이 동작한다. Spring Data JPA가 **런타임에 구현체를 생성해서** 컨테이너에 등록해두기 때문이다(인터페이스를 구현하는 프록시를 만든다 — [Spring Data Commons 3.5 `RepositoryFactorySupport` 문서](https://docs.spring.io/spring-data/commons/reference/3.5/api/java/org/springframework/data/repository/core/support/RepositoryFactorySupport.html)). 내가 `new`로 만들 수 있는 클래스가 애초에 존재하지 않는다.

> 실제 주입된 객체의 타입은 실습으로 확인할 수 있다 → `GET /lifecycle/bean-info`

### 이것이 IoC(제어의 역전)

|                       | 일반적인 코드    | Spring              |
| --------------------- | ---------------- | ------------------- |
| 객체를 만드는 주체    | 내가 `new`       | 컨테이너            |
| 의존 객체를 넣는 주체 | 내가 인자로 전달 | 컨테이너가 주입(DI) |
| 생명주기 관리         | 내가 (또는 GC)   | 컨테이너            |

**제어의 역전**은 "객체를 만들고 연결하는 제어권이 나 → 프레임워크로 넘어갔다"는 뜻이고, **의존성 주입(DI)**은 그 제어권을 행사하는 구체적 방법이다([Spring 레퍼런스 "Introduction to the Spring IoC Container and Beans"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/core/beans/introduction.adoc)는 DI를 IoC의 특수한 형태라고 부른다).

그래서 `DataLoader`의 생성자 인자는 **"나는 `CoffeeRepository`가 필요하다"는 컨테이너를 향한 선언**이다. 인자를 지우면 그 선언이 사라지고, 컨테이너는 넣어줄 근거를 잃는다.

---

## 2. 애플리케이션 부팅 순서

```java
// DemoApplication.java · 클래스 전체
@SpringBootApplication
public class DemoApplication {
    public static void main(String[] args) {
        SpringApplication.run(DemoApplication.class, args);
    }
}
```

이 한 줄 뒤에서 벌어지는 일:

| 단계 | 하는 일                            | 이 프로젝트에서                                                                                                                |
| ---- | ---------------------------------- | ------------------------------------------------------------------------------------------------------------------------------ |
| 1    | **애플리케이션 타입 판단**         | classpath에 `spring-boot-starter-web`이 있음 → 서블릿 웹 애플리케이션으로 결정                                                 |
| 2    | **`Environment` 준비**             | `application.properties` 로드 → `greeting-name=amita`, CLI 인자, 환경변수를 우선순위대로 병합                                  |
| 3    | **`ApplicationContext` 생성**      | `AnnotationConfigServletWebServerApplicationContext`                                                                           |
| 4    | **컴포넌트 스캔**                  | `@ComponentScan`이 `com.example.demo` **하위 전체**를 뒤져 `@Component` 계열을 찾음                                            |
| 5    | **BeanDefinition 등록**            | 아직 **객체 생성 전**. "이런 빈을 만들 것"이라는 설계도만 등록                                                                 |
| 6    | **자동 설정 적용**                 | `@EnableAutoConfiguration`이 classpath를 보고 DataSource, JPA, DispatcherServlet, Jackson(JSON 변환 라이브러리) 등을 자동 등록 |
| 7    | **`refresh()` — 싱글톤 미리 생성** | 여기서 실제로 객체가 만들어지고 주입된다. **3장 Bean 생명주기 전 단계가 이 안에서 일어난다**                                   |
| 8    | **내장 Tomcat 기동**               | 8080 포트 리스닝 시작                                                                                                          |
| 9    | **Runner 실행**                    | `ApplicationRunner` / `CommandLineRunner` 호출                                                                                 |
| 10   | **`ApplicationReadyEvent` 발행**   | 완전히 준비됨                                                                                                                  |

1 · 3단계는 Boot 문서 ["Web Environment"](https://docs.spring.io/spring-boot/3.5/reference/features/spring-application.html#features.spring-application.web-environment)(Spring MVC가 있으면 `AnnotationConfigServletWebServerApplicationContext`), 2단계 우선순위는 ["Externalized Configuration"](https://docs.spring.io/spring-boot/3.5/reference/features/external-config.html#features.external-config.order), 9 · 10단계 순서는 ["Application Events and Listeners"](https://docs.spring.io/spring-boot/3.5/reference/features/spring-application.html#features.spring-application.application-events-and-listeners)(`ApplicationReadyEvent`는 러너를 부른 뒤)에 있다.

표는 단계를 펼쳐 놓은 것이고, 4 ~ 8단계는 실제로 모두 `refresh()` 한 번 안에서 일어난다. [Spring 6.2.19 `AbstractApplicationContext.refresh()`](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-context/src/main/java/org/springframework/context/support/AbstractApplicationContext.java#L588-L631)는 먼저 설정 클래스를 처리해 빈 정의를 등록하고(스캔 · 자동 설정이 여기서 읽힌다 — [`ConfigurationClassPostProcessor`](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-context/src/main/java/org/springframework/context/annotation/ConfigurationClassPostProcessor.java#L111-L122)), 그다음 싱글톤을 만들고(`finishBeanFactoryInitialization`), 마지막 `finishRefresh()`에서 내장 Tomcat을 시작한다(Boot 3.5.15 [`ServletWebServerApplicationContext`](https://github.com/spring-projects/spring-boot/blob/v3.5.15/spring-boot-project/spring-boot/src/main/java/org/springframework/boot/web/servlet/context/ServletWebServerApplicationContext.java#L163-L198)가 `onRefresh()`에서 서버를 만들고, 시작은 `SmartLifecycle`에 맡긴다).

이 단계들이 실제로 몇 초씩 걸리는지는 [배포 생명주기 노트 7절 시작은 어디서 어디까지](../deploy/concept.md#7-시작은-어디서-어디까지--5초의-내역)에서 쟀다. 이 앱은 ready까지 약 5초이고, 그중 `refresh()`(4 ~ 8단계)가 4.4초다(4회 기록).

### 컴포넌트 스캔 범위가 중요한 이유

`@SpringBootApplication`이 붙은 `DemoApplication`은 `com.example.demo` 패키지에 있다.
스캔 범위는 **이 클래스가 위치한 패키지와 그 하위 전체**다([Boot 3.5 문서 "Using the @SpringBootApplication Annotation"](https://docs.spring.io/spring-boot/3.5/reference/using/using-the-springbootapplication-annotation.html): 애플리케이션이 있는 패키지에서 `@Component`를 스캔).

```text
com.example.demo          ← DemoApplication (스캔 시작점)
├── coffee                ← 스캔됨
├── product               ← 스캔됨
└── notes
    ├── lifecycle         ← 스캔됨 (이 노트의 실습 코드)
    └── jpa, tx, ...      ← 다른 노트의 코드도 전부 스캔됨
```

다른 노트용 패키지까지 스캔되기 때문에, 기본 실행에서도 `notes.jpa`·`notes.tx`의 리포지토리가 빈으로 올라온다(런북 [실습 4 Actuator로 컨테이너 내부 열람](runbook.md#실습-4--actuator로-컨테이너-내부-열람)에서 22개 중 7개).

만약 `com.other.something`에 `@Component`를 두면 **아무리 어노테이션이 맞아도 등록되지 않는다.** 빈을 못 찾는다는 에러의 가장 흔한 원인이다.

---

## 3. Bean 생명주기 전 단계

부팅 7단계(`refresh()`) 안에서 **빈 하나하나마다** 아래 순서가 반복된다. 전체 순서는 [Spring 6.2 `BeanFactory` javadoc](https://docs.spring.io/spring-framework/docs/6.2.x/javadoc-api/org/springframework/beans/factory/BeanFactory.html)의 초기화 메서드 목록, ⑤ → ⑥ → ⑦과 ⑨ → ⑩은 [Spring 레퍼런스 "Customizing the Nature of a Bean"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/core/beans/factory-nature.adoc)의 "Combining Lifecycle Mechanisms"에 있다.

```text
① 인스턴스화             생성자 호출
② 의존성 주입            필드/세터 주입은 여기서 채워짐
③ Aware 콜백             BeanNameAware, ApplicationContextAware ...
④ BeanPostProcessor.before
⑤ @PostConstruct
⑥ InitializingBean.afterPropertiesSet()
⑦ @Bean(initMethod = "...")
⑧ BeanPostProcessor.after   ← AOP 프록시가 여기서 씌워진다
─────────── 사용 가능 ───────────
⑨ @PreDestroy
⑩ DisposableBean.destroy() / @Bean(destroyMethod = "...")
```

### 각 단계 상세

| 단계                   | 시점               | 개입 방법                          | 주의                                               |
| ---------------------- | ------------------ | ---------------------------------- | -------------------------------------------------- |
| ① 인스턴스화           | 객체 생성          | **생성자 주입은 여기서 이미 완료** | 필드/세터 주입 값은 아직 `null`                    |
| ② 의존성 주입          | 필드·세터 채우기   | `@Autowired` 필드/세터             | 순환 참조는 허용 설정을 켰을 때만 여기서 해소됨    |
| ③ Aware                | 컨테이너 정보 전달 | `BeanNameAware` 등                 | 프레임워크에 결합되므로 앱 코드에선 잘 안 씀       |
| ④/⑧ BeanPostProcessor  | 모든 빈 전후 가공  | `BeanPostProcessor` 구현           | **`@Transactional`, `@Async` 프록시가 ⑧에서 생성** |
| ⑤ `@PostConstruct`     | 주입 완료 직후     | 표준(`jakarta.annotation`)         | **가장 권장.** 이 빈 자신의 초기화용               |
| ⑥ `afterPropertiesSet` | ⑤ 다음             | `InitializingBean` 구현            | Spring 인터페이스에 결합됨                         |
| ⑦ `initMethod`         | ⑥ 다음             | `@Bean(initMethod=...)`            | **소스를 수정할 수 없는 외부 라이브러리용**        |
| ⑨ `@PreDestroy`        | 종료 시작          | 표준                               | prototype 스코프는 **호출되지 않음**               |

⑤를 권장하고 ⑥은 코드를 Spring에 묶는다는 말은 위 "Customizing the Nature of a Bean"의 Lifecycle Callbacks 절에 있다. ⑨가 prototype에서 불리지 않는 근거는 [7절 스코프](#7-스코프)에 단다.

### ⑧이 왜 중요한가 — 프록시

프록시는 진짜 객체 앞에 서서 호출을 가로채는 대리 객체다. `@Transactional` · `@Async`는 프록시가 메서드 호출 앞뒤에 공통 기능을 끼워 넣는 방식(AOP, 관점 지향 프로그래밍)으로 동작한다.
`@PostConstruct`(⑤)는 **프록시가 씌워지기 전(⑧ 이전)**에 실행된다.
그래서 `@PostConstruct` 안에서 자기 자신의 `@Transactional` 메서드를 호출해도 **트랜잭션이 걸리지 않는다.** [Spring 레퍼런스 "Using `@Transactional`"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/data-access/transaction/declarative/annotations.adoc)도 초기화 코드(`@PostConstruct`)에서는 이 기능에 기대지 말라고 적는다.

```java
// 설명용 예시 (레포에 없음)
@Component
public class Foo {
    @PostConstruct
    public void init() {
        doWork();   // ⚠️ @Transactional 이 동작하지 않음 — 아직 프록시가 없다
    }

    @Transactional
    public void doWork() { ... }
}
```

같은 이유로 **같은 클래스 내부에서 `this.someTransactionalMethod()`를 호출하면 트랜잭션이 안 걸린다**(자기호출 문제). 프록시를 거치지 않고 원본 객체 메서드를 직접 부르기 때문이다(같은 문서: 프록시 모드에서는 프록시로 들어오는 바깥 호출만 가로챈다).

> 실습으로 확인 → [runbook 실습 2 Bean 생명주기 순서를 로그로 본다](runbook.md#실습-2--bean-생명주기-순서를-로그로-본다)
>
> 직접 만든 어노테이션으로 같은 일을 재 보려면 → 실무 노트 [내 어노테이션이 안 먹을 때 3절 호출이 프록시를 거치나](../annotation-aop/concept.md#3-호출이-프록시를-거치나--this--new--private--final--static). `this.` · `new` · `private` · `final` · `static` · `@PostConstruct`에서 애스펙트가 몇 줄 찍히는지 센다. `final`은 필드를 쓰면 NPE다

---

## 4. 초기화 훅 3종 비교

|                | `@PostConstruct`          | `ApplicationRunner`                | `@EventListener(ApplicationReadyEvent)` |
| -------------- | ------------------------- | ---------------------------------- | --------------------------------------- |
| 실행 시점      | 그 빈 하나가 준비된 직후  | **모든 빈 + 웹 서버 기동 완료 후** | 러너까지 전부 끝난 뒤                   |
| 다른 빈 상태   | 아직 준비 안 됐을 수 있음 | 전부 준비됨                        | 전부 준비됨                             |
| 프록시(AOP)    | ❌ 아직 없음              | ✅ 있음                            | ✅ 있음                                 |
| 실행 인자 접근 | ❌                        | ✅ `ApplicationArguments`          | ❌                                      |
| 예외 발생 시   | 기동 실패                 | 기동 실패                          | **기동 실패** (`Started` 로그 뒤라도)   |
| 용도           | **이 빈 자신의 초기화**   | **애플리케이션 차원의 시작 작업**  | 알림, 워밍업 등 부수 작업               |

### `ApplicationReadyEvent`에서 예외가 나면

"이미 다 떴으니 리스너가 실패해도 앱은 계속 돈다"고 생각하기 쉽지만, 실제로는 **기동 실패**로 처리된다. `ApplicationReadyEvent`를 받는 리스너에서 일부러 예외를 던지는 빈을 `notes/lifecycle` 패키지에 잠깐 넣고(확인 후 삭제) 띄워 보면 이렇게 된다.

```java
// 설명용 예시 (레포에 없음) — 확인할 때만 notes/lifecycle에 넣은 빈
@Component
class ReadyFailProbe {
    @EventListener(ApplicationReadyEvent.class)
    void onReady() {
        throw new IllegalStateException("ready 리스너에서 일부러 던짐");
    }
}
```

**실제 출력 (앞부분 시각 등은 줄임)** — `[STARTUP]` 줄은 `StartupOrderRunner`가 훅마다 (A) `@PostConstruct` · (B) 러너 · (C) ready 리스너 표시를 붙여 찍고, `[LIFECYCLE]` 줄은 `LifecycleDemoBean`이 자기 콜백에 1 ~ 6 번호를 붙여 찍는다(아래 `5.`는 `@PreDestroy`). 둘 다 `notes/lifecycle`의 실습용 빈이다.

```text
... Started DemoApplication in 5.284 seconds (process running for 5.769)
[STARTUP] (B) ApplicationRunner — 웹 서버 기동 완료. ...
... ERROR ... o.s.boot.SpringApplication : Application run failed

java.lang.IllegalStateException: ready 리스너에서 일부러 던짐
... Commencing graceful shutdown. Waiting for active requests to complete
[LIFECYCLE] LifecycleDemoBean 5. @PreDestroy — 컨테이너 종료 시작
```

`Started DemoApplication`이 이미 찍혔는데도 Spring Boot는 `Application run failed`를 남기고 컨텍스트를 닫는다. 웹 서버도 내려가고 프로세스는 종료 코드 1로 끝난다. 즉 세 훅 모두 **예외를 그냥 던지면 앱이 죽는다.** 실패해도 앱은 살아 있어야 하는 부수 작업(알림, 워밍업)이라면 리스너 안에서 직접 `try`/`catch`로 잡아 로그만 남겨야 한다. (출력의 `Commencing graceful shutdown`부터가 앱이 내려가는 순서다. 자세한 순서는 [배포 생명주기 노트 2-3절 Spring Boot가 내려가는 순서](../deploy/concept.md#2-3-spring-boot가-내려가는-순서)에 있다.)

### 지금 `DataLoader`는 어떤가

```java
// DataLoader.java · loadData() (saveAll 인자 줄임)
@PostConstruct
public void loadData() {
    coffeeRepository.saveAll(...);
}
```

연습용으로는 문제없이 동작한다. 다만 **초기 데이터 적재는 "이 빈 자신의 초기화"가 아니라 "애플리케이션 차원의 시작 작업"**이므로 성격상 `ApplicationRunner` 쪽이다. [Boot 3.5 문서 "Readiness State"](https://docs.spring.io/spring-boot/3.5/reference/features/spring-application.html#features.spring-application.application-availability.readiness)도 시작 때 돌 작업은 `@PostConstruct` 같은 생명주기 콜백 대신 러너로 하라고 적는다.

`@PostConstruct`를 쓸 때의 실제 위험:

- 아직 프록시가 없어 `@Transactional`이 안 걸린다 (여러 건을 원자적으로 넣어야 한다면 문제)
- 다른 빈이 아직 준비되지 않았을 수 있다
- 여기서 예외가 나면 기동 자체가 실패한다

**권장 형태:**

```java
// 설명용 예시 (레포에 없음) — 지금 코드는 DataLoader.java · loadData()
@Component
public class DataLoader implements ApplicationRunner {
    private final CoffeeRepository coffeeRepository;

    public DataLoader(CoffeeRepository coffeeRepository) {
        this.coffeeRepository = coffeeRepository;
    }

    @Override
    public void run(ApplicationArguments args) {
        coffeeRepository.saveAll(List.of(
                new Coffee("Espresso"),
                new Coffee("Latte"),
                new Coffee("Cappuccino")));
    }
}
```

> 실행 시점 차이는 `StartupOrderRunner`가 콘솔에 직접 찍어준다 → [runbook 실습 3 `@PostConstruct` vs `ApplicationRunner` 실행 시점](runbook.md#실습-3--postconstruct-vs-applicationrunner-실행-시점)

---

## 5. 요청 처리 흐름 — DispatcherServlet

Spring MVC의 **프런트 컨트롤러**로, 모든 HTTP 요청이 여기를 거친다([Spring 레퍼런스 "DispatcherServlet"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/web/webmvc/mvc-servlet.adoc)).

> 아래 흐름도의 ① · ②(Tomcat · 필터)를 Spring 없이 직접 띄워 보는 실험은 [기초 07. 웹](../basics/07-web.md)에 있다. 세션 · `RequestContextHolder`도 거기서 다룬다.
> 흐름도 ② Filter Chain에 Spring Security가 끼면 무엇이 몇 개 도는지, 401 · 403이 어디서 나오는지는 실무 노트 [Spring Security 필터 체인](../security-chain/concept.md)에서 잰다.

### `GET /api/coffees` 하나가 지나가는 길

`/api/coffees`는 `Coffee.java` 안의 `RestApiDemoController`가 받는다. `getCoffees()`는 `coffeeRepository.findAll()`을 그대로 돌려준다. 아래 원문자 ① ~ ⑩은 이 흐름의 단계 번호다(3절 생명주기의 ① ~ ⑩과는 다른 번호다).

```text
브라우저
  │
  ▼
① 내장 Tomcat            소켓 수신, HTTP 파싱 → HttpServletRequest 생성
  ▼
② Filter Chain           서블릿 레벨. 인코딩, CORS, Spring Security가 여기
  ▼
③ DispatcherServlet      모든 요청의 단일 진입점 (프런트 컨트롤러)
  ▼
④ HandlerMapping         "GET /api/coffees 를 누가 처리하지?"
  │                      → RestApiDemoController.getCoffees()
  ▼
⑤ HandlerAdapter         찾은 핸들러를 실제로 호출할 수 있는 형태로 변환
  ▼
⑥ HandlerInterceptor.preHandle    Spring MVC 레벨. 인증, 로깅
  ▼
⑦ ArgumentResolver       @PathVariable, @RequestBody 등을 실제 값으로 변환
  ▼
⑧ ★ 컨트롤러 메서드      RestApiDemoController.getCoffees()
  │                      → coffeeRepository.findAll()
  ▼
⑨ 반환값 처리 — 여기서 갈린다
  │
  ├─ @Controller      → ViewResolver → 템플릿 렌더링 → HTML
  └─ @RestController  → HttpMessageConverter(Jackson) → JSON ← 이 프로젝트
  ▼
⑩ postHandle / afterCompletion
  ▼
브라우저   [{"id":"...","name":"Espresso"}, ...]
```

### Filter와 Interceptor의 차이

|         | Filter (②)               | Interceptor (⑥)                               |
| ------- | ------------------------ | --------------------------------------------- |
| 소속    | 서블릿 표준              | Spring MVC                                    |
| 위치    | DispatcherServlet **밖** | DispatcherServlet **안**                      |
| 아는 것 | Request/Response만       | **어떤 컨트롤러 메서드가 처리할지** 알고 있음 |
| 용도    | 인코딩, CORS, 보안       | 로깅, 공통 모델                               |

보안(인증 · 인가)은 인터셉터가 아니라 필터 쪽에 둔다. [Spring 레퍼런스 "Interception"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/web/webmvc/mvc-servlet/handlermapping-interceptor.adoc)은 인터셉터가 컨트롤러 경로 매칭과 어긋날 수 있어 보안 층으로 알맞지 않다며, Spring Security나 서블릿 필터 체인에 붙는 방식을 권한다.

### 이 프로젝트의 매핑 표

| 요청                   | 처리 클래스·메서드                   | 반환                                  |
| ---------------------- | ------------------------------------ | ------------------------------------- |
| `GET /api/coffees`     | `RestApiDemoController.getCoffees()` | `Iterable<Coffee>` → JSON 배열        |
| `POST /api/coffees`    | `RestApiDemoController.postCoffee()` | `@RequestBody`로 JSON → `Coffee` 객체 |
| `GET /greeting`        | `GreetingController.getGreeting()`   | `String` → 평문                       |
| `GET /products/{id}`   | `ProductController.getProduct()`     | `String`                              |
| `GET /lifecycle/scope` | `LifecycleController.scope()`        | `Map` → JSON                          |

> `/actuator/mappings`로 이 표를 컨테이너에서 직접 뽑아볼 수 있다 → [runbook 실습 5 HandlerMapping이 들고 있는 URL 표](runbook.md#실습-5--handlermapping이-들고-있는-url-표)

---

## 6. 어노테이션 지도 — 무엇 + 무엇 = 무엇

중심 질문이었던 "`@Component`에 뭘 덧붙이면 이게 되는가"에 대한 답.

### 스테레오타입 계층

```text
@Component  ─┬─ @Service        의미만 다름. 기능은 @Component와 동일
             ├─ @Repository     + 예외 변환 (기능 차이 있음)
             ├─ @Controller     + 핸들러 매핑 대상이 됨
             └─ @Configuration  + @Bean 메서드 프록시
```

Java 어노테이션은 **다른 어노테이션 위에 겹쳐 붙일 수 있고(메타 어노테이션)**, Spring은 이를 재귀적으로 인식한다. `@Service` 정의를 열어보면 실제로 이렇게 생겼다([Spring 레퍼런스 "Classpath Scanning and Managed Components"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/core/beans/classpath-scanning.adoc)의 "Using Meta-annotations and Composed Annotations"):

```java
// Spring 소스 Service.java · 일부 (레포에 없음, 다른 어노테이션 생략)
@Component                      // ← 여기
public @interface Service { }
```

그래서 `@Service`가 붙은 클래스는 `@Component`가 붙은 것과 동일하게 스캔·등록된다.

### 조합 공식

| 조합 결과                                                                                                                                                       | 구성                                                               |
| ----------------------------------------------------------------------------------------------------------------------------------------------------------- | ---------------------------------------------------------------- |
| [`@RestController`](https://docs.spring.io/spring-framework/docs/6.2.x/javadoc-api/org/springframework/web/bind/annotation/RestController.html)             | `@Controller` + `@ResponseBody`                                  |
| [`@SpringBootApplication`](https://docs.spring.io/spring-boot/3.5/reference/using/using-the-springbootapplication-annotation.html)                          | `@Configuration` + `@EnableAutoConfiguration` + `@ComponentScan` |
| [`@GetMapping`](https://docs.spring.io/spring-framework/docs/6.2.x/javadoc-api/org/springframework/web/bind/annotation/GetMapping.html)                     | `@RequestMapping(method = GET)`                                  |
| `@PostMapping`                                                                                                                                              | `@RequestMapping(method = POST)`                                 |
| [`@RestControllerAdvice`](https://docs.spring.io/spring-framework/docs/6.2.x/javadoc-api/org/springframework/web/bind/annotation/RestControllerAdvice.html) | `@ControllerAdvice` + `@ResponseBody`                            |
| [`@SpringBootTest`](https://docs.spring.io/spring-boot/3.5/api/java/org/springframework/boot/test/context/SpringBootTest.html)                              | `@BootstrapWith` + `@ExtendWith(SpringExtension)`                |

`@RestController`가 왜 필요한지 풀어보면:

```java
// 설명용 예시 (레포에 없음)
// 이 둘은 완전히 같다
@RestController
class A { }

@Controller
@ResponseBody
class B { }
```

`@ResponseBody`가 없으면 반환한 `String`이 **뷰 이름**으로 해석되어 템플릿을 찾으러 간다([Spring 레퍼런스 "Return Values"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/web/webmvc/mvc-controller/ann-methods/return-types.adoc)의 `String` 줄). `@ResponseBody`가 있으면 `HttpMessageConverter`를 태워 **응답 본문 그 자체**로 쓴다([Spring 레퍼런스 "`@ResponseBody`"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/web/webmvc/mvc-controller/ann-methods/responsebody.adoc)).

### 스테레오타입 4형제 — 실제 차이

여기서부터 예제가 `product` 패키지로 바뀐다. `coffee`에는 `@Service`도, 직접 만든 `@Repository` 클래스도 없어서다(`CoffeeRepository`는 Spring Data가 구현체를 만드는 인터페이스다). `product`는 세 층이 다 있다. `ProductController`(`@RestController`) → `ProductService`(`@Service`) → `ProductRepository`(`@Repository`)이고, `ProductRepository`는 DB 대신 `HashMap<Integer, Product>`에 상품을 담는다. 맵은 빈 채로 시작하고 `POST /products`로 넣은 순서대로 1, 2, … 번호가 붙는다. `Product`는 `name` · `price` · `description` 세 필드짜리 값 객체다.

| 어노테이션    | 실제 기능 차이                                                          | 붙이는 곳           |
| ------------- | ----------------------------------------------------------------------- | ------------------- |
| `@Component`  | 기준                                                                    | 어디에도 안 맞을 때 |
| `@Service`    | **없음** (순수 마커)                                                    | 비즈니스 로직       |
| `@Repository` | **있음** — JPA/Hibernate 예외를 Spring의 `DataAccessException`으로 변환 | 데이터 접근         |
| `@Controller` | **있음** — `HandlerMapping`의 스캔 대상이 됨                            | 웹 요청 처리        |

`ProductRepository`에 `// @Component`가 주석으로 남아 있는데, **둘 중 아무거나 써도 빈 등록은 된다.** 다만 `@Repository`를 써야 예외 변환이 붙고, 코드를 읽는 사람에게 계층이 드러난다. 예외 변환은 [Spring 레퍼런스 "Exception Translation"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/data-access/orm/general.adoc)대로 `@Repository` 빈에 변환기(JPA · Hibernate 쪽 `PersistenceExceptionTranslator`)를 씌우는 방식이고, `@Service`가 아직 기능 없는 표시라는 것은 위 "Classpath Scanning" 문서의 스테레오타입 절에 있다.

### 파라미터 계열 — 값이 어디서 오는가

| 어노테이션        | 값의 출처               | 예                     |
| ----------------- | ----------------------- | ---------------------- |
| `@PathVariable`   | URL 경로                | `/coffees/{id}` → `id` |
| `@RequestParam`   | 쿼리스트링 / 폼         | `?name=latte`          |
| `@RequestBody`    | 요청 본문 (JSON)        | `POST` 바디 → 객체     |
| `@ModelAttribute` | 쿼리+폼을 객체로 바인딩 | 폼 전송                |
| `@RequestHeader`  | HTTP 헤더               | `Authorization`        |

`Coffee`가 `@JsonCreator` / `@JsonProperty`를 쓰는 이유가 여기 있다. `@RequestBody`로 JSON을 받을 때 Jackson이 어느 생성자로 객체를 만들지 알려주는 것이다. (`Coffee`엔 생성자가 3개라 지정이 필요하다.)

### 설정 계열

| 어노테이션                          | 용도                                                      |
| ----------------------------------- | --------------------------------------------------------- |
| `@Value("${key:기본값}")`           | 프로퍼티 값 하나 주입                                     |
| `@ConfigurationProperties(prefix=)` | 여러 값을 객체로 묶어 주입 (타입 안전, 값이 많을 때 권장) |
| `@Profile("dev")`                   | 특정 프로파일에서만 빈 등록                               |
| `@ConditionalOnMissingBean` 등      | 조건부 등록. **자동 설정의 주요 도구**                    |

```java
// GreetingController.java · name 필드
@Value("${greeting-name: Mirage}")
private String name;
```

`greeting-name`이 없으면 `Mirage`, `application.properties`에 있으면 `amita`. 우선순위는 **CLI 인자 > 환경변수 > `application.properties` > 코드의 기본값**([Boot 3.5 문서 "Externalized Configuration"](https://docs.spring.io/spring-boot/3.5/reference/features/external-config.html#features.external-config.order)의 순서 목록, 뒤에 적힌 것이 앞의 값을 덮는다).

값이 여럿이면 `@ConfigurationProperties`를 권하는 이유는 같은 문서의 ["Type-safe Configuration Properties"](https://docs.spring.io/spring-boot/3.5/reference/features/external-config.html#features.external-config.typesafe-configuration-properties)(`@Value`는 값이 많거나 계층이 있으면 번거롭다), 자동 설정이 `@ConditionalOnMissingBean`으로 내 빈에 자리를 내주는 것은 ["Creating Your Own Auto-configuration"](https://docs.spring.io/spring-boot/3.5/reference/features/developing-auto-configuration.html#features.developing-auto-configuration.condition-annotations)에 있다.

### 주입 제어

| 어노테이션           | 용도                                                       |
| -------------------- | ---------------------------------------------------------- |
| `@Autowired`         | 주입 지시. **생성자가 하나뿐이면 생략 가능** (Spring 4.3+) |
| `@Qualifier("name")` | 같은 타입 빈이 여럿일 때 이름으로 지정                     |
| `@Primary`           | 같은 타입 빈이 여럿일 때 기본으로 선택될 것                |
| `@Lazy`              | 실제로 쓰일 때까지 생성 미룸. 순환 참조 회피에도 사용      |
| `@Bean`              | 메서드 반환값을 빈으로 등록 (외부 라이브러리용)            |

생성자가 하나면 `@Autowired`를 생략해도 되는 것은 [Spring 레퍼런스 "Using `@Autowired`"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/core/beans/annotation-config/autowired.adoc)에 "As of Spring Framework 4.3"으로 적혀 있다.

### 생명주기·기타

| 어노테이션                       | 용도                                                      |
| -------------------------------- | --------------------------------------------------------- |
| `@PostConstruct` / `@PreDestroy` | 초기화 / 소멸 훅                                          |
| `@Scope`                         | 빈 스코프 지정                                            |
| `@Transactional`                 | 트랜잭션 경계. **프록시 기반이라 자기호출 시 동작 안 함** |
| `@Entity` / `@Id`                | JPA 매핑 (`jakarta.persistence`, Spring 것이 아님)        |
| `@ExceptionHandler`              | 예외를 응답으로 변환                                      |

---

## 7. 스코프

| 스코프             | 인스턴스 개수      | `@PreDestroy`     | 용도               |
| ------------------ | ------------------ | ----------------- | ------------------ |
| `singleton` (기본) | 컨테이너당 1개     | ✅                | 거의 모든 경우     |
| `prototype`        | 요청할 때마다 새로 | ❌ **호출 안 됨** | 상태를 가지는 객체 |
| `request`          | HTTP 요청당 1개    | ✅                | 요청 범위 데이터   |
| `session`          | HTTP 세션당 1개    | ✅                | 로그인 정보 등     |

스코프 정의와 "prototype은 소멸 콜백이 불리지 않는다"는 [Spring 레퍼런스 "Bean Scopes"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/core/beans/factory-scopes.adoc)에 있다.

### 싱글톤에 상태를 두면 안 되는 이유

6절 스테레오타입 4형제에서 본 `product` 패키지의 `ProductRepository`를 보자.

```java
// ProductRepository.java · 클래스 · 일부 (필드만)
@Repository
public class ProductRepository {
    private Map<Integer, Product> db = new HashMap<>();
    private int idCounter = 1;      // ← 공유 상태
    ...
}
```

이 빈은 싱글톤이므로 `db`와 `idCounter`를 **모든 요청이 공유**한다.
동시에 두 요청이 `saveProduct()`를 호출하면 `idCounter++`가 겹쳐 데이터가 덮어써질 수 있다 (`HashMap`도 스레드 안전하지 않다 — [JDK 21 `HashMap` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/HashMap.html): "not synchronized").

연습용 인메모리 저장소로는 의도된 동작이지만, 싱글톤 빈에 가변 상태를 두면 이런 일이 생긴다는 것은 알아둬야 한다. 실무의 `@Service`/`@Repository`가 **필드로 다른 빈만 갖고 데이터를 갖지 않는** 이유가 이것이다.

### prototype의 문제

```java
// 설명용 예시 (레포에 없음)
@Autowired
private PrototypeCounter counter;   // ⚠️ 컨트롤러 생성 시 딱 한 번만 주입됨
```

prototype 빈을 싱글톤 빈에 그냥 주입하면, **주입 시점에 한 번 만들어진 인스턴스가 계속 재사용**되어 실제로는 싱글톤이 된다(위 "Bean Scopes"의 "Singleton Beans with Prototype-bean Dependencies": 주입은 싱글톤을 만들 때 한 번뿐이다). 매번 새 객체가 필요하면 `ObjectProvider`로 꺼내 써야 한다.

```java
// 설명용 예시 (레포에 없음) — 실제 코드는 LifecycleController.java · scope()
private final ObjectProvider<PrototypeCounter> provider;
...
PrototypeCounter c = provider.getObject();   // 호출할 때마다 새 인스턴스
```

> 실습으로 확인 → `GET /lifecycle/scope`

---

## 8. 주입 방식 3종 비교

```java
// 설명용 예시 (레포에 없음)
// 생성자 주입 — 권장
@Component
public class A {
    private final B b;
    public A(B b) { this.b = b; }        // @Autowired 생략 가능
}

// 필드 주입
@Component
public class A {
    @Autowired private B b;
}

// 세터 주입
@Component
public class A {
    private B b;
    @Autowired public void setB(B b) { this.b = b; }
}
```

|                     | 생성자                                          | 필드                      | 세터        |
| ------------------- | ----------------------------------------------- | ------------------------- | ----------- |
| `final` 사용        | ✅                                              | ❌                        | ❌          |
| 불변 보장           | ✅                                              | ❌                        | ❌          |
| 순수 Java로 테스트  | ✅ `new A(mockB)`                               | ❌ 리플렉션 필요          | △           |
| 순환 참조 발견 시점 | **기동 시 즉시 실패**                           | 기동 시 실패 (Boot 2.6+)  | 필드와 같음 |
| 의존성 과다 감지    | ✅ 생성자가 길어져 눈에 띔                      | ❌ 무한정 늘려도 티 안 남 | ❌          |
| 코드 길이           | 길다 (Lombok `@RequiredArgsConstructor`로 해결) | 짧다                      | 중간        |

**생성자 주입을 쓰는 이유는 `final`을 쓸 수 있어서**다. `final`이면 객체가 만들어진 순간 의존성이 확정되고 이후 바뀌지 않는다. [Spring 레퍼런스 "Dependency Injection"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/core/beans/dependencies/factory-collaborators.adoc)의 "Constructor-based or setter-based DI?"도 불변 객체로 만들 수 있어서 생성자 주입을 권하고, 생성자 인자가 많으면 책임이 너무 많다는 신호라고 적는다.

### 순환 참조

```java
// 설명용 예시 (레포에 없음) — runbook 실습 9는 Alpha · Beta로 만든다
@Component class A { A(B b) {...} }
@Component class B { B(A a) {...} }
```

생성자 주입에서는 A를 만들려면 B가, B를 만들려면 A가 필요해 **기동 자체가 실패한다**(같은 문서의 "Circular dependencies": 생성자 주입끼리의 고리는 풀 수 없어 `BeanCurrentlyInCreationException`).

**실험 준비** — [runbook 실습 9 순환 참조 재현](runbook.md#실습-9--순환-참조-재현)은 위 A · B와 같은 모양의 `Alpha` · `Beta`를 `notes/lifecycle/CycleDemo.java`에 만들고 `./gradlew bootRun`으로 띄운다(확인 후 파일을 지운다). 아래는 그 출력에서 고리 그림 부분만 옮기고 이름을 A · B로 바꾼 것이다. 화살표로 이어진 두 줄이 서로를 기다리는 빈이다.

```text
The dependencies of some of the beans in the application context form a cycle:
┌─────┐
|  a defined in file [A.class]
↑     ↓
|  b defined in file [B.class]
└─────┘
```

기동 실패는 나쁜 게 아니라 **설계 문제를 배포 전에 알려주는 신호**다.

**Spring Boot 2.6부터는 필드 주입이어도 기동이 실패한다.** `spring.main.allow-circular-references`의 기본값이 `false`라서 주입 방식과 상관없이 순환 참조가 기본 금지이기 때문이다([Spring Boot 2.6 릴리스 노트 "Circular References Prohibited by Default"](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-2.6-Release-Notes#circular-references-prohibited-by-default)). 필드 주입이면 에러 화면에 `alpha (field private ... Alpha.beta)`처럼 고리를 만드는 필드가 찍힌다.

차이는 이 설정을 `true`로 켰을 때 드러난다.

| `allow-circular-references` | 생성자 주입 | 필드·세터 주입                   |
| --------------------------- | ----------- | -------------------------------- |
| `false` (기본)              | 기동 실패   | 기동 실패                        |
| `true`                      | 기동 실패   | **기동 성공** — 고리가 숨어 버림 |

필드·세터 주입은 빈 껍데기 객체를 먼저 만들어 서로에게 건네준 뒤 필드를 나중에 채울 수 있어서, 설정을 켜면 에러 없이 통과한다. 생성자 주입은 생성자가 끝나야 객체가 생기므로 건네줄 껍데기가 없어 설정을 켜도 실패한다(`Despite circular references being allowed, the dependency cycle between beans could not be broken.`). 누가 설정 한 줄로 안전장치를 꺼도 생성자 주입은 끝까지 고리를 잡아 준다.

임시 회피는 `@Lazy`(진짜 객체 대신 프록시를 먼저 주입 — [Spring 레퍼런스 "Classpath Scanning"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/core/beans/classpath-scanning.adoc)의 주입 지점 `@Lazy` 설명)지만, 근본 해결은 공통 로직을 제3의 빈으로 분리하는 것이다.

> 실습으로 재현 → [runbook 실습 9 순환 참조 재현](runbook.md#실습-9--순환-참조-재현)

---

## 9. 이 프로젝트 코드 진단

### ✅ 1. `@Autowired` 필드 + 생성자 중복 — **정리 완료**

원래 `ProductService`와 `ProductController`는 이런 형태였다.

```java
// 정리 전 모양 (지금 레포에 없음) — 지금 코드는 ProductService.java
@Service
public class ProductService {
    @Autowired                                    // ← 불필요
    private ProductRepository productRepository;

    ProductService(ProductRepository productRepository) {
        this.productRepository = productRepository;
    }
}
```

**동작에는 문제가 없었지만** 두 주입 방식이 섞여 있었다.

실제 벌어지던 일: 생성자가 먼저 실행되어 값이 채워지고([3절](#3-bean-생명주기-전-단계) 생명주기 ① 인스턴스화), 그 다음 `@Autowired` 필드 주입 단계(생명주기 ② 의존성 주입)에서 **같은 빈이 한 번 더 대입**된다. 결과가 같아 티가 안 날 뿐 중복 작업이다.

**현재 코드 (정리 후):**

```java
// ProductService.java · 필드와 생성자 · 일부
@Service
public class ProductService {
    private final ProductRepository productRepository;   // final 추가

    // @Autowired 생략 (생성자 1개)
    ProductService(ProductRepository productRepository) {
        this.productRepository = productRepository;
    }
}
```

`@Autowired`를 지우고 `final`을 붙여 `DataLoader`와 동일한 형태가 됐고, 의존성이 불변으로 고정됐다.

**왜 `@Autowired`를 지워도 되는가** — 생성자가 하나뿐이면 Spring 4.3+부터 자동으로 그 생성자를 주입에 쓴다. `DataLoader`가 `@Autowired` 없이도 주입받는 것과 같은 이유다.

> 이 변경으로 동작이 달라지지 않는다는 것은 `/products/1`, `/note` 응답과
> `/actuator/beans`의 `dependencies` 값이 그대로임으로 확인했다.

### ⚠️ 2. `ProductRepository`의 `// @Component` 주석

```java
// ProductRepository.java · 클래스 선언 · 일부
// @Component
@Repository
public class ProductRepository { ... }
```

[6장 스테레오타입 4형제](#스테레오타입-4형제--실제-차이)에서 본 대로 **둘 다 등록은 되지만** `@Repository`가 맞다. 예외 변환이 붙고 계층이 드러난다. 주석은 지워도 된다.

### 💡 3. `DataLoader`의 `@PostConstruct`

[4장 초기화 훅 3종 비교](#지금-dataloader는-어떤가)의 "지금 `DataLoader`는 어떤가" 참고. 연습용으론 동작하지만 `ApplicationRunner`가 성격에 맞다.

### 💡 4. `Coffee.java`에 두 클래스가 들어 있음

`Coffee.java` 안에 `@Entity Coffee`와 `@RestController RestApiDemoController`가 같이 있다. 컴파일은 되지만(package-private. 파일 이름과 같아야 하는 것은 `public`이거나 다른 파일에서 이름으로 쓰는 클래스뿐이다 — [JLS 21 7.6절](https://docs.oracle.com/javase/specs/jls/se21/html/jls-7.html#jls-7.6)) 엔티티와 컨트롤러는 역할이 완전히 달라 파일을 분리하는 편이 낫다.

### 💡 5. `Product`는 빈이 아니다

`Product`에는 어노테이션이 없다. **이건 올바르다.** `Product`는 데이터를 담는 값 객체(DTO · 도메인 객체. DTO는 계층 사이에 데이터를 옮기기만 하는 객체다)이지 컨테이너가 관리할 서비스가 아니다.

> **빈으로 만들 것 vs 만들지 말 것**
>
> - 빈: 서비스, 리포지토리, 컨트롤러, 설정 — 애플리케이션당 하나면 충분한 **기능 제공자**
> - 빈 아님: DTO, 엔티티, 요청/응답 객체 — 요청마다 새로 만들어지는 **데이터 운반체**

---

## 10. 할 수 있다 · PR에서 물어볼 것

**할 수 있다** — 이 노트를 끝내면 손으로 할 수 있는 것. 명령은 [runbook.md](runbook.md)에 있다.

- [ ] `./gradlew bootRun | grep -E "LIFECYCLE|STARTUP"` 출력에서 빈 하나의 생명주기 순서(생성자 → Aware → `@PostConstruct` → `afterPropertiesSet`)를 짚고, 생성자 줄에 이미 `coffeeRepository` 값이 찍힌 이유를 설명한다(3절 Bean 생명주기 · runbook 실습 2 Bean 생명주기 순서를 로그로 본다).
- [ ] `./gradlew bootRun | grep -E "STARTUP|Tomcat started|Started DemoApplication"` 출력에서 초기화 훅 세 개가 웹 서버 기동 앞뒤 어디에 찍히는지 짚는다(4절 초기화 훅 3종 비교 · runbook 실습 3 `@PostConstruct` vs `ApplicationRunner` 실행 시점).
- [ ] `curl -s localhost:8080/actuator/beans`에서 `productRepository` · `productService`의 `type`을 뽑아, `@Repository` 쪽에만 `$$SpringCGLIB$$` 프록시(CGLIB — 클래스를 상속해 프록시를 만드는 도구, [Spring 레퍼런스 "Proxying Mechanisms"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/core/aop/proxying.adoc))가 붙은 것을 확인한다(6절 스테레오타입 4형제 · runbook 실습 4 Actuator로 컨테이너 내부 열람).
- [ ] `/actuator/mappings`로 우리 컨트롤러의 URL 표를 뽑고, DEBUG 로그에서 `/nope`이 컨트롤러가 아니라 정적 파일 처리기까지 가서 404가 되는 길을 짚는다(5절 요청 처리 흐름 · runbook 실습 5 HandlerMapping이 들고 있는 URL 표 · 실습 6 DispatcherServlet 요청 흐름 추적).
- [ ] `CycleDemo.java`로 생성자 주입끼리의 순환 참조를 만들어 기동 실패를 재현하고, `--args='--spring.main.allow-circular-references=true'`를 줘도 생성자 주입은 실패하는 것을 확인한다(8절 순환 참조 · runbook 실습 9 순환 참조 재현).
- [ ] 노트를 닫고, `@Autowired` 필드와 생성자가 함께 있는 서비스(9절 코드 진단 1의 "정리 전" `ProductService` 모양)를 생성자 주입 + `final`로 고쳐 쓴다. `@Autowired`를 지워도 주입되는 이유를 말한다(8절 주입 방식 · 9절 코드 진단 1).

**PR에서 물어볼 것** — 빈 · 설정 코드를 쓰거나 리뷰할 때.

- [ ] 의존성을 생성자로 받고 `final` 필드에 두었나? `@Autowired` 필드 주입과 섞여 있지 않나? (8 · 9절)
- [ ] 싱글톤 빈(`@Service` · `@Repository` · `@Controller`)에 요청마다 바뀌는 값을 필드로 두지 않았나? (7절)
- [ ] `@PostConstruct` 안에서 자기 `@Transactional` 메서드를 부르거나, 앱 차원의 시작 작업(초기 데이터 적재)을 하지 않나? 그런 일은 `ApplicationRunner`로 옮길 수 있다 (3 · 4절)
- [ ] 실패해도 앱이 살아 있어야 하는 시작 작업(알림 · 워밍업)의 리스너가 예외를 `try`/`catch`로 잡나? (4절)
- [ ] `spring.main.allow-circular-references=true`나 `@Lazy`로 순환 참조를 덮지 않았나? 공통 로직을 제3의 빈으로 나눌 수 있나? (8절)

---

## 11. 핵심 정리 (복습용)

<details>
<summary>0절 답 맞춰 보기 — 질문마다 확인한 것</summary>

| 질문 (어디서)                                  | 확인한 것                                                                                                                                           |
| ---------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------- |
| 1. 생성자 인자를 지우면? (1절 · 실습 1)        | `final`을 둔 채면 **컴파일 에러**(`might not have been initialized`). `final`을 떼면 컴파일은 되고 **기동 중** `@PostConstruct`에서 NPE             |
| 2. 패키지 밖의 `@Component` (2절)              | **등록되지 않는다.** 스캔 범위는 `DemoApplication`이 있는 `com.example.demo`와 그 하위 전체                                                         |
| 3. 생성자 안에서 의존성은? (3절 · 실습 2)      | **이미 들어 있다**(runbook 실습 2 출력의 `LifecycleDemoBean 1.` 줄에 `coffeeRepository = $Proxy146`). 필드 주입이었다면 생성자 안에서는 아직 `null` |
| 4. `@PostConstruct`에서 `@Transactional` (3절) | **안 걸린다.** ⑤ `@PostConstruct`는 프록시가 씌워지는 ⑧보다 앞이다. 같은 클래스 안의 `this.` 호출도 같은 이유로 안 걸린다                           |
| 5. ready 리스너의 예외 (4절)                   | **기동 실패.** `Started` 뒤라도 `Application run failed` → 컨텍스트를 닫고 종료 코드 1                                                              |
| 6. 반환값은 누가 JSON으로? (5 · 6절)           | `@ResponseBody`(= `@RestController`)면 `HttpMessageConverter`(Jackson). `@Controller`만이면 `String`이 **뷰 이름**으로 해석된다                     |
| 7. `@Service` vs `@Repository` (6절 · 실습 4)  | 빈 등록은 같다. `@Repository` 쪽에만 `$$SpringCGLIB$$0` 프록시(예외 변환)가 씌워지고, `@Service`는 원본 클래스 그대로                               |
| 8. 싱글톤에 주입한 prototype (7절)             | **아니다.** 주입할 때 한 번 만든 객체를 계속 쓴다. 매번 새로 받으려면 `ObjectProvider.getObject()`                                                  |
| 9. 생성자 주입끼리 순환 참조 (8절 · 실습 9)    | **기동 실패**, 설정을 켜도 실패. 필드 주입은 기본값(`false`)에서 실패하고, 켜면 **기동 성공** — 고리가 숨는다                                       |

</details>

한 줄로 줄이면: **객체를 만들고 연결하는 일은 컨테이너가 하고, 내 코드는 "무엇이 필요한가"만 생성자로 선언한다.**

1. **생성자 인자는 컨테이너를 향한 선언이다.** 인터페이스인 리포지토리는 내가 `new` 할 클래스가 없고, Spring Data JPA가 런타임에 만든 구현체를 넣어 준다(1절).
2. **빈은 `refresh()` 안에서 하나씩 만들어진다.** 생성자 → 주입 → Aware → `@PostConstruct` → … → 프록시(생명주기 ⑧) 순서다. 그래서 `@PostConstruct` 안에는 아직 프록시가 없다(2 · 3절).
3. **초기화 훅은 성격으로 고른다.** 빈 자신의 준비는 `@PostConstruct`, 앱 차원의 시작 작업은 `ApplicationRunner`. 세 훅 모두 예외를 그냥 던지면 앱이 죽는다(4절).
4. **요청은 필터 → `DispatcherServlet` → 핸들러 매핑 → 컨트롤러 → 반환값 처리로 간다.** `@ResponseBody`가 뷰 대신 `HttpMessageConverter`로 보낸다(5 · 6절).
5. **빈은 기본이 싱글톤이라 모든 요청 스레드가 하나를 같이 쓴다.** 필드에는 다른 빈만 두고 데이터를 두지 않는다(7절).
6. **생성자 주입 + `final`.** 의존성이 만들어진 순간 고정되고, 순환 참조는 설정을 꺼도 기동 때 잡힌다(8절).

## 지금은 건너뛰어도 되는 것

아래는 이런 일이 생기면 그때 펼친다.

| 지금은 건너뛰어도 되는 것                                                                                        | 언제 볼까                                                                                                                                               |
| ---------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------- |
| [배포 생명주기](../deploy/concept.md) — 앱이 올라오고 내려가는 시간과 순서                                       | 기동이 느릴 때, 배포 · 재시작 중에 요청이 끊길 때                                                                                                       |
| [Spring Security 필터 체인](../security-chain/concept.md) — 필터 16개 · 401과 403 · CSRF · 지금 사용자가 사는 곳 | Security를 넣고 요청이 401 · 403으로 막힐 때                                                                                                            |
| 생성자 주입의 `final` 필드가 다른 스레드에도 안전하게 보이는 이유 (심화)                                         | 싱글톤 빈의 필드를 실행 중에 바꿔 끼우는 코드를 만날 때 → [Java 메모리 모델 5절 객체 공개](../jmm/concept.md#5-만들어-건-객체가-비어-보일까--객체-공개) |

## 더 보기

- [runbook.md](runbook.md) — 직접 실행하며 확인하는 절차와 실제 출력
- [visual.html](visual.html) — 그림으로 보기 (브라우저로 열기)
- [`notes/lifecycle` 코드](../../../src/main/java/com/example/demo/notes/lifecycle/README.md) — 생명주기 · 스코프 실습용 빈
- 이전 노트 → [기초 노트](../basics/README.md) — 요청 처리 줄기는 이 노트에서 시작한다. 기대는 곳은 07 웹 · 03 JVM · 06 동시성
- 실무 노트 → [Spring Security 필터 체인](../security-chain/concept.md) — 목차에서 바로 아래. 5절 요청 처리 흐름도의 ② Filter Chain에 Security가 끼면 무엇이 몇 개 도는지. 1년 차 범위 안이니 이 노트를 끝낸 뒤 이어서 본다
- 실무 노트 → [예외가 HTTP 응답이 될 때](../error-response/concept.md) — 5절 요청 처리 흐름에서 예외가 나면 응답이 어떻게 되나. 기본 /error · `@Valid` · `@RestControllerAdvice`
- 실무 노트 → [내 어노테이션이 안 먹을 때](../annotation-aop/concept.md) — 3절 생명주기 ⑧ 프록시와 6절 어노테이션 지도를 내 `@Timed`로 깨 본다. 애스펙트가 빈인가 · 포인트컷 오타 · 자기 호출 · `@Retention` · 인터페이스 · `@AliasFor` 합성 · 인터셉터
- 다음 노트 → [스레드 모델](../thread-model/concept.md) — 요청 하나를 Tomcat의 어느 스레드가 받고, 몰리면 어떻게 되나
- 추천 경로로 이어 가면: [트랜잭션 · 동시성](../transactions/concept.md) — 3절 Bean 생명주기에서 본 프록시가 `@Transactional`을 어떻게 동작시키는지
- 심화 노트: [Java 메모리 모델 5절 객체 공개](../jmm/concept.md#5-만들어-건-객체가-비어-보일까--객체-공개) — 8절 주입 방식에서 본 `final` 필드가 스레드 사이에서 무엇을 보장하나. 1년 차 범위 밖이다
- 용어가 헷갈리면 [용어집](../basics/glossary.md)
