# Spring Boot 실습 런북

[concept.md](concept.md)의 내용을 **직접 실행해서 확인**하는 절차다.
아래 기대 출력은 전부 이 프로젝트에서 실제로 실행해 받은 값이다.

## 사전 준비

### Java 준비

`./gradlew`가 `Unable to locate a Java Runtime`으로 실패하면 JDK 17을 지정해준다.

```bash
export JAVA_HOME=~/.sdkman/candidates/java/17.0.18-amzn
```

### 실행

```bash
./gradlew bootRun
```

> **포트 8080이 이미 사용 중이라면** — IDE에서 이미 앱을 띄워둔 경우다. 기존 것을 끄거나, 다른 포트로 실행한다.
>
> ```bash
> ./gradlew bootRun --args='--server.port=8081'
> ```
>
> 이 문서의 예시는 **8080** 기준이다. 다른 포트를 쓴다면 URL을 바꿔 읽으면 된다.

### 포트를 점유한 프로세스 확인

```bash
lsof -nP -iTCP:8080 -sTCP:LISTEN
```

---

## 실습 1 — 생성자 인자를 없애면 무슨 일이 생기는가

**목표** — `DataLoader`의 생성자 주입이 왜 필수인지 두 가지 실패로 확인한다. ([개념 1장](concept.md#1-ioc와-di--왜-내가-new-하지-않는가))

### 1-A. `final`을 유지한 채 인자 제거 → 컴파일 에러

`src/main/java/com/example/demo/coffee/DataLoader.java`를 임시로 이렇게 고친다.

```java
private final CoffeeRepository coffeeRepository;

public DataLoader() {          // ← 인자 제거
}
```

```bash
./gradlew compileJava
```

**기대 출력**

```text
DataLoader.java:12: error:
    variable coffeeRepository might not have been initialized
```

(실제로는 한 줄이다. 폭에 맞춰 나눴다.)

**왜** — `final` 필드는 생성자가 끝나기 전에 반드시 초기화돼야 한다는 **Java 언어 규칙**이다. Spring이 관여하기 전에 컴파일러가 막는다.

### 1-B. `final`도 제거 → 컴파일은 통과, 실행 시 NPE

```java
private CoffeeRepository coffeeRepository;   // final 제거

public DataLoader() {
}
```

```bash
./gradlew bootRun
```

**기대 출력**

```text
APPLICATION FAILED TO START
...
java.lang.NullPointerException: Cannot invoke
  "com.example.demo.coffee.CoffeeRepository.saveAll(java.lang.Iterable)"
  because "this.coffeeRepository" is null
```

**왜** — 컨테이너가 값을 넣어줄 통로(생성자 인자)가 사라졌으니 필드는 `null`이다. 그 상태로 `@PostConstruct`의 `loadData()`가 실행돼 터진다.

> ⚠️ **확인 후 반드시 원래대로 되돌린다.**
>
> ```java
> private final CoffeeRepository coffeeRepository;
>
> public DataLoader(CoffeeRepository coffeeRepository) {
>     this.coffeeRepository = coffeeRepository;
> }
> ```

---

## 실습 2 — Bean 생명주기 순서를 로그로 본다

**목표** — 생성자 → Aware → `@PostConstruct` → `afterPropertiesSet` 순서를 눈으로 확인한다. ([개념 3장](concept.md#3-bean-생명주기-전-단계))

```bash
./gradlew bootRun | grep -E "LIFECYCLE|STARTUP"
```

**실제 출력**

```text
[LIFECYCLE] LifecycleDemoBean 1. 생성자 실행 — coffeeRepository = $Proxy146
[LIFECYCLE] LifecycleDemoBean 2. BeanNameAware.setBeanName()
    — 컨테이너가 부여한 이름 = lifecycleDemoBean
[LIFECYCLE] LifecycleDemoBean 3. @PostConstruct — 의존성 주입 완료 직후
[LIFECYCLE] LifecycleDemoBean 4. InitializingBean.afterPropertiesSet()
    — @PostConstruct 다음
[STARTUP] (A) @PostConstruct — 컨텍스트 준비 중, 웹 서버 아직 없음
[LIFECYCLE] LifecycleConfig @Bean 메서드 호출 — 객체 생성
[LIFECYCLE] InitMethodDemoBean @Bean(initMethod="setUp") 실행
```

(2번 · 4번 줄은 실제로는 한 줄이다. 폭에 맞춰 `—` 앞에서 나눴다.)

**읽는 법**

1. **1번에서 이미 `coffeeRepository`에 값이 있다** — 생성자 주입은 객체가 만들어지는 그 순간 완료된다. 필드 주입이었다면 여기서 `null`이었을 것이다.
2. `$Proxy146` — `CoffeeRepository`는 인터페이스인데 실제로는 **JDK 동적 프록시** 객체가 들어와 있다. Spring Data JPA가 런타임에 만든 구현체다. 뒤의 숫자는 JVM이 프록시 클래스를 만든 순번일 뿐이라, 빈이 늘거나 줄면 바뀐다(예전 실행에서는 `$Proxy129`였다).
3. `@PostConstruct`(3)가 `afterPropertiesSet`(4)보다 **먼저**다.
4. 컨테이너가 붙인 빈 이름은 **클래스명의 첫 글자를 소문자로** 바꾼 `lifecycleDemoBean`.

### 종료 시 소멸 순서

종료 로그는 `./gradlew bootRun`으로 띄우면 보기 어렵다. `Ctrl+C`를 누르면 Gradle이 먼저 끝나 버려서, 앱이 그 뒤에 찍는 줄이 화면에 넘어오지 않는다(실제로 해 보면 `[LIFECYCLE]` 5·6번 줄이 안 남는다). 그래서 실행 파일(jar)을 만들어 `java`로 직접 띄운다. 이 프로젝트는 Java 21로 컴파일하므로 JDK 21의 `java`를 쓴다.

```bash
./gradlew bootJar
~/.sdkman/candidates/java/21.0.10-amzn/bin/java \
    -jar build/libs/demo-0.0.1-SNAPSHOT.jar
```

이제 앱을 `Ctrl+C`로 끄면:

```text
[LIFECYCLE] InitMethodDemoBean @Bean(destroyMethod="tearDown") 실행
[LIFECYCLE] LifecycleDemoBean 5. @PreDestroy — 컨테이너 종료 시작
[LIFECYCLE] LifecycleDemoBean 6. DisposableBean.destroy() — @PreDestroy 다음
```

**왜 `InitMethodDemoBean`이 먼저 소멸하는가** — 소멸은 **생성의 역순**이다. 나중에 만들어진 것이 먼저 정리된다. 의존하는 쪽이 먼저 사라져야 의존 대상이 안전하게 정리되기 때문이다.

---

## 실습 3 — `@PostConstruct` vs `ApplicationRunner` 실행 시점

**목표** — 초기화 훅 3종의 순서와 "웹 서버 기동 전/후" 경계를 확인한다. ([개념 4장](concept.md#4-초기화-훅-3종-비교))

```bash
./gradlew bootRun | grep -E "STARTUP|Tomcat started|Started DemoApplication"
```

**실제 출력**

```text
[STARTUP] (A) @PostConstruct — 컨텍스트 준비 중, 웹 서버 아직 없음
... Tomcat started on port 8080 (http) with context path '/'
... Started DemoApplication in 4.652 seconds
[STARTUP] (B) ApplicationRunner — 웹 서버 기동 완료.
    DataLoader가 넣은 커피 = 3건
[STARTUP]     전달된 실행 인자 = 0개
[STARTUP] (C) ApplicationReadyEvent — 모든 준비 완료, 요청 받을 수 있음
```

((B) 첫 줄은 실제로는 한 줄이다. 폭에 맞춰 나눴다.)

**읽는 법**

- **(A)는 `Tomcat started`보다 위에** 있다 → `@PostConstruct` 시점엔 웹 서버가 아직 없다. 여기서 자기 자신에게 HTTP 요청을 보내는 건 불가능하다.
- **(B)/(C)는 `Started DemoApplication` 아래** → 모든 빈과 웹 서버가 준비된 뒤다.
- (B)에서 **"커피 = 3건"** — `DataLoader`의 `@PostConstruct`가 이미 끝났음이 다른 빈에서 확인된다.

### 실행 인자 실험

```bash
./gradlew bootRun --args='--server.port=8081 --greeting-name=hello'
```

`전달된 실행 인자 = 2개`로 바뀐다. `ApplicationRunner`만 이 값을 받을 수 있다는 것이 `@PostConstruct`와의 실질적 차이다.

---

## 실습 4 — Actuator로 컨테이너 내부 열람

**목표** — 컨테이너가 실제로 어떤 빈을 들고 있고 무엇에 의존하는지 확인한다.

> **주의** — 응답 JSON의 경로는 `.contexts.demo.*`다. 대부분의 튜토리얼은 `.contexts.application.*`이라고 쓰는데, 이 키는 **`application.properties`의 `spring.application.name` 값**을 따른다. 이 프로젝트는 `demo`로 설정돼 있다.

```bash
curl -s localhost:8080/actuator/beans | python3 -c "
import sys,json
b=json.load(sys.stdin)['contexts']['demo']['beans']
print(json.dumps(b['dataLoader'],indent=2))
"
```

**실제 출력**

```json
{
  "aliases": [],
  "scope": "singleton",
  "type": "com.example.demo.coffee.DataLoader",
  "resource": "file [.../DataLoader.class]",
  "dependencies": ["coffeeRepository"]
}
```

`dependencies`가 바로 **생성자 인자에서 읽어낸 의존 관계**다. 인자를 없애면 이 배열이 비고, 아무것도 주입되지 않는다.

### ★ `@Repository`와 `@Service`의 실제 차이 확인

개념 6장에서 "`@Repository`만 기능 차이가 있다"고 했다. 실제로 확인해보자.

```bash
curl -s localhost:8080/actuator/beans | python3 -c "
import sys,json
b=json.load(sys.stdin)['contexts']['demo']['beans']
for k in ['productRepository','productService']:
    print(k.ljust(20), b[k]['type'])
"
```

**실제 출력**

```text
productRepository    com.example.demo.product.ProductRepository$$SpringCGLIB$$0
productService       com.example.demo.product.ProductService
```

**결정적 증거** — 같은 `@Component` 계열인데 `@Repository`가 붙은 쪽에만 **`$$SpringCGLIB$$0` 프록시가 씌워져 있다.** 이 프록시가 `PersistenceExceptionTranslationPostProcessor`가 붙인 **예외 변환기**다. `@Service`는 순수 마커라 원본 클래스 그대로다.

`ProductRepository`의 `// @Component` 주석을 살리고 `@Repository`를 지운 뒤 다시 확인하면 프록시가 사라진다.

### 우리가 만든 빈만 추려 보기

```bash
curl -s localhost:8080/lifecycle/beans
```

**실제 출력 (요약)**

```json
{
  "전체_빈_개수": 459,
  "우리가_만든_빈": {
    "dataLoader": "com.example.demo.coffee.DataLoader",
    "lifecycleConfig":
      "com.example.demo.notes.lifecycle.LifecycleConfig$$SpringCGLIB$$0",
    "productRepository":
      "com.example.demo.product.ProductRepository$$SpringCGLIB$$0",
    "productService": "com.example.demo.product.ProductService",
    "customerRepository":
      "com.example.demo.notes.jpa.domain.CustomerRepository",
    "stockRepository": "com.example.demo.notes.tx.domain.StockRepository",
    "coffeeRepository": "com.example.demo.coffee.CoffeeRepository",
    ...
  }
}
```

(한 줄이 길어 값만 다음 줄로 내렸다. 실제 응답은 한 줄짜리 JSON이다.)

**전체 459개 중 우리가 만든 건 22개뿐이다.** 나머지 437개는 `@EnableAutoConfiguration`이 classpath를 보고 자동 등록한 것이다.

22개를 나눠 보면 `DemoApplication`과 `coffee`·`product`·`notes.lifecycle` 패키지의 빈이 15개, 나머지 7개는 다른 노트(`notes.jpa` 4개, `notes.tx` 3개)용 리포지토리다. Spring Data JPA는 `DemoApplication`이 있는 `com.example.demo` **하위 전체**에서 리포지토리 인터페이스를 찾으므로, 기본 프로필로 띄워도 그 노트들의 리포지토리까지 빈으로 올라온다. 이 문서를 처음 쓸 때는 그 노트들이 없어서 15개 / 400개였다. 노트가 늘면 이 숫자도 바뀐다. `LifecycleConfig`에도 CGLIB 프록시가 붙어 있는데, 이건 `@Configuration`이 `@Bean` 메서드를 여러 번 호출해도 같은 객체를 돌려주도록 가로채기 때문이다.

---

## 실습 5 — HandlerMapping이 들고 있는 URL 표

**목표** — DispatcherServlet이 "이 URL은 누가 처리하지?"를 어떻게 아는지 확인한다. ([개념 5장](concept.md#5-요청-처리-흐름--dispatcherservlet))

```bash
curl -s localhost:8080/actuator/mappings | python3 -c "
import sys,json
c=json.load(sys.stdin)['contexts']['demo']['mappings']
d=c['dispatcherServlets']['dispatcherServlet']
for m in sorted(d, key=lambda m: m.get('handler','')):
    h=m.get('handler','')
    if h.startswith('com.example.demo.'):
        cls,meth=h.split('#')
        print(m['predicate'].ljust(30), cls.split('.')[-1]+'#'+meth)
"
```

`/actuator/mappings`가 돌려주는 순서는 실행할 때마다 달라질 수 있어서, 처리 클래스 이름순으로 정렬하고 패키지 이름은 떼어 냈다.

**실제 출력**

```text
{GET [/greeting]}              GreetingController#getGreeting()
{DELETE [/api/coffees/{id}]}   RestApiDemoController#deleteCoffee(String)
{GET [/api/coffees/{id}]}      RestApiDemoController#getCoffeeById(String)
{GET [/api/coffees]}           RestApiDemoController#getCoffees()
{POST [/api/coffees]}          RestApiDemoController#postCoffee(Coffee)
{PUT [/api/coffees/{id}]}      RestApiDemoController#putCoffee(String, Coffee)
{GET [/lifecycle/bean-info]}   LifecycleController#beanInfo()
{GET [/lifecycle/beans]}       LifecycleController#beans()
{GET [/lifecycle/scope]}       LifecycleController#scope()
{GET [/note]}                  ProductController#getNote()
{GET [/products/{productId}]}  ProductController#getProduct(int)
{GET [/productsDetail/{productId}]} ProductController#getProductDetail(int)
{POST [/products]}             ProductController#saveProduct(Product)
```

우리 컨트롤러 4개가 만든 매핑 13줄이다. `LifecycleController`는 `com.example.demo.notes.lifecycle` 패키지에 있다.

**읽는 법** — `HandlerMapping`은 기동 시점에 이 표를 미리 만들어둔다. 요청이 올 때마다 컨트롤러를 뒤지는 게 아니라 **이 표를 조회**할 뿐이다. `@GetMapping`이 하는 일이 곧 이 표에 한 줄을 등록하는 것이다.

---

## 실습 6 — DispatcherServlet 요청 흐름 추적

**목표** — 요청 하나가 DispatcherServlet을 통과하는 과정을 로그로 본다.

`application.properties`에 이미 TRACE 로그가 켜져 있다.

```bash
curl -s localhost:8080/api/coffees
```

**실제 출력 (앱 콘솔)**

```text
TRACE o.s.web.servlet.DispatcherServlet :
    GET "/api/coffees", parameters={}, headers={masked}
    in DispatcherServlet 'dispatcherServlet'
Hibernate: select c1_0.id,c1_0.name from coffee c1_0
TRACE o.s.web.servlet.DispatcherServlet :
    No view rendering, null ModelAndView returned.
DEBUG o.s.web.servlet.DispatcherServlet : Completed 200 OK
```

(`TRACE` 두 줄은 실제로는 한 줄씩이다. 폭에 맞춰 나눴다.)

**★ `No view rendering, null ModelAndView returned`** — 이 한 줄이 개념 5장의 **분기 지점**을 증명한다.

- `@Controller`였다면 → `ModelAndView`가 반환되어 `ViewResolver`가 템플릿을 찾으러 갔을 것
- `@RestController`(= `@Controller` + `@ResponseBody`)라 → 뷰를 건너뛰고 `HttpMessageConverter`(Jackson)가 객체를 JSON으로 직렬화

**응답**

```json
[{"id":"a3e02eaf-...","name":"Espresso"},
 {"id":"98671472-...","name":"Latte"},
 {"id":"5728ae2a-...","name":"Cappuccino"}]
```

`DataLoader`의 `@PostConstruct`가 넣은 3건이 그대로 나온다.

### 매핑되지 않은 URL

```bash
curl -s -o /dev/null -w "%{http_code}\n" localhost:8080/nope
```

```text
404
```

"④ `HandlerMapping`이 표에서 아무것도 못 찾아서 404"라고 생각하기 쉽지만, 실제로는 그렇지 않다. 로그를 한 단계 더 자세히(DEBUG) 켜고 다시 띄워 보면 보인다.

```bash
./gradlew bootRun --args='--logging.level.org.springframework.web=DEBUG'
```

```bash
curl -s -o /dev/null -w "%{http_code}\n" localhost:8080/nope
```

**실제 출력 (앱 콘솔, 앞부분의 시각·스레드는 줄였다)**

```text
TRACE DispatcherServlet : GET "/nope", parameters={}, headers={masked}
                          in DispatcherServlet 'dispatcherServlet'
DEBUG SimpleUrlHandlerMapping : Mapped to ResourceHttpRequestHandler [
    classpath [META-INF/resources/], classpath [resources/],
    classpath [static/], classpath [public/], ServletContext [/]]
DEBUG ResourceHttpRequestHandler : Resource not found for path [nope]
DEBUG DefaultHandlerExceptionResolver : Resolved [org.springframework.web.
    servlet.resource.NoResourceFoundException: No static resource nope.]
DEBUG DispatcherServlet : Completed 404 NOT_FOUND, headers={masked}
```

**왜** — ④ 단계에는 `HandlerMapping`이 여러 개 줄 서 있다. 컨트롤러 메서드 표(`RequestMappingHandlerMapping`, 실습 5의 표)에 `/nope`이 없으면, 다음 차례인 `SimpleUrlHandlerMapping`이 받는다. 이쪽은 `/**`(모든 경로)를 **정적 파일 처리기**(`ResourceHttpRequestHandler`)에 연결해 두었다. 그래서 `/nope`도 일단 "핸들러를 찾았다"가 된다.

정적 파일 처리기는 `static/` 같은 폴더에서 `nope`이라는 파일을 찾다가 없으니 `NoResourceFoundException`(Spring 6.1부터 생긴 예외)을 던지고, `DefaultHandlerExceptionResolver`가 이 예외를 404 응답으로 바꾼다. 마지막 줄 뒤에 `"ERROR" dispatch for GET "/error"`가 이어지는 것은, Spring Boot가 404 응답의 본문(JSON 에러 메시지)을 `/error`에서 만들기 때문이다.

정리하면 **컨트롤러에는 닿지 못하지만, `HandlerMapping` 단계에서 끝나는 것은 아니다.** "마지막 후보인 정적 파일 처리기까지 갔는데 파일도 없다"가 이 404의 정체다.

---

## 실습 7 — 스코프 비교

**목표** — 싱글톤과 프로토타입의 인스턴스 생성 차이를 확인한다. ([개념 7장](concept.md#7-스코프))

```bash
curl -s localhost:8080/lifecycle/scope
```

**1회차 실제 출력**

```json
{
  "singleton": {
    "instanceId": 1, "identityHashCode": 1280821776, "hitCount": 1
  },
  "prototype": {
    "첫번째_instanceId": 1, "첫번째_identityHashCode": 431715421,
    "두번째_instanceId": 2, "두번째_identityHashCode": 784164377,
    "같은객체인가": false,
    "지금까지_생성된_총개수": 2
  }
}
```

**같은 명령을 한 번 더 실행한 2회차**

```json
{
  "singleton": {
    "instanceId": 1, "identityHashCode": 1280821776, "hitCount": 2
  },
  "prototype": {
    "첫번째_instanceId": 3, "첫번째_identityHashCode": 149556878,
    "두번째_instanceId": 4, "두번째_identityHashCode": 215325515,
    "같은객체인가": false,
    "지금까지_생성된_총개수": 4
  }
}
```

**읽는 법**

| 관찰                                                   | 의미                                                        |
| ------------------------------------------------------ | ----------------------------------------------------------- |
| singleton의 `identityHashCode`가 두 번 다 `1280821776` | 컨테이너에 **딱 하나**만 존재. 모든 요청이 같은 객체를 공유 |
| singleton의 `hitCount`가 1 → 2로 누적                  | **싱글톤에 상태를 두면 요청 간에 값이 섞인다**              |
| prototype `같은객체인가: false`                        | 한 요청 안에서 두 번 꺼냈을 뿐인데 서로 다른 객체           |
| prototype 총개수가 2 → 4                               | 꺼낼 때마다 새로 생성                                       |

### 소멸 콜백 — 프로토타입은 `@PreDestroy`가 불리지 않는다

주의할 점이 있다. `PrototypeCounter`에는 **`@PreDestroy` 메서드가 아예 없다.** 그러니 앱을 꺼도 `PrototypeCounter`의 소멸 로그가 안 찍히는 건 당연하고, 이것만으로는 아무것도 증명하지 못한다. `@PreDestroy`를 **달아 둔** 프로토타입 빈을 잠깐 만들어서 확인한다.

`src/main/java/com/example/demo/notes/lifecycle/PrototypeDestroyProbe.java`를 새로 만든다.

```java
package com.example.demo.notes.lifecycle;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Scope;

import jakarta.annotation.PreDestroy;

@Configuration
class PrototypeDestroyProbe {

    static class Proto {
        @PreDestroy
        void bye() {
            System.out.println("[PROBE] Proto @PreDestroy " + this);
        }
    }

    @Bean
    @Scope("prototype")
    Proto proto() {
        Proto p = new Proto();
        System.out.println("[PROBE] Proto 생성 " + p);
        return p;
    }

    @Bean   // 기동 직후 프로토타입을 두 번 꺼낸다
    ApplicationRunner probeRunner(ObjectProvider<Proto> provider) {
        return args -> {
            provider.getObject();
            provider.getObject();
        };
    }
}
```

종료 로그를 봐야 하므로 [실습 2](#종료-시-소멸-순서)처럼 jar로 띄운다.

```bash
./gradlew bootJar
~/.sdkman/candidates/java/21.0.10-amzn/bin/java \
    -jar build/libs/demo-0.0.1-SNAPSHOT.jar
```

앱이 뜨면 `Ctrl+C`로 끈다.

**실제 출력 (`[PROBE]`·`[LIFECYCLE]` 줄만 추림. 실습 2에서 본 기동 줄은 생략, `...`는 패키지 이름)**

```text
[PROBE] Proto 생성 ...PrototypeDestroyProbe$Proto@4bc76331
[PROBE] Proto 생성 ...PrototypeDestroyProbe$Proto@7abe70f7
[LIFECYCLE] InitMethodDemoBean @Bean(destroyMethod="tearDown") 실행
[LIFECYCLE] LifecycleDemoBean 5. @PreDestroy — 컨테이너 종료 시작
[LIFECYCLE] LifecycleDemoBean 6. DisposableBean.destroy() — @PreDestroy 다음
```

**읽는 법** — `Proto`는 두 개 만들어졌고 둘 다 `@PreDestroy`를 달고 있다. 그런데 종료 때 `[PROBE] Proto @PreDestroy` 줄은 **한 번도 안 찍힌다.** 같은 시점에 싱글톤인 `LifecycleDemoBean`의 `@PreDestroy`(5번)는 정상으로 불린다. 컨테이너는 프로토타입 빈을 **만들어 건네주기만 하고, 그 뒤로는 목록에 들고 있지도 않기 때문**이다. 정리할 목록에 없으니 정리해 줄 수도 없다. 정리가 필요한 자원(커넥션 등)을 프로토타입으로 두면 안 되는 이유다.

> ⚠️ 확인 후 `PrototypeDestroyProbe.java`를 삭제한다.

---

## 실습 8 — `@Value` 우선순위

**목표** — 프로퍼티 값이 어디서 오는지, 우선순위가 어떻게 되는지 확인한다.

### 기본 상태 — `application.properties`의 값

```bash
curl -s localhost:8080/greeting
```

```text
amita
```

`GreetingController`는 `@Value("${greeting-name: Mirage}")`인데 `Mirage`가 아닌 `amita`가 나온다. `application.properties`에 `greeting-name=amita`가 있기 때문이다.

### CLI 인자로 덮어쓰기

```bash
./gradlew bootRun --args='--greeting-name=hello-cli'
```

```bash
curl -s localhost:8080/greeting
```

```text
hello-cli
```

### 기본값이 쓰이는 경우

`application.properties`에서 `greeting-name=amita` 줄을 지우고 재시작하면 `Mirage`가 나온다.

### 값의 출처를 컨테이너에 직접 묻기

```bash
curl -s localhost:8080/actuator/env/greeting-name | python3 -m json.tool
```

```json
{
  "property": {
    "source": "Config resource 'class path resource
      [application.properties]' via location 'optional:classpath:/'",
    "value": "amita"
  },
  "propertySources": [
    { "name": "server.ports" },
    { "name": "commandLineArgs" },
    { "name": "servletConfigInitParams" },
    ...
  ]
}
```

(`source` 값은 실제로는 한 줄이다. 폭에 맞춰 나눴다.)

`source`가 **이 값이 어느 파일에서 왔는지** 알려준다. `propertySources` 배열의 **순서가 곧 우선순위**로, 위에 있을수록 강하다. `commandLineArgs`가 `application.properties`보다 위에 있는 것이 CLI 인자가 이기는 이유다.

**우선순위 요약**

```text
CLI 인자  >  환경변수  >  application.properties  >  @Value의 기본값
```

---

## 실습 9 — 순환 참조 재현

**목표** — 생성자 주입이 순환 참조를 **기동 시점에** 잡아준다는 것을 확인한다. ([개념 8장](concept.md#8-주입-방식-3종-비교))

> 이 실습은 **애플리케이션 기동을 실패시킨다.** 확인 후 파일을 삭제한다.

`src/main/java/com/example/demo/notes/lifecycle/CycleDemo.java`를 새로 만든다.

```java
package com.example.demo.notes.lifecycle;

import org.springframework.stereotype.Component;

@Component
class Alpha {
    private final Beta beta;
    Alpha(Beta beta) { this.beta = beta; }
}

@Component
class Beta {
    private final Alpha alpha;
    Beta(Alpha alpha) { this.alpha = alpha; }
}
```

```bash
./gradlew bootRun
```

**기대 출력**

```text
***************************
APPLICATION FAILED TO START
***************************

Description:

The dependencies of some of the beans in the application context form a cycle:

┌─────┐
|  alpha defined in file [.../Alpha.class]
↑     ↓
|  beta defined in file [.../Beta.class]
└─────┘

Action:

Relying upon circular references is discouraged and they are prohibited by
default. Update your application to remove the dependency cycle between
beans. As a last resort, it may be possible to break the cycle automatically
by setting spring.main.allow-circular-references to true.
```

(`Action:` 아래 문장은 실제로는 한 줄이다. 폭에 맞춰 줄을 나눴다.)

**왜** — Alpha를 만들려면 Beta가 완성돼 있어야 하고, Beta를 만들려면 Alpha가 필요하다. 어느 쪽도 먼저 만들 수 없다.

### 회피 1 — `@Lazy` (임시방편)

```java
@Component
class Alpha {
    private final Beta beta;
    Alpha(@Lazy Beta beta) { this.beta = beta; }   // 프록시를 먼저 주입
}
```

(`import org.springframework.context.annotation.Lazy;`를 추가한다.)

실제로 돌려 보면 `Started DemoApplication`까지 정상으로 뜬다. `Alpha`에는 진짜 `Beta` 대신 "나중에 진짜를 찾아 주는" 프록시가 먼저 들어가므로 순서 문제가 풀린다. 기동은 되지만 **설계 문제는 그대로 남는다.**

### 회피 2 — 설정으로 허용? 생성자 주입에는 안 통한다

위 `Action:` 문장이 "최후의 수단"으로 알려 주는 설정이다.

```properties
spring.main.allow-circular-references=true
```

그런데 **생성자 주입끼리의 순환은 이 설정을 켜도 기동이 실패한다.** `@Lazy`를 빼고 원래 `CycleDemo`로 되돌린 뒤, 설정을 실행 인자로 줘 본다.

```bash
./gradlew bootRun --args='--spring.main.allow-circular-references=true'
```

**실제 출력**

```text
APPLICATION FAILED TO START
...
Action:

Despite circular references being allowed, the dependency cycle between
beans could not be broken. Update your application to remove the dependency
cycle.
```

"허용은 했지만 끊을 수가 없었다"는 뜻이다. 이 설정은 **반쯤 만든 객체를 먼저 건네주는** 방식으로 순환을 푼다. 생성자 주입은 생성자가 끝나야 객체가 생기므로 건네줄 반쪽짜리 객체 자체가 없다. 이 설정이 통하는 건 아래의 필드·세터 주입뿐이다.

### 근본 해결

두 빈이 공유하는 로직을 **제3의 빈으로 분리**해 `Alpha → Gamma ← Beta` 구조로 만든다.

### 비교 — 필드 주입이면 어떻게 되나

`CycleDemo.java`의 두 클래스를 필드 주입으로 바꿔 본다.

```java
package com.example.demo.notes.lifecycle;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
class Alpha {
    @Autowired private Beta beta;
}

@Component
class Beta {
    @Autowired private Alpha alpha;
}
```

```bash
./gradlew bootRun
```

**실제 출력 — 필드 주입도 기동이 실패한다**

```text
APPLICATION FAILED TO START
...
The dependencies of some of the beans in the application context form a cycle:

┌─────┐
|  alpha (field private com.example.demo.notes.lifecycle.Beta
|         com.example.demo.notes.lifecycle.Alpha.beta)
↑     ↓
|  beta (field private com.example.demo.notes.lifecycle.Alpha
|        com.example.demo.notes.lifecycle.Beta.alpha)
└─────┘

Action:

Relying upon circular references is discouraged and they are prohibited by
default. ...
```

(`alpha (field ...)` 줄은 실제로는 한 줄이다. 폭에 맞춰 나눴다.)

Spring Boot 2.6부터 `spring.main.allow-circular-references`의 기본값이 `false`다. 그래서 **주입 방식과 상관없이 순환 참조는 기본으로 금지**되고, 필드 주입이라고 몰래 통과하지 않는다. 생성자 주입과 다른 점은 표시 방식뿐이다. 생성자 주입은 `defined in file [...]`, 필드 주입은 `(field ...)`로 어느 필드가 고리를 만드는지 짚어 준다.

필드 주입이 기동에 성공하는 건 **설정을 직접 켰을 때뿐**이다.

```bash
./gradlew bootRun --args='--spring.main.allow-circular-references=true'
```

이번에는 `Started DemoApplication`까지 뜬다. 생성자에서 서로를 요구하지 않으니, 일단 빈 껍데기로 둘 다 만들고 필드는 나중에 채워 넣을 수 있기 때문이다. 하지만 **문제가 사라진 게 아니라 숨은 것**이다. 설정 한 줄로 기본 안전장치를 끄면 필드 주입은 고리를 에러 없이 통과시키고, 생성자 주입은 그래도 막아 준다. 이것이 개념 8장에서 생성자 주입을 권장한 이유다.

> ⚠️ 확인 후 `CycleDemo.java`를 삭제한다.

---

## 실습 10 — H2 콘솔로 실제 데이터 확인 (선택)

**목표** — JPA가 만든 테이블과 `DataLoader`가 넣은 데이터를 SQL로 직접 본다.

브라우저에서 <http://localhost:8080/h2-console> 접속 후:

| 항목      | 값                   |
| --------- | -------------------- |
| JDBC URL  | `jdbc:h2:mem:demodb` |
| User Name | `sa`                 |
| Password  | (비움)               |

```sql
SELECT * FROM COFFEE;
```

`DataLoader`가 `@PostConstruct`에서 넣은 3건이 보인다.

**주의** — 인메모리 DB라 앱을 끄면 사라진다. 종료 로그에 `drop table if exists coffee cascade`가 찍히는 것이 그 증거다.

---

## 정리 — 학습용 코드 제거

`src/main/java/com/example/demo/notes/lifecycle`은 지우지 않는다. 다른 노트(배포 생명주기 노트의 기동 실험 등)도 이 코드의 출력에 기댄다.

자기 앱에 같은 실습을 따라 했다면, `application.properties`의 `# 학습용 설정` 아래 블록은 지운다.
특히 `management.endpoints.web.exposure.include`와 `management.endpoint.env.show-values=ALWAYS`는 **내부 구조와 설정값을 그대로 노출**하므로 운영 환경에 남겨두면 안 된다.

---

## 참고

- 개념 정리 → [concept.md](concept.md)
- 그림으로 보기 → [visual.html](visual.html)
