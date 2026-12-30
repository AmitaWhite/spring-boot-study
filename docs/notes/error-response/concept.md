# 예외가 HTTP 응답이 될 때 — 기본 /error · @Valid · @RestControllerAdvice · ProblemDetail

> **실무 노트** — [Spring 기초 노트](../spring-fundamentals/concept.md)의 [5절 요청 처리 흐름](../spring-fundamentals/concept.md#5-요청-처리-흐름--dispatcherservlet)과 [기초 08 예외](../basics/08-exceptions.md)가 "지금은 건너뛰어도 되는 것"으로 미룬 "`@ControllerAdvice` · 예외를 HTTP 응답으로"를 다룬다. 컨트롤러에서 던진 예외가 **어떤 상태 코드 · 어떤 본문**으로 나가는지 실제 서버에 요청해서 본다. 1년 차 추천 경로에는 없다. API 오류 응답 형식을 정할 때, 잘못된 요청에 500이 나갈 때, advice를 PR로 올리거나 리뷰할 때 본다.

수량에 0을 넣었더니 `IllegalArgumentException`이 났다. 클라이언트는 400을 받을까, 500을 받을까?
`@Valid`가 실패한 400 응답 본문에 어느 필드가 틀렸는지 들어 있을까?
`@ExceptionHandler(Exception.class)` 하나로 모든 예외를 잡았다. 없는 주소를 부르면 여전히 404일까?
JSON 목록 5,000행을 쓰다가 4,000번째 행에서 예외가 났다. 클라이언트는 무엇을 받을까?
advice에서 `log.error`를 찍고 예외를 다시 던졌다. 같은 예외가 로그에 몇 번 남을까?

모두 **예외가 응답이 되기까지 누가 무엇을 하는가**의 문제라, 컨트롤러 코드만 봐서는 답이 안 나온다. 이 노트는 실험 앱을 실제 포트에 띄우고 `HttpClient`로 요청해서, 응답의 상태 · `Content-Type` · 본문과 그동안 찍힌 로그를 그대로 적는다.

실무와의 거리: 다섯 장면 모두 API를 만들면 첫 달 안에 만난다. 가져갈 것은 넷이다. Boot가 기본으로 무엇을 숨기고 무엇을 남기는지(2 · 3절). advice 하나로 형식을 모을 때 깨지는 것(4절). advice가 닿지 않는 곳(5절). 트랜잭션 · 로그와 만나는 곳(6 · 7절).

절차와 원본 출력은 [runbook.md](runbook.md), 실험 코드는 [`src/err`](../../../src/err/java/com/example/demo/notes/err/README.md). 용어가 막히면 [용어집 Spring](../basics/glossary.md#spring)을 본다.

예제는 실험 앱 하나(`ErrApp`)다. 주소마다 일부러 다른 예외를 던지게 해 두고, 시나리오(`-Pscenario=…`)마다 같은 앱을 다른 advice · 설정으로 다시 띄워 같은 주소를 부른다. 절마다 새로 쓰는 주소 · advice · 테이블은 처음 나오는 자리에서 밝힌다. DB는 앱 안의 H2 인메모리이고, 테이블은 `member`(`id` · `email`)와 `orders`(`id` · `item`) 둘뿐이다.

> **먼저 읽으면 좋은 것**
>
> - [Spring 기초 5절 요청 처리 흐름](../spring-fundamentals/concept.md#5-요청-처리-흐름--dispatcherservlet) **(가장 중요)** — 디스패처 서블릿과 [필터 · 인터셉터의 차이](../spring-fundamentals/concept.md#filter와-interceptor의-차이). 2절의 `/error` 바퀴와 5절의 필터가 이 그림 위에 있다
> - [기초 08 3절 체크 예외와 언체크 예외](../basics/08-exceptions.md#3-체크-예외와-언체크-예외--컴파일러가-강제하느냐) — 6절이 이 구분에 기댄다
> - [실패 신호 노트 9절](../failure-signals/concept.md#9-고치기--통합-메서드에서-실패-신호를-하나로) — 실패를 업무 예외 하나로 번역했다. 4-1절이 그 예외를 HTTP 응답으로 바꾼다
>
> 서블릿 · 필터가 처음이면 [기초 07 3절 요청이 서블릿에 닿기까지](../basics/07-web.md#3-요청이-서블릿에-닿기까지)를 본다.

환경: MacBook Pro 2018(Intel i5-8259U) · macOS 15.8.3 · JDK 21.0.10(Corretto) · Spring Boot 3.5.15 · Spring Framework 6.2.19 · Spring Security 6.5.11(`sec`만) · Tomcat 10.1.55 · Jackson 2.21.4 · Hibernate Validator 8.0.3.Final · H2 2.3.232. 2026-12-25에 쟀다. 시간을 재는 실험은 없다. 시나리오마다 2 ~ 5회 돌렸고, 상태 코드 · 본문 모양 · 로그 줄 수는 매번 같았다. 회차마다 달라진 것은 `errorId` 값, `Map` 본문의 필드 순서, 검증 오류의 순서뿐이다. 버전에 따라 달라질 곳(Spring 6.1부터의 메서드 검증과 404 예외)은 본문에 적는다.

나눠 읽는 예: **1회차** 1 · 2절(`basic` · `mock`), **2회차** 3절 · 4절 · 4-1 직접 해 보기(`valid` · `advice` · `handler`), **3회차** 4-2 · 4-3 · 5절(`problem` · `order` · `outside` · `async` · `sec`), **4회차** 6 · 7 · 8절(`tx` · `log`). 매번 1절의 해당 질문부터 다시 본다.

## 목차

1. [먼저 찍어 보기](#1-먼저-찍어-보기)
2. [아무것도 안 했을 때 — Boot의 기본 응답](#2-아무것도-안-했을-때--boot의-기본-응답)
3. [`@Valid` 실패 — 본문 · 경로 변수 · `@Validated`](#3-valid-실패--본문--경로-변수--validated)
4. [`@RestControllerAdvice`로 한 형식 만들기](#4-restcontrolleradvice로-한-형식-만들기)
5. [디스패처 서블릿 밖 · 응답을 쓴 뒤 · 다른 스레드](#5-디스패처-서블릿-밖--응답을-쓴-뒤--다른-스레드)
6. [트랜잭션과 함께 — 409 응답 뒤 행은 남았나](#6-트랜잭션과-함께--409-응답-뒤-행은-남았나)
7. [찍고 다시 던지면 로그는 몇 줄인가](#7-찍고-다시-던지면-로그는-몇-줄인가)
8. [할 수 있다 · PR에서 물어볼 것](#8-할-수-있다--pr에서-물어볼-것)
9. [핵심 정리 · 지금은 건너뛰어도 되는 것](#9-핵심-정리--지금은-건너뛰어도-되는-것)

---

## 1. 먼저 찍어 보기

읽기 전에 아래 질문에 답을 적는다. 숫자 하나, 단어 하나여도 된다. 틀린 곳이 이 노트에서 가장 오래 남는다. 답은 각 절의 결과에 있고, [9절 핵심 정리](#9-핵심-정리--지금은-건너뛰어도-되는-것)에서 한 번에 맞춰 본다. 고르는 문제의 보기는 가 · 나 · 다로 적었다.

1. 컨트롤러가 `IllegalArgumentException`을 던지면 상태 코드는? 가. 400 나. 500 (2절)
2. 기본 설정에서 500 응답 본문에 예외 메시지가 들어갈까? (2절)
3. 같은 요청을 브라우저처럼 `Accept: text/html`로 보내면 본문은? 가. 같은 JSON 나. HTML 다. 빈 본문 (2절)
4. 테스트에서 MockMvc로 없는 주소를 부르면, 본문은 실제 서버와 같을까? (2-4)
5. `@Valid` 실패 400의 본문에 틀린 필드 이름이 들어갈까? (3절)
6. 클래스에 `@Validated`가 붙은 컨트롤러에서, `@Min(1)`을 붙인 경로 변수에 0을 넣으면? 가. 400 나. 500 다. 검증이 안 돼서 200 (3절)
7. `@ExceptionHandler(Exception.class)`가 있는 advice를 켜면, 없는 주소는? 가. 404 나. 500 (4절)
8. Spring Security의 `@PreAuthorize`로 거부된 요청이 `Exception` 처리기가 있는 advice를 만나면? 가. 403 나. 500 (4-1)
9. `spring.mvc.problemdetails.enabled=true` 한 줄만 켜면, 내 코드가 던진 `IllegalArgumentException`의 본문은? 가. `application/problem+json` 나. 2절의 `/error` JSON (4-2)
10. advice 둘이 각각 `RuntimeException`과 `IllegalArgumentException`을 잡는다. `RuntimeException` 쪽에 `@Order(1)`을 달았다. `IllegalArgumentException`은 누가 잡을까? 가. 더 구체적인 쪽 나. 순서가 앞선 advice (4-3)
11. 필터에서 던진 예외를 advice가 잡을까? (5절)
12. JSON 5,000행 중 4,000번째 행에서 직렬화 예외가 나면, 클라이언트가 받는 상태 코드는? (5절)
13. `@Transactional` 서비스가 던진 **체크** 업무 예외를 advice가 409로 바꾸면, 서비스가 넣은 행은 남을까? (6절)
14. `@Async` 메서드가 다른 스레드에서 던진다. 반환형이 `void`일 때와 `CompletableFuture`(반환값은 버림)일 때, 로그에 ERROR가 남을까? (5-3)
15. advice가 `log.error(…, e)`를 찍고 다시 던지면, 같은 예외가 로그에 몇 번 남을까? (7절)

---

## 2. 아무것도 안 했을 때 — Boot의 기본 응답

먼저 말 몇 개를 정한다.

- **상태 코드**: 응답의 결과 번호다. 4xx는 요청이 잘못됐다(400 잘못된 요청, 401 로그인 필요, 403 권한 없음, 404 없음, 409 충돌), 5xx는 서버가 잘못했다(500)는 뜻이다([기초 04 6-3](../basics/04-network.md#6-3-상태-코드)). 클라이언트는 4xx면 입력을 고치고, 5xx면 다시 시도하거나 장애로 본다. 지표와 알람도 대개 5xx를 센다.
- **`Content-Type`**: 응답 본문이 어떤 형식인지 알리는 헤더다([RFC 9110 8.3절](https://www.rfc-editor.org/rfc/rfc9110#section-8.3)). `application/json`, `text/html` 같은 값이다.
- **디스패처 서블릿**(`DispatcherServlet`): Spring MVC의 입구 서블릿이다([Spring Framework 6.2.19 레퍼런스 원본 "DispatcherServlet"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/web/webmvc/mvc-servlet.adoc)). 모든 요청을 받아 컨트롤러로 보내고, 컨트롤러가 던진 예외도 여기서 처리할 곳을 찾는다.

실험 앱의 컨트롤러다(`ErrApp`, 줄였다). advice도, 오류 설정도 없다.

```java
// ErrApp.java · Api 일부 (줄였다)
@GetMapping("/boom")
String boom() {
    throw new RuntimeException("결제 서버 10.0.3.7:9000 연결 실패");
}

@GetMapping("/bad")
String bad() {
    throw new IllegalArgumentException("수량은 1 이상이어야 한다");
}

@GetMapping("/sql")                        // 없는 열 secret 을 읽는다
Object sql() {
    return jdbc.queryForList(
            "SELECT secret FROM member WHERE email = ?", "a@b.c");
}

@GetMapping("/items/{id}") String item(@PathVariable long id)
@GetMapping("/search")     String search(@RequestParam String q)
@PostMapping("/items")     String create(@RequestBody ItemForm f)
```

> **예측.** 요청 일곱 개를 보낸다. `/boom`, `/bad`, `/sql`, 없는 주소 `/nope`, 닫히지 않은 JSON을 보내는 `POST /items`, 숫자 자리에 글자를 넣은 `/items/abc`, 필수 파라미터 `q`를 뺀 `/search`. 각각 400 · 404 · 500 중 무엇일까? 그리고 `/boom`의 500 응답 본문에 `10.0.3.7:9000`이 보일까?

**실험 준비** — advice도 프로필도 켜지 않은 `ErrApp`을 빈 포트에 띄운다. 먼저 앱이 읽은 `server.error.*` 설정값을 찍고, 요청을 이 순서로 보낸다. `/boom`, `/bad`, `/sql`, `/nope`, 닫히지 않은 JSON `{"name":"A","qty":`을 보내는 `POST /items`, `/items/abc`, `/search`, 마지막으로 `Accept: text/html`을 단 `/boom`이다. `/sql`이 읽는 `member` 테이블에는 `id` · `email` 두 열뿐이라 `secret` 열이 없다. 다시 돌려도 상태 코드 · 본문 모양 · 로그 줄 수가 아래와 같으면 제대로 돈 것이다(`timestamp`만 다르다).

명령을 치는 곳과 `JAVA_HOME`은 [runbook 준비](runbook.md#준비)에 있다. `-q`라 앱이 뜨는 동안 화면이 조용하다.

```bash
# ErrLab.java · basic()
./gradlew -q errLab -Pscenario=basic
```

<details>
<summary>답 펼치기</summary>

**출력 읽는 법** — 맨 위 세 줄은 앱이 읽은 `server.error.*` 설정값이다. 그 아래는 요청 하나에 한 덩어리다. 첫 줄이 보낸 요청, `→` 줄이 상태 코드와 `Content-Type` 헤더, `본문:`이 받은 본문이다(`timestamp` 값은 `…`로 가렸다). `MVC 예외`는 디스패처 서블릿이 받은 예외의 이름이다. 관찰용 리졸버 `ExceptionSpy`가 맨 앞에서 이름만 적고 처리는 하지 않으므로 응답 · 로그에는 영향이 없다. `(없음)`이면 디스패처 서블릿 밖에서 난 예외다. `로그 N줄`은 그 요청 동안 찍힌 WARN 이상 로그를 한 줄씩 요약한 것이다. 레벨 · 로거 이름의 끝 · 메시지 첫 줄(240자까지) 순이고, `[스택: …]`이 붙은 줄은 실제 콘솔에서는 스택 트레이스 전체가 찍히는 줄이다. 줄은 78칸에서 접었고, 접힌 줄은 더 깊게 들여 썼다. 이후 실험의 출력도 같은 모양이다.

아래는 출력의 일부다. 나머지 요청은 아래 표에 모았고, 전체는 [runbook ① 기본 응답 — basic](runbook.md#-기본-응답--basic)에 있다.

```text
server.error.include-message=NEVER · include-stacktrace=NEVER
server.error.include-binding-errors=NEVER · include-exception=false
server.error.whitelabel.enabled=true

GET /boom
  → 500 application/json
  본문: {"timestamp":"…","status":500,"error":"Internal Server Error",
        "path":"/boom"}
  MVC 예외: RuntimeException
  로그 1줄:
    ERROR [dispatcherServlet] | Servlet.service() for servlet
      [dispatcherServlet] in context with path [] threw exception [Request
      processing failed: java.lang.RuntimeException: 결제 서버 10.0.3.7:9000
      연결 실패] with root cause [스택: RuntimeException]

GET /boom  (Accept: text/html)
  → 500 text/html;charset=UTF-8
  본문: <html><body><h1>Whitelabel Error Page</h1><p>This application has no
        explicit mapping for /error, so you are seeing this as a
```

| 요청                         | 상태 | 디스패처 서블릿이 받은 예외               | 로그                |
| ---------------------------- | ---- | ----------------------------------------- | ------------------- |
| `/boom` (`RuntimeException`) | 500  | `RuntimeException`                        | ERROR 1줄 + 스택    |
| `/bad`                       | 500  | `IllegalArgumentException`                | ERROR 1줄 + 스택    |
| `/sql`                       | 500  | `BadSqlGrammarException`                  | ERROR 1줄 + 스택    |
| `/nope`                      | 404  | `NoResourceFoundException`                | 없음                |
| 깨진 JSON                    | 400  | `HttpMessageNotReadableException`         | WARN 1줄, 스택 없음 |
| `/items/abc`                 | 400  | `MethodArgumentTypeMismatchException`     | WARN 1줄, 스택 없음 |
| `q` 없는 `/search`           | 400  | `MissingServletRequestParameterException` | WARN 1줄, 스택 없음 |

- **`IllegalArgumentException`은 500이었다.** Spring은 이 예외를 "요청이 잘못됐다"로 보지 않는다. 메서드 인자가 잘못됐다는 뜻일 뿐, 그 인자가 요청에서 왔는지 코드의 버그인지 모르기 때문이다. 400으로 보내고 싶으면 직접 정한다. 그 방법이 [4절 `@RestControllerAdvice`로 한 형식 만들기](#4-restcontrolleradvice로-한-형식-만들기)다.
- **본문 네 칸**(`timestamp` · `status` · `error` · `path`)에 예외 메시지는 없었다. `10.0.3.7:9000`도, SQL도 안 보인다. 메시지는 로그에만 있다.
- 브라우저처럼 `text/html`을 달라고 하면 같은 오류가 **Whitelabel 오류 페이지**(HTML)로 나갔다.

</details>

### 2-1. 본문은 누가 쓰나

컨트롤러는 본문을 쓰지 않았다. 그런데 JSON 본문이 나갔다. 누가 썼을까. 요청이 지나간 길이다.

```text
GET /bad
 └ Tomcat ─ 필터 ─ 디스패처 서블릿 ─ 컨트롤러 → IllegalArgumentException
                   │ 이 예외를 아는 처리기(리졸버)가 있나?
                   │   없다 → 서블릿 밖으로 던진다
 ← Tomcat: ERROR 로그 1줄, 상태 500. 오류 페이지로 요청을 한 번 더 보낸다
     └ GET /error ─ 필터 ─ 디스패처 서블릿 ─ BasicErrorController
                                             → JSON 또는 Whitelabel HTML
```

1. 디스패처 서블릿은 예외를 받으면 **리졸버**(`HandlerExceptionResolver`)에게 차례로 묻는다([Spring Framework 6.2.19 레퍼런스 원본 "Exceptions"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/web/webmvc/mvc-servlet/exceptionhandlers.adoc)). 순서는 advice 처리기(`ExceptionHandlerExceptionResolver`) → `@ResponseStatus` 처리기(`ResponseStatusExceptionResolver`) → Spring MVC 기본 처리기(`DefaultHandlerExceptionResolver`)다(소스 [`WebMvcConfigurationSupport`](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-webmvc/src/main/java/org/springframework/web/servlet/config/annotation/WebMvcConfigurationSupport.java#L1068-L1091)).
2. 기본 처리기는 Spring MVC가 아는 예외(깨진 JSON, 타입 불일치, 빠진 파라미터, 없는 경로 등)를 400 · 404로 정하고 응답에 "오류" 표시만 한다([`sendError`](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-webmvc/src/main/java/org/springframework/web/servlet/mvc/support/DefaultHandlerExceptionResolver.java#L555-L571)). 본문은 쓰지 않는다.
3. 아무도 모르는 예외(`RuntimeException`, `IllegalArgumentException`, `BadSqlGrammarException`)는 서블릿 밖으로 나가 Tomcat이 받는다. Tomcat이 ERROR 로그를 찍고 500으로 정한다.
4. 어느 쪽이든 Tomcat은 오류 상태를 보면 **요청을 `/error`로 한 번 더 보낸다.** 이것을 오류 디스패치(포워드)라 한다(같은 문서의 "Container Error Page").
5. `/error`는 Boot가 등록한 `BasicErrorController`가 받는다. `Accept`가 `text/html`이면 Whitelabel HTML, 아니면 JSON을 쓴다([Spring Boot 3.5 문서 "Error Handling"](https://docs.spring.io/spring-boot/3.5/reference/web/servlet.html#web.servlet.spring-mvc.error-handling)).

**Spring Security를 쓰면 이 `/error` 바퀴에도 보안 체인이 돈다.** `anyRequest().authenticated()`만 두고 오류 디스패치를 열지 않은 앱에, 누구나 들어올 수 있게 연 주소(`/pub/**` 등)로 요청했다(`-Pscenario=sec`의 (a) · (b), runbook ⑪ Spring Security와 함께 — sec).

**실험 준비** — `sec` 프로필이 Security를 켠다. HTTP Basic이고 사용자는 `user`(역할 `USER`) 하나다. `/pub/**` · `/filtered/**` · `/nope`은 누구나, 나머지는 로그인해야 한다. advice는 없다. `/pub/boom`은 `RuntimeException`을 던지고, `/filtered/x`는 디스패처 서블릿 앞의 필터가 던지는 주소다(5-1에서 다시 본다). (a)는 위 설정 그대로 `/pub/boom` · `user`로 로그인한 `/pub/boom` · `/filtered/x` · `/nope`을, (b)는 `err.error-open=true`로 오류 디스패치만 누구나 들어오게 열고 `/pub/boom` · `/filtered/x`를 보낸다. 명령은 `./gradlew -q errLab -Pscenario=sec`이고, 4-1의 (c) · (d)도 같은 명령에서 이어서 나온다.

| 로그인하지 않은 요청         | `/error`가 막힘             | 오류 디스패치만 누구나 |
| ---------------------------- | --------------------------- | ---------------------- |
| 연 주소의 `RuntimeException` | **401 빈 본문** + ERROR 1줄 | 500 `/error` JSON      |
| 연 주소, 필터가 던짐         | **401 빈 본문** + ERROR 1줄 | 500 `/error` JSON      |
| 연 주소인 없는 경로 `/nope`  | **401 빈 본문**             | (재지 않음)            |

같은 500을 로그인한 사용자로 보내면 500 `/error` JSON이었다. 같은 장애인데 로그인 여부로 상태가 갈린다. 프런트는 401을 보고 로그인 화면으로 보낸다. 처방은 [Security 노트 4-1](../security-chain/concept.md#4-1-403이-401로-바뀌는-길)의 `dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()`이다.

### 2-2. `server.error.include-*`

본문에 무엇을 넣을지는 `server.error.*` 설정이 정한다. Boot 소스([`ErrorProperties`](https://github.com/spring-projects/spring-boot/blob/v3.5.15/spring-boot-project/spring-boot-autoconfigure/src/main/java/org/springframework/boot/autoconfigure/web/ErrorProperties.java#L41-L56))의 기본값과, 실행한 앱에서 읽은 값이 같았다.

| 설정                                  | 기본값  | `always`면 본문에              |
| ------------------------------------- | ------- | ------------------------------ |
| `server.error.include-message`        | `never` | `message` (예외 메시지)        |
| `server.error.include-stacktrace`     | `never` | `trace` (스택 트레이스 전체)   |
| `server.error.include-binding-errors` | `never` | `errors` (검증 실패 목록, 3절) |
| `server.error.include-exception`      | `false` | `exception` (예외 클래스 이름) |

같은 `basic` 시나리오에 `-Pargs='--server.error.include-message=always'`를 붙여 같은 요청을 보낸 결과다(runbook ①-2 include-message=always).

```text
GET /sql
  → 500 application/json
  본문: {"timestamp":"…","status":500,"error":"Internal Server Error",
        "message":"PreparedStatementCallback; bad SQL grammar [SELECT secret
        FROM member WHERE email = ?]","path":"/sql"}
```

테이블 이름과 SQL이 그대로 나갔다. `/boom`에서는 내부 주소 `10.0.3.7:9000`이 나갔다. **`always`는 개발 중 편하지만, 운영에 켜면 예외 메시지가 곧 공개 정보가 된다.** 세 번째 값 `on_param`은 요청 주소에 `?message=true` · `?trace=true` 같은 파라미터가 있으면 넣는다. 값이 `false`만 아니면 참이다(소스 [`AbstractErrorController.getBooleanParameter`](https://github.com/spring-projects/spring-boot/blob/v3.5.15/spring-boot-project/spring-boot-autoconfigure/src/main/java/org/springframework/boot/autoconfigure/web/servlet/error/AbstractErrorController.java#L115-L121)). 아무나 붙일 수 있으니 운영에서는 `always`와 같다. 사용자에게 보여 줄 문장은 업무 예외로 따로 만든다([4-1 `ResponseEntityExceptionHandler`를 상속하고, 업무 / 시스템 예외를 나눈다](#4-1-responseentityexceptionhandler를-상속하고-업무--시스템-예외를-나눈다)).

### 2-3. 상태 코드마다 로그는

2절 답 펼치기 표의 로그 열이다.

- **500은 ERROR 한 줄 + 스택**이다. 찍은 곳은 Tomcat이다(로거 이름 끝이 `[dispatcherServlet]`). 앱 코드는 아무것도 찍지 않았는데 원인이 남는다.
- **400은 WARN 한 줄, 스택 없음**이다. 기본 처리기가 `Resolved [...]`로 찍는다. 처리기 생성자가 경고 로거를 켠다(소스 [`DefaultHandlerExceptionResolver`](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-webmvc/src/main/java/org/springframework/web/servlet/mvc/support/DefaultHandlerExceptionResolver.java#L173-L176)).
- **404는 아무것도 없다.** 같은 처리기가 없는 경로(`NoHandlerFoundException` · `NoResourceFoundException`)만은 DEBUG로 낮춰 찍는다([소스](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-webmvc/src/main/java/org/springframework/web/servlet/mvc/support/DefaultHandlerExceptionResolver.java#L698-L707)). 다만 `NoHandlerFoundException`은 처리 메서드가 따로 `PageNotFound` 로거에 WARN을 남긴다([소스](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-webmvc/src/main/java/org/springframework/web/servlet/mvc/support/DefaultHandlerExceptionResolver.java#L456-L460)). 이 실험의 없는 주소는 `NoResourceFoundException`이라 그 WARN도 없었다. 취약점 스캐너가 아무 주소나 두드려도 로그가 차지 않게 한 것으로 보인다(추론).

Spring 6.1부터 없는 주소는 `NoResourceFoundException`이 된다([Spring Framework 6.1 릴리스 노트](https://github.com/spring-projects/spring-framework/wiki/Spring-Framework-6.1-Release-Notes), 이 노트는 6.2.19). 정적 리소스 처리기가 마지막에 받아 "그런 파일 없음"으로 던지기 때문이다. [4절](#4-restcontrolleradvice로-한-형식-만들기)의 `Exception` 처리기는 이 예외까지 잡아 404를 500으로 바꾼다.

### 2-4. MockMvc로 같은 요청을 보내면

컨트롤러 테스트에 흔히 쓰는 **MockMvc**는 서블릿 컨테이너 없이 디스패처 서블릿만 부른다([Spring Framework 6.2.19 레퍼런스 원본 "MockMvc Overview"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/testing/mockmvc/overview.adoc)). 같은 앱에 같은 요청을 실제 HTTP와 MockMvc로 보냈다.

**실험 준비** — advice 없는 같은 앱을 띄우고 `/bad` · `/nope` · `/items/abc`를 하나씩, 실제 HTTP로 한 번, MockMvc(`Accept: application/json`)로 한 번 보낸다. `MockMvc` 덩어리의 `→` 줄은 `perform()` 결과의 상태와 `Content-Type`, `errorMessage`는 `sendError`에 실린 문장, `resolvedException`은 그 요청을 처리한 리졸버가 받은 예외다. 같은 요청인데 두 덩어리가 다르면 그 차이가 MockMvc의 차이다.

```bash
# ErrLab.java · mock()
./gradlew -q errLab -Pscenario=mock
```

<details>
<summary>결과 펼치기</summary>

출력의 일부다(runbook ①-3 MockMvc와 비교 — mock).

```text
MockMvc GET /bad
  perform 이 예외를 던졌다: ServletException: Request processing failed:
    java.lang.IllegalArgumentException: 수량은 1 이상이어야 한다

GET /nope
  → 404 application/json
  본문: {"timestamp":"…","status":404,"error":"Not Found","path":"/nope"}

MockMvc GET /nope
  → 404 null
  본문: (비어 있음)
  errorMessage: No static resource nope. · resolvedException:
    NoResourceFoundException
```

`/items/abc`도 `/nope`과 같았다. MockMvc는 400, `Content-Type` 없음(`null`), 본문은 비어 있다.

</details>

- MockMvc에서 **처리되지 않은 예외는 `perform()`이 `ServletException`으로 감싸 던진다**(원인이 내 예외). 500 응답이 아니다.
- 4xx는 상태 코드만 맞고 **본문이 비어 있다.** `sendError`는 "오류"라고 표시만 하고, 본문은 `/error` 바퀴가 쓰는데 MockMvc에는 그 바퀴(오류 디스패치)가 없다(["MockMvc vs End-to-End Tests"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/testing/mockmvc/vs-end-to-end-integration-tests.adoc)).
- 그래서 "오류 응답 본문"을 MockMvc로 확인할 수 있는 것은 **advice가 직접 쓴 응답뿐**이다. `/error`가 만드는 본문은 이 노트의 실험처럼 실제 포트에 띄우고 HTTP로 불러야 보인다.

---

## 3. `@Valid` 실패 — 본문 · 경로 변수 · `@Validated`

**Bean Validation**은 필드에 `@NotBlank` · `@Email` · `@Min` 같은 제약을 붙이고 검사하는 자바 표준이다([Jakarta Bean Validation 3.0](https://jakarta.ee/specifications/bean-validation/3.0/), `jakarta.validation`). 구현체는 Hibernate Validator다. Spring Boot에서는 `spring-boot-starter-validation`을 넣어야 동작한다([Spring Boot 3.5 문서 "Validation"](https://docs.spring.io/spring-boot/3.5/reference/io/validation.html)). 이 노트를 위해 이 의존성을 실험 소스 세트에만 받았다.

예제가 회원 가입으로 바뀐다. 제약을 붙일 입력이 필요해서다. 같은 `ErrApp` 안에 입력 레코드 `MemberForm`과 컨트롤러 둘을 더 두었다. 두 컨트롤러는 클래스의 `@Validated` 하나만 다르고, 그쪽 주소는 `/v`로 시작한다.

```java
// ErrApp.java · MemberForm · MemberApi · ValidatedMemberApi 일부
public record MemberForm(@NotBlank String name,
                         @NotBlank @Email String email,
                         @Min(1) int age) {}

@RestController
class MemberApi {
    @PostMapping("/members")
    String join(@RequestBody @Valid MemberForm f) { … }

    @GetMapping("/members/{id}")
    String get(@PathVariable @Min(1) long id) { … }
}

@RestController
@Validated                         // ← 이것 하나만 다르다
@RequestMapping("/v")
class ValidatedMemberApi { /* 같은 두 메서드 */ }
```

> **예측.** `POST /members`에 `{"name":"","email":"not-an-email","age":0}`을 보낸다. 400의 본문에 `name` · `email` · `age`가 들어 있을까? 그리고 `GET /members/0`과 `GET /v/members/0`의 상태는? 가. 둘 다 400 나. `@Validated` 쪽만 500 다. `@Validated`가 없는 쪽은 검사를 안 해서 200

**실험 준비** — advice 없이 띄워 `POST /members`(위 본문), `/members/0`, `/members?size=0`을 보내고, 같은 셋을 `/v` 쪽으로(`/v/members/0`, `/v/members?size=0`, `POST /v/members`) 보낸다. 그다음 `server.error.include-binding-errors=always`로 앱을 다시 띄워 `POST /members` · `/members/0`을 한 번 더 보낸다(3-1의 `errors` 본문). 검증 오류의 순서는 회차마다 달랐다.

```bash
# ErrLab.java · valid()
./gradlew -q errLab -Pscenario=valid
```

<details>
<summary>답 펼치기</summary>

출력의 일부다(runbook ② @Valid — valid, WARN 줄은 첫 줄만 남겼다). 로그 요약은 240자에서 잘린다. 전체 줄은 `-Pargs='--logging.threshold.console=WARN'`을 붙여 콘솔로 본다.

```text
POST /members  본문 {"name":"","email":"not-an-email","age":0}
  → 400 application/json
  본문: {"timestamp":"…","status":400,"error":"Bad Request","path":"/members"}
  MVC 예외: MethodArgumentNotValidException
  로그 1줄:
    WARN  DefaultHandlerExceptionResolver | Resolved

GET /members/0
  → 400 application/json
  본문: {"timestamp":"…","status":400,"error":"Bad Request",
        "path":"/members/0"}
  MVC 예외: HandlerMethodValidationException
  로그: 없음

---- 클래스에 @Validated 가 붙은 컨트롤러 ----
GET /v/members/0
  → 500 application/json
  본문: {"timestamp":"…","status":500,"error":"Internal Server Error",
        "path":"/v/members/0"}
  MVC 예외: ConstraintViolationException
  로그 1줄:
    ERROR [dispatcherServlet] | Servlet.service() for servlet
      [dispatcherServlet] in context with path [] threw exception [Request
      processing failed: jakarta.validation.ConstraintViolationException:
      get.id: must be greater than or equal to 1] with root cause [스택:
      ConstraintViolationException]
```

쿼리 파라미터(`/members?size=0`, `@Min(1) @Max(100)`)도 경로 변수와 같았다. `@Validated`가 없으면 400, 있으면 500. `POST /v/members`는 `@Validated`가 있어도 400(`MethodArgumentNotValidException`)이었다.

</details>

### 3-1. 틀린 필드는 어디에 남나

기본 400 본문에는 필드 이름이 없었다. 콘솔로 본 WARN 줄 전체에는 필드 셋과 거부된 값이 다 있었다.

```text
with 3 errors: [Field error in object 'memberForm' on field 'email':
rejected value [not-an-email]; codes [Email.memberForm.email,Email.email,…
```

(한 줄인데 접었다.) **제약에 걸린 필드는 사용자가 보낸 값이 로그에 남는다.** 이 줄은 오류마다 `FieldError.toString()`을 잇고, 그 안에 `rejected value [값]`이 들어간다(소스). 비밀번호 필드에 제약을 걸면 그 값도 찍힌다. 통과한 필드는 남지 않는다.

`server.error.include-binding-errors=always`를 주면 본문에 `errors`가 생긴다.

```text
  본문: {"timestamp":"…","status":400,"error":"Bad Request",
        "errors":[{"objectName":"memberForm","field":"age","rejectedValue":0,
        "codes":["Min.memberForm.age","Min.age","Min.int","Min"],
        "arguments":[{"codes":["memberForm.age","age"],"arguments":null,
        "defaultMessage":"age","code":"age"},1],"defaultMessage":"…
```

필드 하나에 `objectName` · `codes` · `arguments`까지 붙은 Spring 내부 구조다. 클라이언트가 쓰기 좋은 모양이 아니다. 필드 목록은 advice에서 `{field, message}` 목록으로 직접 만든다([4-1 `ResponseEntityExceptionHandler`를 상속하고, 업무 / 시스템 예외를 나눈다](#4-1-responseentityexceptionhandler를-상속하고-업무--시스템-예외를-나눈다)).

> 제약을 직접 만들 때(`@Phone` · 비밀번호 확인 · 이메일 중복)는 실무 노트 [검증 규칙을 직접 만들 때](../validation-custom/concept.md)로 간다. 클래스에 붙인 제약의 위반은 필드 오류가 아니라서 4-1의 advice가 만드는 `errors`에서 빠진다([그 노트 4절 필드 둘을 같이 보는 규칙](../validation-custom/concept.md#4-필드-둘을-같이-보는-규칙--클래스-레벨-제약)).

### 3-2. 경로 변수 검사 — Spring 6.1의 메서드 검증

`@PathVariable @Min(1)`은 Spring 6.1부터 Spring MVC가 인자를 만든 뒤, 컨트롤러를 부르기 전에 검사한다(**메서드 검증**, [Spring Framework 6.2.19 레퍼런스 원본 "Validation"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/web/webmvc/mvc-controller/ann-validation.adoc)). 실패하면 `HandlerMethodValidationException`, 400이다.

이 400은 **로그가 한 줄도 없었다.** 이 예외는 `ResponseStatusException`의 자식이다. 그래서 기본 처리기보다 앞선 `@ResponseStatus` 처리기가 받는다. 이 처리기는 경고 로거를 켜지 않는다(소스 [`HandlerMethodValidationException`](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-web/src/main/java/org/springframework/web/method/annotation/HandlerMethodValidationException.java#L56) · [`ResponseStatusExceptionResolver`](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-webmvc/src/main/java/org/springframework/web/servlet/mvc/annotation/ResponseStatusExceptionResolver.java)). 같은 "검증 실패 400"인데 본문 검증은 WARN이 남고 경로 변수 검증은 아무것도 안 남는다.

### 3-3. `@Validated`를 붙이면

클래스에 `@Validated`가 있으면 Spring은 그 빈을 **AOP [프록시](../basics/glossary.md#spring)**로 감싸 메서드를 부를 때 검사한다(`MethodValidationPostProcessor`, [Spring Framework 6.2.19 레퍼런스 원본 "Spring-driven Method Validation"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/core/validation/beanvalidation.adoc)). 프록시가 던지는 것은 Bean Validation 표준 예외 `ConstraintViolationException`이다. Spring MVC의 리졸버 셋 중 아무도 이 예외를 모른다. 그래서 2절 기본 응답의 `RuntimeException`(`/boom`)과 똑같이 500 + ERROR가 됐다.

6.1의 내장 메서드 검증은 클래스에 `@Validated`가 있으면 **꺼진다.** 같은 인자를 두 번 검사하지 않으려고 프록시에 맡긴다(소스 [`HandlerMethod`의 주석](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-web/src/main/java/org/springframework/web/method/HandlerMethod.java#L270-L281)). 6.1 이전에는 경로 변수 검증이 프록시로만 됐기 때문에, 오래된 컨트롤러에는 클래스 `@Validated`가 흔하다([Spring Framework 6.1 릴리스 노트](https://github.com/spring-projects/spring-framework/wiki/Spring-Framework-6.1-Release-Notes) 기준).

`@RequestBody @Valid`는 `@Validated`가 있어도 400이었다. 본문 검사는 프록시가 아니라 인자를 만드는 단계(argument resolver)에서 먼저 일어나기 때문이다(같은 `HandlerMethod` 주석). 고치는 길은 둘이다. 컨트롤러 클래스의 `@Validated`를 지운다(6.1 이상, 먼저 할 일). 지울 수 없으면 advice에서 `ConstraintViolationException`을 400으로 바꾼다([4-1](#4-1-responseentityexceptionhandler를-상속하고-업무--시스템-예외를-나눈다)의 `violation` 처리기). 다만 이 예외는 서비스 계층의 `@Validated` 빈이나 JPA 엔티티 검증에서도 나므로, 서버 쪽 실패까지 400으로 숨기지 않는지 본다(재지 않았다).

---

## 4. `@RestControllerAdvice`로 한 형식 만들기

`@RestControllerAdvice`는 모든 컨트롤러에 공통으로 붙는 예외 처리기 모음이다(`@ControllerAdvice` + `@ResponseBody`, [Spring Framework 6.2.19 레퍼런스 원본 "Controller Advice"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/web/webmvc/mvc-controller/ann-advice.adoc) · [Spring 기초 6절](../spring-fundamentals/concept.md#조합-공식)). 안의 `@ExceptionHandler(타입)` 메서드가 그 타입의 예외를 받아 응답을 만든다. 2-1 본문은 누가 쓰나에서 본 리졸버 순서에서 맨 앞이다.

예제는 다시 2절의 `ErrApp` 주소다. 여기에 업무 예외 하나를 더한다. `BusinessException`은 `code`(클라이언트가 가를 값)와 사용자에게 보여도 되는 메시지를 담은 언체크 예외이고, `/sold-out`이 `BusinessException("SOLD_OUT", "재고가 없다")`를 던진다.

흔한 첫 시도다(`Advices.NaiveAdvice`, 프로필 `naive`).

```java
// Advices.java · NaiveAdvice 일부
@RestControllerAdvice
class NaiveAdvice {
    @ExceptionHandler(BusinessException.class)          // 업무 예외 → 400
    ResponseEntity<Map<String, Object>> business(BusinessException e) {
        return ResponseEntity.badRequest()
                .body(Map.of("code", e.code, "message", e.getMessage()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)  // → 400 + 필드
    ResponseEntity<Map<String, Object>> invalid(…) { … }

    @ExceptionHandler(Exception.class)                  // 나머지 전부 → 500
    ResponseEntity<Map<String, Object>> all(Exception e) {
        return ResponseEntity.status(500).body(Map.of(
                "code", "ERROR", "message", String.valueOf(e.getMessage())));
    }
}
```

> **예측.** 이 advice를 켜고 2절의 요청을 다시 보낸다. 없는 주소 `/nope`과 `q`를 뺀 `/search`는 몇이 될까? 가. 2절 그대로 404 · 400 나. 둘 다 500. 그리고 `/sql`의 500은 로그에 몇 줄 남을까?

**실험 준비** — 프로필 `naive`로 `NaiveAdvice`만 켜고 요청 여덟 개를 보낸다. `/sold-out`, `POST /members`(3절의 틀린 본문), `/bad`, `/sql`, `/nope`, `/items/abc`, `/search`, 깨진 JSON `POST /items` 순이다. 2절(advice 없음)의 같은 요청과 상태 · 로그 줄 수를 나란히 놓고 본다.

```bash
# ErrLab.java · advice()
./gradlew -q errLab -Pscenario=advice
```

<details>
<summary>답 펼치기</summary>

출력의 일부다(runbook ③ 흔한 첫 advice — advice). `Map`으로 만든 본문은 필드 순서가 회차마다 바뀌었다.

```text
GET /sql
  → 500 application/json
  본문: {"message":"PreparedStatementCallback; bad SQL grammar [SELECT secret
        FROM member WHERE email = ?]","code":"ERROR"}
  MVC 예외: BadSqlGrammarException
  로그: 없음

GET /nope
  → 500 application/json
  본문: {"message":"No static resource nope.","code":"ERROR"}
  MVC 예외: NoResourceFoundException
  로그: 없음
```

업무 예외 `/sold-out`과 `@Valid` 실패는 의도대로 400이었다. `/search` · `/items/abc` · 깨진 JSON은 500이었다. 이 시나리오의 요청 여덟 개 모두 로그가 **0줄**이었다.

</details>

`Exception` 처리기가 세 가지를 망가뜨렸다.

1. **4xx가 500이 됐다.** advice 처리기는 리졸버 순서의 맨 앞이다. `NoResourceFoundException` · `MissingServletRequestParameterException`도 `Exception`의 자식이니, Spring MVC 기본 처리기가 보기 전에 `all`이 먼저 잡았다. 클라이언트는 자기 잘못을 서버 장애로 알고, 5xx 지표가 오른다.
2. **SQL이 새었다.** `e.getMessage()`를 그대로 실었다. 2-2 `server.error.include-*`에서 본 `include-message=always`와 같은 결과다.
3. **로그가 사라졌다.** 2절(advice 없음)에서는 Tomcat이 500을 ERROR + 스택으로 남겼다. 이제는 advice가 응답을 만들어 예외가 Tomcat까지 가지 않는다. advice가 안 찍으면 **아무도 안 찍는다.**

### 4-1. `ResponseEntityExceptionHandler`를 상속하고, 업무 / 시스템 예외를 나눈다

Spring은 MVC 예외를 원래 상태 코드로 바꿔 주는 advice 부모 클래스 `ResponseEntityExceptionHandler`를 준다([Spring Framework 6.2.19 레퍼런스 원본 "Error Responses"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/web/webmvc/mvc-ann-rest-exceptions.adoc)). 상속하면 깨진 JSON · 타입 불일치 · 없는 주소 같은 예외를 부모가 먼저 처리한다. 본문은 **ProblemDetail**(HTTP 오류 본문의 표준 모양. 칸 구성은 [4-2 ProblemDetail](#4-2-problemdetail과-springmvcproblemdetailsenabled)에서 본다)이다. 나머지는 둘로 나눈다(`Advices.ApiErrors`, 프로필 `handler`, 줄였다).

```java
// Advices.java · ApiErrors 일부 (줄였다)
@RestControllerAdvice
class ApiErrors extends ResponseEntityExceptionHandler {

    /** 업무 예외: 보여도 되는 메시지와 code. 정상적인 거절이라 안 찍는다 */
    @ExceptionHandler(BusinessException.class)
    ProblemDetail business(BusinessException e) {
        return problem(HttpStatus.CONFLICT, e.code, e.getMessage());
    }

    /** @Validated 프록시가 던지는 것(3-3) → 400 + errors */
    @ExceptionHandler(ConstraintViolationException.class)
    ProblemDetail violation(ConstraintViolationException e) { … }

    /** Security 의 거부 · 인증 실패는 다시 던진다 → Security 가 403 · 401 */
    @ExceptionHandler({AccessDeniedException.class,
                       AuthenticationException.class})
    void security(Exception e) throws Exception { throw e; }

    /** 시스템 예외: 내부 메시지는 싣지 않는다. 원인째 한 번 찍는다 */
    @ExceptionHandler(Exception.class)
    ProblemDetail unknown(Exception e, HttpServletResponse res)
            throws Exception {
        ResponseStatus rs = AnnotatedElementUtils.findMergedAnnotation(
                e.getClass(), ResponseStatus.class);
        if (rs != null) return problem(rs.code(), …);   // 그 상태로
        if (res.isCommitted()) throw e;                // 5-2
        String errorId = UUID.randomUUID().toString().substring(0, 8);
        log.error("처리하지 못한 예외 errorId={}", errorId, e);
        ProblemDetail p = problem(HttpStatus.INTERNAL_SERVER_ERROR,
                "INTERNAL", "서버 오류. 문의할 때 errorId를 알려 준다");
        p.setProperty("errorId", errorId);
        return p;
    }

    /** 부모가 처리하는 @Valid 본문 실패: errors 를 {field, message} 목록으로 */
    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(…) { … }

    /** 부모가 처리한 예외도 5xx 면 errorId 를 붙여 원인째 한 번 찍는다 */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(…) { … }
}
```

**실험 준비** — 프로필 `handler`로 `ApiErrors`만 켜고 요청 열네 개를 보낸다. 2 · 3 · 4절에서 본 요청 열 개(`/sold-out` · `POST /members` · `/v/members/0` · `/members/0` · `/nope` · `/items/abc` · `/search` · 깨진 JSON · `/bad` · `/sql`), `Accept-Language: ko-KR`을 단 `POST /members`, 그리고 새 주소 셋이다. `/rs-annot`은 `@ResponseStatus(NOT_FOUND)`를 단 예외 `MemberNotFound`를, `/rs-ex`는 `ResponseStatusException(NOT_FOUND, "회원 없음")`을 던진다. `/mpv/1`은 경로에는 `{id}`, 인자에는 `@PathVariable("other")`라고 이름을 잘못 쓴 매핑이다. `errorId`는 회차마다 다르다.

```bash
# ErrLab.java · handler()
./gradlew -q errLab -Pscenario=handler
```

<details>
<summary>결과 펼치기</summary>

모든 응답의 `Content-Type`이 `application/problem+json`이었다. 본문의 `"type":"about:blank"`와 `"instance"`는 뺐다(runbook ④ ResponseEntityExceptionHandler 상속 — handler).

| 요청                                           | 상태      | 본문 (줄임)                                                           | 로그             |
| ---------------------------------------------- | --------- | --------------------------------------------------------------------- | ---------------- |
| `/sold-out` (업무 예외)                        | 409       | `"detail":"재고가 없다","code":"SOLD_OUT"`                            | 없음             |
| `POST /members` (`@Valid`)                     | 400       | `"code":"INVALID","errors":[{"field":"age","message":"must be …"},…]` | 없음             |
| 같은 요청 + `Accept-Language: ko-KR`           | 400       | `"errors":[{"field":"age","message":"1 이상이어야 합니다"},…]`        | 없음             |
| `/v/members/0`                                 | 400       | `"code":"INVALID","errors":[{"field":"id",…}]`                        | 없음             |
| `/members/0`                                   | 400       | `"detail":"Validation failure"` — `code` 없음                         | 없음             |
| `/nope` · `/items/abc` · `/search` · 깨진 JSON | 404 · 400 | `"detail":"No static resource nope."` 등, `code` 없음                 | 없음             |
| `/bad` · `/sql`                                | 500       | `"detail":"서버 오류. 문의할 때 errorId를 알려 준다","errorId":"…"`   | ERROR 1줄 + 스택 |
| `/rs-annot` (`@ResponseStatus` 예외)           | 404       | `"detail":"Not Found","code":"NOT_FOUND"`                             | 없음             |
| `/rs-ex` (`ResponseStatusException`)           | 404       | `"detail":"회원 없음"`                                                | 없음             |
| `/mpv/1` (경로 변수 이름 오타)                 | 500       | `"detail":"Required path variable 'other' is not present.","errorId"` | ERROR 1줄 + 스택 |

</details>

- MVC 예외는 원래 상태(404 · 400)로 돌아왔다. SQL은 사라졌고, 로그에는 `errorId`와 함께 원인(`BadSqlGrammarException ← JdbcSQLSyntaxErrorException`)이 남았다. 사용자가 `errorId`를 알려 주면 로그에서 그 줄을 찾는다.
- **`errors`는 `{field, message}` 객체 목록이다.** 프런트가 입력칸마다 붙일 수 있다. `"age: must be …"` 같은 문자열이면 쪼개 써야 한다.
- **검증 메시지의 언어는 요청의 `Accept-Language`가 정했다.** 헤더 없이 보내면 영어, `ko-KR`이면 Hibernate Validator의 한국어 문장이었다. 브라우저와 Postman · 테스트가 다른 문장을 받는다. 화면 문구를 서버 메시지에 맡길지, `code`로 프런트가 정할지 먼저 정한다.
- **아직 한 형식이 아니다.** `/members/0`(3-2 경로 변수 검사에서 본 `HandlerMethodValidationException`)은 부모의 기본 처리로 나가서 `code`도 필드 목록도 없다(아래 직접 해 보기).
- **`@ResponseStatus`를 단 예외는 `unknown`이 그 상태를 읽어서 404가 됐다.** 이 두 줄이 없으면 `Exception` 처리기가 먼저 잡아 500이 된다. 2-1에서 본 두 번째 리졸버(`@ResponseStatus` 처리기)까지 가지 못하기 때문이다(검토에서 잰 결과). `ResponseStatusException`은 부모가 처리해서 원래 404다.
- **부모가 5xx로 처리하는 예외도 있다.** 경로 변수 이름 오타(`/mpv/1`)는 `MissingPathVariableException` 500이다. 부모는 이 예외를 찍지 않는다. 부모가 WARN으로 찍는 것은 커밋된 응답의 경고와 405(`HttpRequestMethodNotSupportedException`)뿐이다(소스 [`handleExceptionInternal`](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-webmvc/src/main/java/org/springframework/web/servlet/mvc/method/annotation/ResponseEntityExceptionHandler.java#L641-L663) · [`handleHttpRequestMethodNotSupported`](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-webmvc/src/main/java/org/springframework/web/servlet/mvc/method/annotation/ResponseEntityExceptionHandler.java#L225-L231)). 그래서 `handleExceptionInternal`을 오버라이드해 5xx만 찍었다. 응답을 쓰다 실패한 예외(5-2의 20행 실패)도 이 한 곳에서 잡혀 ERROR 한 줄이 된다([5-2 응답 커밋 전과 뒤](#5-2-응답-커밋-전과-뒤)).
- **4xx의 WARN이 사라졌다(405 빼고).** 부모가 처리하면 2-3 상태 코드마다 로그는에서 본 기본 처리기의 WARN도 없다. 잘못된 요청이 얼마나 오는지는 로그 대신 지표(상태 코드별 요청 수)로 본다.

**Spring Security와 함께면.** `@PreAuthorize`(메서드 보안)는 컨트롤러 프록시에서 거부 예외([`AuthorizationDeniedException`](https://docs.spring.io/spring-security/reference/6.5/api/java/org/springframework/security/authorization/AuthorizationDeniedException.html), `AccessDeniedException`의 자식)를 던진다. 디스패처 서블릿 **안**에서 나므로 advice가 먼저 본다. 부모 클래스의 [처리 목록](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-webmvc/src/main/java/org/springframework/web/servlet/mvc/method/annotation/ResponseEntityExceptionHandler.java#L118-L139)에는 이 예외가 없다.

```bash
# ErrLab.java · sec()
./gradlew -q errLab -Pscenario=sec
```

`-Pscenario=sec`의 (c) · (d)다(runbook ⑪ Spring Security와 함께 — sec). `ROLE_USER`인 `user`로 `@PreAuthorize("hasRole('ADMIN')")` 주소를 불렀다.

**실험 준비** — Security 설정은 2-1과 같고, 이번에는 `handler` 프로필로 `ApiErrors`를 켠다. `/admin`이 `@PreAuthorize("hasRole('ADMIN')")`를 단 주소다. (c)는 `err.sec-rethrow=off`로 `security` 처리기가 다시 던지지 않고 `unknown`에 넘기게 한 것이고, (d)는 위 코드 그대로다.

| `ApiErrors`                   | `GET /admin` (user 로그인)       | 로그             |
| ----------------------------- | -------------------------------- | ---------------- |
| (c) Security 예외 처리기를 끔 | **500** ProblemDetail, `errorId` | ERROR 1줄 + 스택 |
| (d) 위 코드 그대로(다시 던짐) | 403 `/error` JSON                | 없음             |

`security` 처리기가 없으면 권한 거부가 전부 500 + ERROR가 되어 장애 알람이 찬다. 다시 던지면 Security의 `ExceptionTranslationFilter`가 403(로그인 안 했으면 401)을 쓴다([Spring Security 6.5 "Handling Security Exceptions"](https://docs.spring.io/spring-security/reference/6.5/servlet/architecture.html#servlet-exceptiontranslationfilter)). 본문은 `/error` 모양이다.

> **직접 해 보기.** `ApiErrors`에 `handleHandlerMethodValidationException`을 오버라이드해서 `/members/0`도 `"code":"INVALID","errors":[{"field":"id","message":"must be greater than or equal to 1"}]`로 나가게 한다. 힌트: `e.getParameterValidationResults()`의 각 결과에서 `getMethodParameter().getParameterName()`과 `getResolvableErrors()`의 `getDefaultMessage()`를 꺼내 `FieldErr`를 만든다. 확인 기준: `-Pscenario=handler`의 `/members/0` 줄의 `errors`가 바로 위 `/v/members/0` 줄과 같은 모양이면 끝이다. 이 답으로 실제로 그 본문이 나오는 것을 확인했다(runbook ④ ResponseEntityExceptionHandler 상속 — handler의 끝). 끝나면 `git restore`로 되돌린다.
>
> `violation`처럼 `@ExceptionHandler(HandlerMethodValidationException.class)` 메서드를 새로 달면 앱이 뜨지 않는다. `앱 시작 실패: IllegalStateException: Ambiguous @ExceptionHandler method mapped for …`가 찍힌다. 부모가 이미 같은 예외를 `@ExceptionHandler`로 잡고 있어서 한 advice 안에 처리기가 둘이 되기 때문이다. 그래서 오버라이드한다.

### 4-2. ProblemDetail과 `spring.mvc.problemdetails.enabled`

**ProblemDetail**은 HTTP API 오류 본문의 표준 모양([RFC 9457](https://www.rfc-editor.org/rfc/rfc9457), 이전 RFC 7807)이다. `type` · `title` · `status` · `detail` · `instance` 다섯 칸([3.1절](https://www.rfc-editor.org/rfc/rfc9457#section-3.1))에 필요한 칸(`code`, `errors`)을 더한다. `Content-Type`은 보통 `application/problem+json`이다([3절](https://www.rfc-editor.org/rfc/rfc9457#section-3)). 다만 응답을 쓰다 실패하면([5-2 응답 커밋 전과 뒤](#5-2-응답-커밋-전과-뒤)의 20행 실패) 본문은 ProblemDetail인데 헤더는 `application/json`으로 남았다. **`Content-Type`으로 오류를 가르는 클라이언트는 그 500을 놓친다.**

advice를 직접 만들지 않고 설정 한 줄로 켤 수도 있다. 기본값은 `false`다(실행한 앱에서 읽었다, [Boot 3.5 속성 목록](https://docs.spring.io/spring-boot/3.5/appendix/application-properties/index.html#application-properties.web.spring.mvc.problemdetails.enabled)). `true`면 Boot가 `ResponseEntityExceptionHandler`를 상속한 advice 하나를 **순서 0**(`@Order(0)`)으로 대신 등록한다. 내 `ResponseEntityExceptionHandler`가 이미 있으면 등록하지 않는다(소스 [`WebMvcAutoConfiguration`](https://github.com/spring-projects/spring-boot/blob/v3.5.15/spring-boot-project/spring-boot-autoconfigure/src/main/java/org/springframework/boot/autoconfigure/web/servlet/WebMvcAutoConfiguration.java#L673-L684)).

**실험 준비** — advice 없이 `spring.mvc.problemdetails.enabled=true`만 주고 띄워 `/nope` · `/items/abc` · `POST /members` · `/v/members/0` · `/bad`를 보낸다. 끝에 설정 없이 한 번 더 띄워 기본값을 읽는다.

```bash
# ErrLab.java · problem()
./gradlew -q errLab -Pscenario=problem
```

<details>
<summary>결과 펼치기</summary>

runbook ⑤ problemdetails 설정 — problem. 한 요청을 한 줄로 모았다.

| 요청                   | 상태 · `Content-Type`                | 본문                                  |
| ---------------------- | ------------------------------------ | ------------------------------------- |
| `/nope` · `/items/abc` | 404 · 400 `application/problem+json` | ProblemDetail                         |
| `POST /members`        | 400 `application/problem+json`       | `"detail":"Invalid request content."` |
| `/v/members/0`         | 500 `application/json`               | 2절의 `/error` 본문                   |
| `/bad`                 | 500 `application/json`               | 2절의 `/error` 본문                   |

</details>

MVC 예외는 problem+json이 됐다. 그런데 `ConstraintViolationException`과 내 예외는 여전히 2절의 `/error` JSON으로 나갔다. **설정만으로는 형식이 하나로 모이지 않는다.**

설정을 켠 채로 **상속하지 않은** advice(4절의 `NaiveAdvice`)를 같이 두면 더 꼬인다. Boot의 advice가 순서 0으로 앞에 서서(advice가 둘이면 순서가 앞선 쪽이 먼저 본다, [4-3](#4-3-처리기-둘이-같은-예외를-잡을-수-있으면)) `NaiveAdvice`의 `@Valid` 처리기는 불리지 않았다. `POST /members`는 Boot의 problem+json, `/sold-out` · `/sql`은 `NaiveAdvice`의 `Map`으로 나갔다(runbook ⑤-2 설정을 켜고 상속하지 않은 advice와 함께. `-Pscenario=advice`에 `-Pargs='--spring.mvc.problemdetails.enabled=true'`를 붙였다). 설정과 직접 만든 advice 중 하나만 쓴다. 직접 만들면 4-1처럼 상속한다.

**클라이언트는 어떻게 읽나.** 이 노트에서만 프런트가 받는 모양이 다섯 가지 나왔다. advice의 problem+json(`code` 있음), 부모의 problem+json(`code` 없음, 4-1 `/members/0`), `/error` JSON([5-1](#5-1-필터가-던지면) 필터), 빈 본문 401(2-1 Security), 200 + 잘리거나 섞인 본문([5-2](#5-2-응답-커밋-전과-뒤)). 그래서 규칙은 하나다. 상태 코드로 먼저 가르고, 본문은 JSON일 때만 읽고, `code`가 없으면 상태별 기본 문구를 쓴다. `detail` · `message`를 화면에 그대로 띄우지 않는다(`/items/abc`처럼 사용자 입력이 되돌아오기도 한다).

### 4-3. 처리기 둘이 같은 예외를 잡을 수 있으면

`IllegalArgumentException`은 `RuntimeException`의 자식이다. 둘 다 받을 수 있는 처리기가 있으면 누가 받을까(`-Pscenario=order`, 전체 출력은 [runbook ⑥ 처리기 순서 — order](runbook.md#-처리기-순서--order)).

예제 advice가 바뀐다. 처리 순서만 보려고, 본문에 처리기 이름만 문자열로 쓰는 작은 advice를 따로 만들었다. `OneAdvice`는 한 클래스에 `RuntimeException` 처리기 `runtime`(500)과 `IllegalArgumentException` 처리기 `iae`(400)를 둘 다 둔다. `RuntimeAdvice`(`runtime`, 500)와 `IaeAdvice`(`iae`, 400)는 하나씩 나눠 가진다.

**실험 준비** — (a) `OneAdvice`만 켜고 `/bad` · `/boom`, (b) `RuntimeAdvice` 순서 1 · `IaeAdvice` 순서 2, (c) 그 반대, (d) 순서를 안 정함에 각각 `/bad`(`IllegalArgumentException`)를 보낸다. 순서는 설정 `err.runtime-order` · `err.iae-order`로 준다. 본문의 `OneAdvice.iae` 같은 문자열이 그 요청을 받은 처리기다.

```bash
# ErrLab.java · order()
./gradlew -q errLab -Pscenario=order
```

<details>
<summary>출력 펼치기</summary>

runbook ⑥에서 옮긴 일부다. 마지막 덩어리는 `IaeAdvice`를 임시로 `ZzIaeAdvice`로 바꿔 (d)만 다시 돌린 것이다.

```text
---- (a) advice 하나에 RuntimeException · IllegalArgumentException 처리기 ----
GET /bad
  → 400 text/plain;charset=UTF-8
  본문: OneAdvice.iae
  MVC 예외: IllegalArgumentException
  로그: 없음

---- (b) advice 둘: RuntimeAdvice 순서 1 · IaeAdvice 순서 2 ----
GET /bad
  → 500 text/plain;charset=UTF-8
  본문: RuntimeAdvice.runtime
  MVC 예외: IllegalArgumentException
  로그: 없음

---- (d) advice 둘: 순서를 안 정함 ----
GET /bad
  → 400 text/plain;charset=UTF-8
  본문: IaeAdvice.iae
  MVC 예외: IllegalArgumentException
  로그: 없음

---- (d) advice 둘: 순서를 안 정함 ----
GET /bad
  → 500 text/plain;charset=UTF-8
  본문: RuntimeAdvice.runtime
  MVC 예외: IllegalArgumentException
  로그: 없음
```

</details>

- **advice 하나 안에서는 가장 가까운 타입**이 이겼다(400 `iae`).
- **advice가 둘이면 advice 순서가 먼저였다**([Spring Framework 6.2.19 레퍼런스 원본 "Exceptions"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/web/webmvc/mvc-controller/ann-exceptionhandler.adoc)의 여러 advice 규칙과 같다). `RuntimeException` 쪽이 순서 1이면, 순서 2의 더 구체적인 처리기는 보지 않고 500 `runtime`이 나갔다.
- **순서를 안 정하면 클래스 이름이 정했다.** `IaeAdvice`를 `ZzIaeAdvice`로 바꾸기만 해도 400이 500이 됐다. 순서값이 같으면 Spring은 빈 등록 순서를 지키고, 컴포넌트 스캔은 클래스 파일 경로를 사전순으로 돈다(소스 [`ControllerAdviceBean`](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-web/src/main/java/org/springframework/web/method/ControllerAdviceBean.java#L255) · [`PathMatchingResourcePatternResolver`](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-core/src/main/java/org/springframework/core/io/support/PathMatchingResourcePatternResolver.java#L1095)).

규칙: **advice는 하나로 모은다.** 라이브러리 advice(4-2에서 본, 설정 한 줄로 켜지는 Boot advice 같은)와 섞여 둘 이상이어야 하면 `@Order`를 단다.

---

## 5. 디스패처 서블릿 밖 · 응답을 쓴 뒤 · 다른 스레드

advice는 디스패처 서블릿 **안에서**, 응답 본문을 쓰기 **전에** 난 예외를 받도록 만들어졌다([`@ExceptionHandler`는 디스패처 서블릿 수준의 리졸버 위에 있다](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/web/webmvc/mvc-controller/ann-exceptionhandler.adoc)). 4-1에서 만든 `ApiErrors`를 켠 채로 그 밖의 경우를 돌린다. 이 절의 주소는 `outside` 프로필이 더한다.

- `/filtered/x` — 디스패처 서블릿 앞의 필터가 던진다(토큰 해석 같은 일).
- `/rows?n=…&failAt=…` — n행 목록을 JSON으로 돌려준다. `failAt`번째 행의 getter가 던진다. 컨트롤러는 끝났고, **응답을 쓰는 도중**의 실패다.
- `/flushed` — 본문을 조금 쓰고 `flushBuffer()`로 내보낸 뒤 던진다. `/stream`은 같은 일을 스트리밍 응답(`StreamingResponseBody`)으로 한다.

> **예측.** `/rows?n=5000&failAt=4000`. 4,000번째 행에서 예외가 난다. 클라이언트가 받는 것은? 가. 500 + ProblemDetail 나. 200 + 중간에 끊긴(파싱 안 되는) JSON 다. 200 + 파싱되는 JSON 라. 연결 오류. `n=20&failAt=10`이면?

**실험 준비** — 프로필 `handler` · `outside`로 띄운다. `/filtered/x`, `/rows?n=20&failAt=10`, `/rows?n=5000&failAt=4000`, `/flushed`, `/stream` 순으로 보내고, 이어서 5,000행을 `failAt=290` · `291`로 두 번 보내 커밋 문턱을 잰다. 끝으로 `err.commit-check=off`로 다시 띄워 `/stream`을 한 번 더 부른다.

본문의 바이트를 세는 요청(`/rows?n=5000…` · `/flushed` · `/stream`)은 덩어리 모양이 조금 다르다. `→` 줄 끝에 `Transfer-Encoding`이 붙고, `받은 본문`은 클라이언트가 실제로 받은 바이트 수(목록이면 행 수와 `name`이 있는 행 수), `앞:` · `끝:`은 본문의 처음과 끝 40자, `읽기:`는 본문을 끝까지 읽었을 때 연결이 정상으로 끝났는지, `JSON 으로 읽기:`는 받은 본문을 JSON으로 다시 파싱해 본 결과다.

```bash
# ErrLab.java · outside()
./gradlew -q errLab -Pscenario=outside
```

<details>
<summary>답 펼치기</summary>

출력의 일부다. `/flushed` · `/stream`과 문턱 측정은 [runbook ⑦ advice가 못 잡는 것 — outside](runbook.md#-advice가-못-잡는-것--outside)에 있다. 바이트 수까지 매번 같았다.

```text
GET /filtered/x
  → 500 application/json
  본문: {"timestamp":"…","status":500,"error":"Internal Server Error",
        "path":"/filtered/x"}
  MVC 예외: (없음)

GET /rows?n=20&failAt=10
  → 500 application/json
  본문: {"type":"about:blank","title":"Internal Server Error","status":500,
        "detail":"Failed to write request","instance":"/rows",
        "errorId":"a1b44cbb"}
  MVC 예외: HttpMessageNotWritableException
  로그 1줄:
    ERROR Advices$ApiErrors | Spring MVC 가 500로 처리한 예외 errorId=a1b44cbb
      [스택: HttpMessageNotWritableException ← JsonMappingException ←
      IllegalStateException]

GET /rows?n=5000&failAt=4000
  → 200 application/json · Transfer-Encoding: chunked
  받은 본문 121,768바이트 · 행 4000개, 그중 3999개에 name
  앞: [{"no":1,"name":"item-1"},{"no":2,"name"
  끝: o":3999,"name":"item-3999"},{"no":4000}]
  읽기: 정상 종료
  JSON 으로 읽기: 된다 (배열 길이 4000)
  MVC 예외: HttpMessageNotWritableException
  로그 2줄:
    WARN  Advices$ApiErrors | Response already committed. Ignoring:
      org.springframework.http.converter.HttpMessageNotWritableException:
      Could not write JSON: 4000번째 행에서 실패
    ERROR Advices$ApiErrors | Spring MVC 가 500로 처리한 예외 errorId=8fb80bd9
      [스택: HttpMessageNotWritableException ← JsonMappingException ←
      IllegalStateException]
```

</details>

### 5-1. 필터가 던지면

필터는 디스패처 서블릿 바깥이다([Spring 기초 5절의 Filter와 Interceptor의 차이](../spring-fundamentals/concept.md#filter와-interceptor의-차이)). `MVC 예외: (없음)` — 디스패처 서블릿은 이 예외를 보지 못했다. Tomcat이 받아 2-1 본문은 누가 쓰나에서 본 `/error` 바퀴를 돌렸다. 그래서 본문이 `ApiErrors`의 problem+json이 아니라 2절 기본 응답의 `/error` JSON이다. **같은 API에서 필터 실패만 다른 모양으로 나간다.** Security를 쓰고 `/error`가 막혀 있으면 로그인하지 않은 요청에는 401 빈 본문이었다(2-1의 Security 표).

Spring Security의 401 · 403도 필터에서 정해진다. 그쪽은 Security가 따로 응답을 쓰는 곳(`AuthenticationEntryPoint` · `AccessDeniedHandler`)이 있다. [Security 노트 4-1 403이 401로 바뀌는 길](../security-chain/concept.md#4-1-403이-401로-바뀌는-길)과 [5절 내 필터 — 몇 번, 어디서 도나](../security-chain/concept.md#5-내-필터--몇-번-어디서-도나)를 본다. 내 필터라면 필터 안에서 직접 응답을 쓰는 방법이 있다(재지 않았다).

### 5-2. 응답 커밋 전과 뒤

상태 코드와 헤더는 본문보다 먼저 나간다. 한번 클라이언트로 보낸 뒤에는 되돌릴 수 없다. 이 시점을 **응답 커밋**이라 한다(6절 트랜잭션에서 나오는 트랜잭션 커밋과 다른 말이다). Tomcat은 본문을 응답 버퍼(기본 8KB, 소스 [`OutputBuffer`](https://github.com/apache/tomcat/blob/10.1.55/java/org/apache/catalina/connector/OutputBuffer.java#L51))에 모으다가, 버퍼가 차거나 `flush`하면 응답을 커밋한다. 본문은 조각(chunk)으로 나눠 보내고(`Transfer-Encoding: chunked`), 마지막에 빈 조각으로 끝을 알린다([RFC 9112 7.1절](https://www.rfc-editor.org/rfc/rfc9112#section-7.1)).

- **20행 중 10번째**(약 230바이트를 쓴 뒤)의 실패는 버퍼 안이었다. 응답 커밋 전이라 부모 처리기가 500 ProblemDetail로 바꿨고, 4-1 `ApiErrors`가 오버라이드한 `handleExceptionInternal`이 ERROR 한 줄을 남겼다. 그런데 **`Content-Type`은 `application/json`**이었다. 변환기가 쓰기 시작하며 붙인 헤더가 남았다. 디스패처 서블릿이 `setHeader(…, null)`로 지우려 하지만 Tomcat 10.1은 `null` 값을 무시한다(소스 [`DispatcherServlet.processHandlerException`](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-webmvc/src/main/java/org/springframework/web/servlet/DispatcherServlet.java#L1343-L1350) · Tomcat [`Response.setHeader`](https://github.com/apache/tomcat/blob/10.1.55/java/org/apache/catalina/connector/Response.java#L1254-L1258)).
- **문턱은 약 8KB였다.** 같은 5,000행에서 290번째 실패는 500, 291번째 실패는 200이었다. 실패 전까지 쓴 JSON이 Tomcat 버퍼를 넘느냐로 갈렸다(따로 돌려 바이트를 셌다). runbook ⑦의 문턱 측정 줄이다.

  ```text
  ---- 응답 커밋 문턱: 몇 번째 행에서 실패하면 200 이 되나 ----
    failAt=290 → 500
    failAt=291 → 200
  ```

- **5,000행 중 4,000번째**는 이미 약 12만 바이트를 쓴 뒤였다. 상태 200은 나갔다. 부모 처리기는 "이미 커밋됐다"는 WARN만 찍고 손을 뗐다. **클라이언트는 200과 파싱되는 JSON 배열 4,000개를 받았다.** 마지막 행은 `name`이 없고, 4,001 ~ 5,000번째 행은 없다.
  - 괄호를 닫은 것은 Spring의 JSON 변환기다. 실패해도 생성기(`JsonGenerator`, JSON을 한 토큰씩 쓰는 객체)를 try-with-resources로 닫고, 그때 Jackson의 `AUTO_CLOSE_JSON_CONTENT`(기본 켜짐)가 열린 `}` · `]`를 썼다(소스 [`AbstractJackson2HttpMessageConverter`](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-web/src/main/java/org/springframework/http/converter/json/AbstractJackson2HttpMessageConverter.java#L454) · [`JsonGenerator`](https://github.com/FasterXML/jackson-core/blob/jackson-core-2.21.4/src/main/java/com/fasterxml/jackson/core/JsonGenerator.java#L85-L95)). 이 기능을 끄고 돌리면 121,766바이트에서 끊겨 `JsonEOFException`으로 파싱되지 않았다(runbook ⑦-2 auto-close-json-content=false).
  - 커밋 뒤의 예외는 "처리됨"으로 끝나 Tomcat까지 가지 않았다. 그래서 연결도 정상 종료였다. advice를 빼도, `problemdetails` 설정만 켜도 똑같이 200 · 배열 4,000개였다(따로 돌려 잰 결과).
- **`/flushed`**는 클라이언트가 10바이트를 받은 뒤 `IOException: closed`를 받았다. `unknown`이 응답 커밋을 보고 다시 던지자 Tomcat이 ERROR를 찍고, 커밋된 응답에 `/error`를 덧붙이려다(`text/plain`이라 실패) 연결을 바로 끊었다. "뭔가 잘못됐다"는 신호로 일부러 끊는다(소스 [`StandardHostValve`의 `CLOSE_NOW`](https://github.com/apache/tomcat/blob/10.1.55/java/org/apache/catalina/core/StandardHostValve.java#L352-L368)).

5,000행 경우가 가장 위험하다. **상태도 200, JSON도 정상이라 클라이언트가 실패를 알 방법이 없다.** 큰 목록은 직렬화 전에 실패할 일을 끝낸다. getter에서 계산 · 지연 로딩을 하지 않고, 응답용 DTO를 컨트롤러 안에서 다 채운 뒤 돌려준다. 그리고 목록 크기를 페이지로 자른다.

**내가 쓴 `@ExceptionHandler`는 응답 커밋을 보지 않는다.** 부모 처리기만 본다. `unknown`의 `res.isCommitted()` 검사를 끄고(`err.commit-check=off`) `/stream`을 부르면, 앞서 보낸 데이터 뒤에 ProblemDetail이 붙어 **200 · 정상 종료**로 끝났다(202바이트). 검사를 켜면 다시 던져서 Tomcat이 `/error` JSON을 덧붙인 뒤 연결을 끊었다(98바이트, `IOException: closed`). 섞인 본문은 그대로지만 클라이언트가 실패를 알아챌 수는 있다.

### 5-3. `@Async` 안에서 던지면

`/async`는 `@Async` 메서드(반환형 `void`)를 부르고 바로 "접수됨"을 돌려준다. `/async-future`는 `CompletableFuture`를 돌려주는 `@Async` 메서드를 부르고 반환값을 버린다. 둘 다 다른 스레드에서 던진다. 응답은 둘 다 200 "접수됨"이다. 1절 14번에 적은 답을 보고 돌린다.

**실험 준비** — 프로필 `handler` · `outside`로 띄운다(`outside`가 `@EnableAsync`를 켠다). `/async`를 부르고 0.5초 기다렸다가 로그를 한 번 더 모은다. `/async-future`도 같다. `(0.5초 뒤)` 아래 줄이 그 사이에 찍힌 로그다.

```bash
# ErrLab.java · async()
./gradlew -q errLab -Pscenario=async
```

<details>
<summary>출력 펼치기</summary>

runbook ⑧ @Async — async에서 옮겼다.

```text
GET /async
  → 200 text/plain;charset=UTF-8
  본문: 접수됨
  MVC 예외: (없음)
  로그 1줄:
    ERROR SimpleAsyncUncaughtExceptionHandler | Unexpected exception occurred
      invoking async method: public void
      com.example.demo.notes.err.ErrApp$AsyncWork.fire() [스택:
      IllegalStateException]

(0.5초 뒤)
  MVC 예외: (없음)
  로그: 없음

GET /async-future
  → 200 text/plain;charset=UTF-8
  본문: 접수됨
  MVC 예외: (없음)
  로그: 없음

(0.5초 뒤)
  MVC 예외: (없음)
  로그: 없음
```

</details>

`void`는 Spring 기본 처리기 [`SimpleAsyncUncaughtExceptionHandler`](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-aop/src/main/java/org/springframework/aop/interceptor/SimpleAsyncUncaughtExceptionHandler.java#L36-L40)가 ERROR 1줄 + 스택으로 찍었다. `CompletableFuture` 쪽은 0.5초를 기다려도 **아무것도 안 남았다**(runbook ⑧ @Async — async). 예외는 future 안에 담겼고([Spring Framework 6.2.19 레퍼런스 원본 "Exception Management with `@Async`"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/integration/scheduling.adoc)), 아무도 그 future를 보지 않았다. 반환값을 버리는 비동기 호출은 실패도 버린다. 비동기 작업은 그 작업 안에서 실패를 처리(찍기 · 재시도 · 상태 저장)한다.

---

## 6. 트랜잭션과 함께 — 409 응답 뒤 행은 남았나

`@Transactional` 서비스가 행을 넣고 업무 예외를 던진다. advice(4-1의 `ApiErrors`)가 그 예외를 409로 바꾼다. 업무 예외를 언체크와 체크 두 가지로 만들었다(`Extras.OrderService`).

예제가 주문으로 바뀐다. 트랜잭션 안에서 행을 넣어야 해서다. 테이블은 `orders`(`id` 자동 증가 · `item`) 하나이고 빈 채로 시작한다. 언체크 쪽은 4절의 `BusinessException`, 체크 쪽은 같은 모양으로 `Exception`을 상속한 `CheckedBusinessException`이다. `POST /orders/unchecked` · `/orders/checked` · `/orders/checked-rollback-for`가 서비스의 세 메서드를 하나씩 부른다.

```java
// Extras.java · OrderService.placeUnchecked()
@Transactional
public void placeUnchecked(String item) {
    jdbc.update("INSERT INTO orders(item) VALUES (?)", item);
    throw new BusinessException("SOLD_OUT", "재고가 없다");        // 언체크
}

// placeChecked 는 같은 모양에 CheckedBusinessException(체크)을 던진다
```

> **예측.** 두 요청 모두 클라이언트는 409 "재고가 없다"를 받는다. 요청 뒤 `orders` 행 수는 각각 늘었을까? 기초 08 3절 체크 예외와 언체크 예외의 "기억할 것"을 떠올린다.

**실험 준비** — 프로필 `handler`(`ApiErrors`)로 띄운다. 세 요청을 차례로 보내고, 요청마다 앞뒤로 `GET /orders/count`를 불러 `orders` 행 수를 센다. 한 앱에서 이어서 보내므로, 앞 요청에서 남은 행이 다음 요청의 "요청 전" 값이 된다.

```bash
# ErrLab.java · tx()
./gradlew -q errLab -Pscenario=tx
```

<details>
<summary>답 펼치기</summary>

출력의 일부다(runbook ⑨ 트랜잭션 — tx). 세 번째는 같은 체크 예외에 `@Transactional(rollbackFor = Exception.class)`를 단 것이다.

```text
POST /orders/unchecked
  → 409 application/problem+json
  MVC 예외: BusinessException
  orders 행: 요청 전 0 → 요청 뒤 0

POST /orders/checked
  → 409 application/problem+json
  MVC 예외: CheckedBusinessException
  orders 행: 요청 전 0 → 요청 뒤 1

POST /orders/checked-rollback-for
  → 409 application/problem+json
  MVC 예외: CheckedBusinessException
  orders 행: 요청 전 1 → 요청 뒤 1
```

</details>

**응답은 셋 다 같은 409인데, 체크 예외만 행이 남았다.** 롤백할지는 예외가 `@Transactional` 프록시를 빠져나가는 순간 예외 종류로 정해진다. 기본은 언체크면 롤백, 체크면 트랜잭션 커밋이다([기초 08 3절](../basics/08-exceptions.md#3-체크-예외와-언체크-예외--컴파일러가-강제하느냐), [실패 신호 3-4 `rollbackFor`는 체크 예외만 고친다](../failure-signals/concept.md#3-4-rollbackfor는-체크-예외만-고친다)). advice는 그 **뒤**에 예외를 받는다. 이미 트랜잭션이 커밋된 뒤에 409를 쓴 것이다.

"오류 응답이 나갔으니 저장도 안 됐겠지"는 성립하지 않는다. 응답 코드는 advice가, 트랜잭션 커밋은 트랜잭션 경계가 따로 정한다. 업무 예외는 언체크로 만들거나, 체크라면 `rollbackFor`를 단다.

---

## 7. 찍고 다시 던지면 로그는 몇 줄인가

같은 `/boom`(`RuntimeException`)과, 서비스가 `log.error` 후 다시 던지는 `POST /pay`를 네 가지 advice로 보낸다.

`/pay`는 이 절에서 새로 쓰는 주소다. `PayService.pay()`가 `IllegalStateException("결제 서버 응답 없음")`을 잡아 `log.error("결제 실패", e)`로 찍고 다시 던진다. 네 advice는 (a) 없음, (b) `LogAdvice`가 찍고 다시 던짐(`err.log-mode=rethrow`), (c) `LogAdvice`가 찍고 500 응답(`err.log-mode=respond`), (d) 4-1의 `ApiErrors`다.

```java
// Advices.java · LogAdvice.all() 일부 (rethrow일 때)
// (b) advice 가 찍고 다시 던진다 · /pay 의 서비스도 같은 모양이다
@ExceptionHandler(Exception.class)
ResponseEntity<…> all(Exception e) throws Exception {
    log.error("advice 가 잡은 예외", e);
    throw e;
}
```

> **예측.** (b)에서 `/boom` 하나에 스택이 붙은 ERROR가 몇 줄 남을까? 가. 1 나. 2 다. 3. 서비스도 찍고 던지는 `/pay`라면?

**실험 준비** — 단계마다 앱을 다시 띄워 `/boom`과 `POST /pay`를 보낸다. (d)에서는 `/sold-out`도 보낸다. 줄 수를 셀 때는 `로그 N줄` 아래 각 줄의 로거 이름을 본다. `[dispatcherServlet]`이면 Tomcat, `Extras$PayService`면 서비스, 그 밖의 `Advices$…`면 advice가 찍은 줄이다.

```bash
# ErrLab.java · log()
./gradlew -q errLab -Pscenario=log
```

<details>
<summary>답 펼치기</summary>

runbook ⑩ 로그 줄 수 — log. 로그 줄만 모았다. 모든 줄에 스택 트레이스가 붙어 있었다.

| advice                      | `/boom` 로그                | `/pay` 로그                            | 응답              |
| --------------------------- | --------------------------- | -------------------------------------- | ----------------- |
| (a) 없음                    | Tomcat 1                    | 서비스 1 · Tomcat 1 = **2**            | 500 `/error`      |
| (b) `log.error` + 다시 던짐 | advice 1 · Tomcat 1 = **2** | 서비스 1 · advice 1 · Tomcat 1 = **3** | 500 `/error`      |
| (c) `log.error` + 500 응답  | advice 1                    | 서비스 1 · advice 1 = 2                | 500 advice 본문   |
| (d) 4-1의 `ApiErrors`       | advice 1                    | 서비스 1 · advice 1 = 2                | 500 ProblemDetail |

(d)에서 `/sold-out`(업무 예외 409)은 0줄이었다.

</details>

- advice가 다시 던지면 예외는 리졸버를 빠져나가 Tomcat까지 간다([레퍼런스 원본 "Exceptions"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/web/webmvc/mvc-controller/ann-exceptionhandler.adoc)의 다시 던지기). Tomcat이 한 번 더 찍는다(2-3 상태 코드마다 로그는에서 본 500의 ERROR). 처리기가 **같은 예외**를 다시 던질 때는 `Failure in @ExceptionHandler` 경고가 없었다(소스 [`ExceptionHandlerExceptionResolver`](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-webmvc/src/main/java/org/springframework/web/servlet/mvc/method/annotation/ExceptionHandlerExceptionResolver.java#L477-L481)). 4-1의 `security` 처리기가 경고 없이 다시 던질 수 있는 것도 이 때문이다.
- 서비스가 찍고 던지면, advice를 어떻게 짜도 한 줄이 더 붙는다.
- 같은 스택이 두세 번 찍히면 로그 양이 늘고([관측 비용 노트 5절](../observability/concept.md#5-예외-로그--스택-트레이스-한-번)) 알람이 같은 장애를 두세 건으로 센다.

규칙 한 줄: **예외는 처리하는 곳 한 곳에서 한 번 찍는다. 던질 거면 찍지 않고, 찍었으면 던지지 않는다.** 웹 요청에서 "처리하는 곳"은 대개 advice다. 4-1처럼 시스템 예외는 advice에서 원인째 한 번, 업무 예외는 찍지 않는다.

---

## 8. 할 수 있다 · PR에서 물어볼 것

이 노트를 끝내면 손으로 할 수 있는 것. 명령과 출력은 [runbook.md](runbook.md)에 있다.

- [ ] **노트를 닫고** 2절의 요청 일곱 개가 각각 몇 번 상태로 나가는지 적고, `IllegalArgumentException`이 500인 이유를 리졸버 순서로 설명한다(2-1).
- [ ] 4-1의 직접 해 보기를 끝내고, `-Pscenario=handler`에서 `/members/0`의 본문이 `/v/members/0`과 같은 모양인지 확인한다(4-1).
- [ ] `@ExceptionHandler(Exception.class)`만 있는 advice를 보고, 망가지는 세 가지(4xx → 500, 메시지 유출, 로그 사라짐)를 `-Pscenario=advice` 출력으로 짚는다(4).
- [ ] `/rows?n=5000&failAt=4000`이 왜 200과 파싱되는 JSON이 되는지 응답 커밋과 변환기의 생성기 닫기로 설명한다(5-2).
- [ ] 6절 출력의 "응답 409인데 행 1"을 롤백 규칙과 advice가 끼는 시점으로 설명한다(6).

PR에서 이런 코드를 보면 물어볼 것.

| 코드                                                                   | 물어볼 것                                                                      |
| ---------------------------------------------------------------------- | ------------------------------------------------------------------------------ |
| `@ExceptionHandler(Exception.class)` + `extends` 없음                  | 없는 주소 · 깨진 JSON이 500이 되지 않나? 로그는 누가 찍나?(4)                  |
| 같은 처리기 + Spring Security 메서드 보안                              | `AccessDeniedException`이 500이 되지 않나? Security로 다시 던지나?(4-1)        |
| 같은 처리기 + `@ResponseStatus` 예외 · 상속만 하고 5xx 로그 없음       | 그 상태를 읽나? `handleExceptionInternal`에서 5xx를 찍나?(4-1, 5-2)            |
| 본문에 `e.getMessage()` · `include-message=always` · `on_param`        | SQL · 내부 주소가 나가지 않나?(2-2, 4)                                         |
| 컨트롤러 클래스의 `@Validated`                                         | 지우나? 못 지우면 `ConstraintViolationException`을 400으로 바꾸나?(3-3)        |
| `@RestControllerAdvice` 둘 이상, `@Order` 없음                         | 같은 예외를 둘 다 받을 수 있나? 지금은 클래스 이름순으로 정해진다(4-3)         |
| `Content-Type`이 `problem+json`인지로 오류를 가르는 클라이언트         | 응답을 쓰다 실패한 500은 `application/json`이다. 상태 코드로 먼저 가르나?(4-2) |
| 큰 목록을 그대로 반환, getter에서 계산 · 지연 로딩                     | 실패 전 약 8KB를 넘으면 200 + 뒷부분이 빠진(그래도 파싱되는) JSON이다(5-2)     |
| `@Transactional` 서비스의 체크 업무 예외 · `log.error(…, e); throw e;` | advice가 4xx로 바꿔도 트랜잭션은 커밋된다(6). 위에서 또 찍지 않나?(7)          |

---

## 9. 핵심 정리 · 지금은 건너뛰어도 되는 것

<details>
<summary>핵심 정리 (복습용, 1절 답 맞춰 보기)</summary>

1. 500. 리졸버 셋 중 아무도 모르는 예외는 Tomcat까지 가서 500이 된다.
2. 안 들어간다. 기본 본문은 네 칸이고 `include-*`는 모두 `never`. `always` · `on_param`이면 SQL과 내부 주소가 나갔다.
3. Whitelabel HTML. 본문은 `/error`(`BasicErrorController`)가 쓴다. Security가 `/error`를 막으면 로그인하지 않은 요청은 401 빈 본문.
4. 다르다. MockMvc에는 `/error` 바퀴가 없어 4xx 본문이 비고, 처리 못 한 예외는 `ServletException`으로 던져진다.
5. 안 들어간다. 필드와 거부된 값은 WARN 로그에만 있었다.
6. **500**(`ConstraintViolationException`). `@Validated`가 없으면 메서드 검증이 400.
7. **500**. `Exception` 처리기는 4xx를 500으로 바꾸고, SQL을 싣고, 로그를 0줄로 만들었다.
8. Security 예외 처리기가 없으면 **500** + ERROR, 다시 던지면 403.
9. 내 예외는 여전히 `/error` JSON. 기본값은 `false`.
10. 순서가 앞선 advice. 순서가 없으면 클래스 이름이 정했다.
11. 못 잡는다. `/error` 모양 500.
12. **200 + 파싱되는 JSON 4,000개**. 응답 커밋 뒤라 상태를 못 바꾸고, 변환기가 괄호를 닫았다. 문턱은 약 8KB.
13. **남는다(행 1).** 언체크면 롤백(행 0). 응답은 둘 다 409.
14. `void`는 ERROR 1줄, `CompletableFuture`를 버리면 0줄.
15. 2줄(advice · Tomcat), 서비스까지 찍으면 3줄. 처리하는 곳 한 곳에서 한 번 찍는다.

</details>

**지금은 건너뛰어도 되는 것**

| 지금은 건너뛰어도 되는 것                                       | 언제 볼까                                                                                                                                                          |
| --------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| `ErrorController` · `ErrorAttributes`를 직접 바꾸기             | 필터 · Security에서 난 오류까지 `/error` 본문을 내 형식으로 맞춰야 할 때(5-1). 재지 않았다                                                                         |
| 검증 메시지 국제화(`MessageSource`, 메시지 키)                  | 4-1의 `Accept-Language` 문장 대신 내 문장을 쓰고 싶을 때                                                                                                           |
| `spring-boot-starter-validation` 없이 `@Valid`                  | 검증이 빠져도 모를 때. 검증기 구현체가 없으면 검사하지 않는다([Boot 문서](https://docs.spring.io/spring-boot/3.5/reference/io/validation.html) 기준, 재지 않았다)  |
| `spring.mvc.log-resolved-exception=true`                        | 4-1 뒤 사라진 4xx 로그를 다시 보고 싶을 때. advice가 처리한 예외마다 WARN 1줄, 5xx는 ERROR + WARN 2줄이 됐다(runbook ④-2 log-resolved-exception=true)              |
| `spring.jackson.generator.auto-close-json-content=false`        | 5-2의 잘린 JSON을 클라이언트 파서가 알아채게 하고 싶을 때. HTTP는 여전히 200이다(runbook ⑦-2 auto-close-json-content=false)                                        |
| 클라이언트가 끊었을 때의 예외(`AsyncRequestNotUsableException`) | `Exception`을 잡아 찍는 advice에서 끊김마다 ERROR가 쌓일 때. 4-1처럼 상속하면 부모가 말없이 넘긴다(따로 돌려 잰 결과)                                              |
| DB 제약 위반(`DataIntegrityViolationException`)                 | "이미 가입된 이메일" 같은 동시 요청을 409로 바꿀지 정할 때. 4-1에서는 500이다(재지 않았다)                                                                         |
| 요청 전체 로그를 하나로 묶기(MDC · traceId)                     | `errorId`가 advice 한 줄에만 붙어 서비스 로그와 묶이지 않을 때 → [관측 비용 노트](../observability/concept.md)                                                     |
| 내 예외 계층 설계(업무 예외의 `code` 체계)                      | 프로젝트의 오류 코드 표를 정할 때 → [기초 08 지금은 건너뛰어도 되는 것](../basics/08-exceptions.md#지금은-건너뛰어도-되는-것)                                      |

**이 노트가 확인하지 못한 것**

- **실제 게이트웨이.** 리버스 프록시(nginx 등)가 5xx 본문을 자기 페이지로 바꾸는 경우는 보지 않았다. Security는 HTTP Basic 설정 하나로만 쟀다.
- **커밋 문턱의 설정 의존.** 약 8KB는 기본 버퍼일 때다. `server.tomcat` 설정이나 압축(gzip)을 켜면 달라질 수 있다.
- **HTTP/2.** 클라이언트를 HTTP/1.1로 고정했다. 5-2의 연결 끊김이 HTTP/2에서 어떻게 보이는지는 모른다. → [HTTP/2 노트](../http2/concept.md) 8-2절이 nginx 뒤 백엔드가 응답 중간에 끊는 경우를 쟀다(`Received RST_STREAM`). Tomcat이 직접 끊는 경우는 아니다.
- **클라이언트 라이브러리마다의 반응.** 끊긴 응답을 `HttpClient`로만 읽었다. WebFlux(리액티브 스택)도 보지 않았다.
- **advice 없이 5,000행.** 5-2의 "advice를 빼도 같았다"는 따로 돌린 확인 실험이고, 이 노트의 시나리오에는 없다.

**더 보기**

- [runbook.md](runbook.md) — 명령 · 원본 출력 · 확인한 것과 추론
- 실험 코드: [`src/err/java/com/example/demo/notes/err/`](../../../src/err/java/com/example/demo/notes/err/README.md)
- 실무 노트: [검증 규칙을 직접 만들 때](../validation-custom/concept.md) — 3절의 `@Valid`에 내 제약(`@Constraint`)을 붙일 때. 필수 요소 · null · 클래스 레벨 제약 · 그룹 · 메시지 · 검사기의 빈 주입
- 관련: [Security 노트 4-1](../security-chain/concept.md#4-1-403이-401로-바뀌는-길) — `/error` 바퀴가 403을 401로 덮는 길 · [실패 신호 노트 9절](../failure-signals/concept.md#9-고치기--통합-메서드에서-실패-신호를-하나로) — 실패를 업무 예외 하나로 · [관측 비용 노트 5절](../observability/concept.md#5-예외-로그--스택-트레이스-한-번) — 스택 트레이스 한 줄의 비용

**이전 / 다음**

- 이전: [JWT로 로그인할 때](../jwt/concept.md) — 색인에서 바로 앞의 실무 노트. 필터에서 토큰이 401이 되는 곳. 401 · 403이 정해지는 필터 체인 자체는 [Spring Security 필터 체인](../security-chain/concept.md)
- 다음: [검증 규칙을 직접 만들 때](../validation-custom/concept.md) — 색인에서 바로 다음 실무 노트. 3절의 `@Valid`에 내 제약을 붙일 때
