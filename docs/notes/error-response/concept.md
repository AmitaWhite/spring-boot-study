# 예외가 HTTP 응답이 될 때 — 기본 /error · @Valid · @RestControllerAdvice · ProblemDetail

> **실무 노트** — [Spring 기초 노트](../spring-fundamentals/concept.md)의 [5절 요청 처리 흐름](../spring-fundamentals/concept.md#5-요청-처리-흐름--dispatcherservlet)과 [기초 08 예외](../basics/08-exceptions.md)가 "지금은 건너뛰어도 되는 것"으로 미룬 "`@ControllerAdvice` · 예외를 HTTP 응답으로"를 다룬다. 컨트롤러에서 던진 예외가 **어떤 상태 코드 · 어떤 본문**으로 나가는지 실제 서버에 요청해서 본다. 1년 차 추천 경로에는 없다. API 오류 응답 형식을 정할 때, 잘못된 요청에 500이 나갈 때, advice를 PR로 올리거나 리뷰할 때 본다.

수량에 0을 넣었더니 `IllegalArgumentException`이 났다. 클라이언트는 400을 받을까, 500을 받을까?
`@Valid`가 실패한 400 응답 본문에 어느 필드가 틀렸는지 들어 있을까?
`@ExceptionHandler(Exception.class)` 하나로 모든 예외를 잡았다. 없는 주소를 부르면 여전히 404일까?
JSON 목록 5,000행을 쓰다가 4,000번째 행에서 예외가 났다. 클라이언트는 무엇을 받을까?
advice에서 `log.error`를 찍고 예외를 다시 던졌다. 같은 예외가 로그에 몇 번 남을까?

모두 **예외가 디스패처 서블릿을 빠져나가 응답이 되기까지 누가 무엇을 하는가**의 문제다. 컨트롤러 코드만 봐서는 답이 안 나온다. 이 노트는 실험 앱을 실제 포트에 띄우고 `java.net.http.HttpClient`로 요청해서, 응답의 상태 · `Content-Type` · 본문과 그동안 찍힌 로그를 그대로 적는다.

실무와의 거리: 다섯 장면 모두 API를 만들면 첫 달 안에 만난다. 가져갈 것은 넷이다. Boot가 기본으로 무엇을 숨기고 무엇을 남기는지(2 · 3절). advice를 쓸 때 원래 4xx를 500으로 바꾸지 않는 법(4절). advice가 닿지 않는 곳(5절). 응답 코드와 커밋 · 로그는 따로 정해진다는 것(6 · 7절).

절차와 원본 출력은 [runbook.md](runbook.md), 실험 코드는 [`src/err`](../../../src/err/java/com/example/demo/notes/err/README.md). 용어가 막히면 [용어집 Spring](../basics/glossary.md#spring)을 본다.

> **먼저 읽으면 좋은 것**
>
> - [Spring 기초 5절 요청 처리 흐름](../spring-fundamentals/concept.md#5-요청-처리-흐름--dispatcherservlet) **(가장 중요)** — 디스패처 서블릿과 [필터 · 인터셉터의 차이](../spring-fundamentals/concept.md#filter와-interceptor의-차이). 2절의 `/error` 바퀴와 5절의 "필터는 advice 밖"이 이 그림 위에 있다
> - [기초 08 3절 체크 예외와 언체크 예외](../basics/08-exceptions.md#3-체크-예외와-언체크-예외--컴파일러가-강제하느냐) — 6절의 롤백이 이 구분으로 정해진다
> - [실패 신호 노트 9절](../failure-signals/concept.md#9-고치기--통합-메서드에서-실패-신호를-하나로) — 실패를 업무 예외 하나로 번역했다. 4-1절이 그 예외를 HTTP 응답으로 바꾼다
>
> 서블릿 · 필터가 처음이면 [기초 07 3절 요청이 서블릿에 닿기까지](../basics/07-web.md#3-요청이-서블릿에-닿기까지)를 본다.

환경: MacBook Pro 2018(Intel i5-8259U) · macOS 15.8.3 · JDK 21.0.10(Corretto) · Spring Boot 3.5.15 · Spring Framework 6.2.19 · Tomcat 10.1.55 · Jackson 2.21.4 · Hibernate Validator 8.0.3.Final · H2 2.3.232. 2026-12-25에 쟀다. 시간을 재는 실험이 없다. 시나리오마다 2 ~ 4회 돌렸고, 상태 코드와 본문 모양은 매번 같았다. 회차마다 바뀐 것은 `errorId` 값과 일부 JSON 필드의 순서뿐이다. 버전이 다르면 결과가 달라질 수 있는 곳(Spring 6.1부터의 메서드 검증과 404 예외)은 본문에 적는다.

## 목차

1. [먼저 찍어 보기](#1-먼저-찍어-보기)
2. [아무것도 안 했을 때 — Boot의 기본 응답](#2-아무것도-안-했을-때--boot의-기본-응답)
3. [`@Valid` 실패 — 어디서 검사하느냐로 상태가 갈린다](#3-valid-실패--어디서-검사하느냐로-상태가-갈린다)
4. [`@RestControllerAdvice`로 한 형식 만들기](#4-restcontrolleradvice로-한-형식-만들기)
5. [advice가 못 잡는 것 — 필터 · 커밋된 응답 · `@Async`](#5-advice가-못-잡는-것--필터--커밋된-응답--async)
6. [트랜잭션과 함께 — 409로 바꿔도 커밋될 수 있다](#6-트랜잭션과-함께--409로-바꿔도-커밋될-수-있다)
7. [로그 두 번 — 찍고 다시 던지면](#7-로그-두-번--찍고-다시-던지면)
8. [할 수 있다 · PR에서 물어볼 것](#8-할-수-있다--pr에서-물어볼-것)
9. [핵심 정리 · 지금은 건너뛰어도 되는 것](#9-핵심-정리--지금은-건너뛰어도-되는-것)

---

## 1. 먼저 찍어 보기

읽기 전에 아래 질문에 답을 적는다. 숫자 하나, 단어 하나여도 된다. 틀린 곳이 이 노트에서 가장 오래 남는다. 답은 각 절의 결과에 있고, [9절](#9-핵심-정리--지금은-건너뛰어도-되는-것)에서 한 번에 맞춰 본다.

1. 컨트롤러가 `IllegalArgumentException`을 던지면 상태 코드는? ① 400 ② 500 (2절)
2. 기본 설정에서 500 응답 본문에 예외 메시지가 들어갈까? (2절)
3. 같은 요청을 브라우저처럼 `Accept: text/html`로 보내면 본문은? ① 같은 JSON ② HTML ③ 빈 본문 (2절)
4. 테스트에서 MockMvc로 없는 주소를 부르면, 본문은 실제 서버와 같을까? (2-4)
5. `@Valid` 실패 400의 본문에 틀린 필드 이름이 들어갈까? (3절)
6. 클래스에 `@Validated`가 붙은 컨트롤러에서, `@Min(1)`을 붙인 경로 변수에 0을 넣으면? ① 400 ② 500 ③ 검증이 안 돼서 200 (3절)
7. `@ExceptionHandler(Exception.class)`가 있는 advice를 켜면, 없는 주소는? ① 404 ② 500 (4절)
8. advice 둘이 각각 `RuntimeException`과 `IllegalArgumentException`을 잡는다. `IllegalArgumentException`은 누가 잡을까? ① 더 구체적인 쪽 ② 순서가 앞선 advice (4-3)
9. 필터에서 던진 예외를 advice가 잡을까? (5절)
10. JSON 5,000행 중 4,000번째 행에서 직렬화 예외가 나면, 클라이언트가 받는 상태 코드는? (5절)
11. `@Transactional` 서비스가 던진 **체크** 업무 예외를 advice가 409로 바꾸면, 서비스가 넣은 행은 남을까? (6절)
12. advice가 `log.error(…, e)`를 찍고 다시 던지면, 같은 예외가 로그에 몇 번 남을까? (7절)

---

## 2. 아무것도 안 했을 때 — Boot의 기본 응답

먼저 말 몇 개를 정한다.

- **상태 코드**: 응답의 결과 번호다. 4xx는 요청이 잘못됐다(400 잘못된 요청, 404 없음, 409 충돌), 5xx는 서버가 잘못했다(500)는 뜻이다([기초 04 6-3](../basics/04-network.md#6-3-상태-코드)). 클라이언트는 4xx면 입력을 고치고, 5xx면 다시 시도하거나 장애로 본다. 지표와 알람도 대개 5xx를 센다.
- **`Content-Type`**: 응답 본문이 어떤 형식인지 알리는 헤더다. `application/json`, `text/html` 같은 값이다.
- **디스패처 서블릿**(`DispatcherServlet`): Spring MVC의 입구 서블릿이다. 모든 요청을 받아 컨트롤러로 보내고, 컨트롤러가 던진 예외도 여기서 처리할 곳을 찾는다.

실험 앱의 컨트롤러다(`ErrApp`, 줄였다). advice도, 오류 설정도 없다.

```java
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

명령을 치는 곳과 `JAVA_HOME`은 [runbook 준비](runbook.md#준비)에 있다. `-q`라 앱이 뜨는 동안 화면이 조용하다.

```bash
./gradlew -q errLab -Pscenario=basic
```

<details>
<summary>답 펼치기</summary>

출력을 줄였다. `로그` 줄은 그 요청 동안 찍힌 WARN 이상 로그의 요약이다. `MVC 예외`는 디스패처 서블릿이 받은 예외의 이름이다(관찰용 `ExceptionSpy`). 원본은 [runbook ①](runbook.md#-기본-응답--basic).

```text
server.error.include-message=NEVER · include-stacktrace=NEVER

GET /boom
  → 500 application/json
  본문: {"timestamp":"…","status":500,"error":"Internal Server Error",
        "path":"/boom"}
  MVC 예외: RuntimeException
  로그 1줄:
    ERROR [dispatcherServlet] | Servlet.service() for servlet
      [dispatcherServlet] … threw exception [Request processing failed:
      java.lang.RuntimeException: 결제 서버 10.0.3.7:9000 연결 실패]
      with root cause [스택: RuntimeException]

GET /bad
  → 500 application/json
  MVC 예외: IllegalArgumentException
  로그 1줄: ERROR [dispatcherServlet] | … [스택: IllegalArgumentException]

GET /sql
  → 500 application/json
  MVC 예외: BadSqlGrammarException
  로그 1줄: ERROR [dispatcherServlet] | … bad SQL grammar [SELECT secret
      FROM member WHERE email = ?]] … [스택: JdbcSQLSyntaxErrorException]

GET /nope
  → 404 application/json
  본문: {"timestamp":"…","status":404,"error":"Not Found","path":"/nope"}
  MVC 예외: NoResourceFoundException
  로그: 없음

POST /items  본문 {"name":"A","qty":
  → 400 application/json
  MVC 예외: HttpMessageNotReadableException
  로그 1줄:
    WARN  DefaultHandlerExceptionResolver | Resolved [org.springframework.
      http.converter.HttpMessageNotReadableException: JSON parse error:
      Unexpected end-of-input within/between Object entries]

GET /items/abc
  → 400 application/json
  MVC 예외: MethodArgumentTypeMismatchException
  로그 1줄: WARN  DefaultHandlerExceptionResolver | Resolved […]

GET /search
  → 400 application/json
  MVC 예외: MissingServletRequestParameterException
  로그 1줄: WARN  DefaultHandlerExceptionResolver | Resolved […]

GET /boom  (Accept: text/html)
  → 500 text/html;charset=UTF-8
  본문: <html><body><h1>Whitelabel Error Page</h1><p>This application
        has no explicit mapping for /error, so you are seeing this as a
        fallback.</p>…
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

- **`IllegalArgumentException`은 500이었다.** Spring은 이 예외를 "요청이 잘못됐다"로 보지 않는다. 메서드 인자가 잘못됐다는 뜻일 뿐, 그 인자가 요청에서 왔는지 코드의 버그인지 모르기 때문이다. 400으로 보내고 싶으면 직접 정한다(4절).
- **본문 다섯 칸**(`timestamp` · `status` · `error` · `path`)에 예외 메시지는 없었다. `10.0.3.7:9000`도, SQL도 안 보인다. 메시지는 로그에만 있다.
- 브라우저처럼 `text/html`을 달라고 하면 같은 오류가 **Whitelabel 오류 페이지**(HTML)로 나갔다.

</details>

### 2-1. 본문은 `/error`가 만든다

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

1. 디스패처 서블릿은 예외를 받으면 **리졸버**(`HandlerExceptionResolver`)에게 차례로 묻는다. 순서는 advice 처리기(`ExceptionHandlerExceptionResolver`) → `@ResponseStatus` 처리기(`ResponseStatusExceptionResolver`) → Spring MVC 기본 처리기(`DefaultHandlerExceptionResolver`)다(소스 `WebMvcConfigurationSupport`).
2. 기본 처리기는 Spring MVC가 아는 예외(깨진 JSON, 타입 불일치, 빠진 파라미터, 없는 경로 등)를 400 · 404로 정하고 응답에 "오류" 표시만 한다(`sendError`). 본문은 쓰지 않는다.
3. 아무도 모르는 예외(`RuntimeException`, `IllegalArgumentException`, `BadSqlGrammarException`)는 서블릿 밖으로 나가 Tomcat이 받는다. Tomcat이 ERROR 로그를 찍고 500으로 정한다.
4. 어느 쪽이든 Tomcat은 오류 상태를 보면 **요청을 `/error`로 한 번 더 보낸다.** 이것을 오류 디스패치(포워드)라 한다. [Security 노트 4-1](../security-chain/concept.md#4-1-403이-401로-바뀌는-길)에서 403이 401로 덮인 그 바퀴다.
5. `/error`는 Boot가 등록한 `BasicErrorController`가 받는다. `Accept`가 `text/html`이면 Whitelabel HTML, 아니면 JSON을 쓴다.

### 2-2. 메시지 · 스택은 기본으로 빠진다

본문에 무엇을 넣을지는 `server.error.*` 설정이 정한다. Boot 소스(`ErrorProperties`)의 기본값과, 실행한 앱에서 읽은 값이 같았다.

| 설정                                  | 기본값  | `always`면 본문에              |
| ------------------------------------- | ------- | ------------------------------ |
| `server.error.include-message`        | `never` | `message` (예외 메시지)        |
| `server.error.include-stacktrace`     | `never` | `trace` (스택 트레이스 전체)   |
| `server.error.include-binding-errors` | `never` | `errors` (검증 실패 목록, 3절) |
| `server.error.include-exception`      | `false` | `exception` (예외 클래스 이름) |

`include-message=always`로 같은 요청을 보낸 결과다(runbook ①-2).

```text
GET /sql
  → 500 application/json
  본문: {"timestamp":"…","status":500,"error":"Internal Server Error",
        "message":"PreparedStatementCallback; bad SQL grammar [SELECT secret
        FROM member WHERE email = ?]","path":"/sql"}
```

테이블 이름과 SQL이 그대로 나갔다. `/boom`에서는 내부 주소 `10.0.3.7:9000`이 나갔다. **`always`는 개발 중 편하지만, 운영에 켜면 예외 메시지가 곧 공개 정보가 된다.** 사용자에게 보여 줄 문장은 업무 예외로 따로 만든다(4-1).

### 2-3. 로그는 상태 코드마다 다르다

위 표의 로그 열이다.

- **500은 ERROR 한 줄 + 스택**이다. 찍은 곳은 Tomcat이다(로거 이름 끝이 `[dispatcherServlet]`). 앱 코드는 아무것도 찍지 않았는데 원인이 남는다.
- **400은 WARN 한 줄, 스택 없음**이다. 기본 처리기가 `Resolved [...]`로 찍는다. 처리기 생성자가 경고 로거를 켠다(소스 `DefaultHandlerExceptionResolver`).
- **404는 아무것도 없다.** 같은 처리기가 없는 경로(`NoResourceFoundException`)만은 DEBUG로 낮춰 찍는다(소스). 스캐너가 아무 주소나 두드려도 로그가 차지 않게 한 것으로 보인다(추론).

Spring 6.1부터 없는 주소는 `NoResourceFoundException`이 된다(이 노트는 6.2.19). 정적 리소스 처리기가 마지막에 받아 "그런 파일 없음"으로 던지기 때문이다. 4절에서 이 이름이 다시 나온다.

### 2-4. MockMvc는 `/error`를 거치지 않는다

컨트롤러 테스트에 흔히 쓰는 **MockMvc**는 서블릿 컨테이너 없이 디스패처 서블릿만 부른다. 같은 앱에 같은 요청을 실제 HTTP와 MockMvc로 보냈다.

```bash
./gradlew -q errLab -Pscenario=mock
```

<details>
<summary>결과 펼치기</summary>

로그 줄은 뺐다.

```text
GET /bad
  → 500 application/json
  본문: {"timestamp":"…","status":500,"error":"Internal Server Error",
        "path":"/bad"}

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

- MockMvc에서 **처리되지 않은 예외는 `perform()`이 그대로 던진다.** 500 응답이 아니다.
- 4xx는 상태 코드만 맞고 **본문이 비어 있다.** `sendError`는 "오류"라고 표시만 하고, 본문은 `/error` 바퀴가 쓰는데 MockMvc에는 그 바퀴가 없다.
- 그래서 "오류 응답 본문"을 MockMvc로 확인할 수 있는 것은 **advice가 직접 쓴 응답뿐**이다. `/error`가 만드는 본문은 이 노트의 실험처럼 실제 포트에 띄우고 HTTP로 불러야 보인다.

---

## 3. `@Valid` 실패 — 어디서 검사하느냐로 상태가 갈린다

**Bean Validation**은 필드에 `@NotBlank` · `@Email` · `@Min` 같은 제약을 붙이고 검사하는 자바 표준이다(`jakarta.validation`). 구현체는 Hibernate Validator다. Spring Boot에서는 `spring-boot-starter-validation`을 넣어야 동작한다. 이 노트를 위해 이 의존성을 실험 소스 세트에만 받았다.

```java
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

> **예측.** `POST /members`에 `{"name":"","email":"not-an-email","age":0}`을 보낸다. 400의 본문에 `name` · `email` · `age`가 들어 있을까? 그리고 `GET /members/0`과 `GET /v/members/0`의 상태는? ① 둘 다 400 ② `@Validated` 쪽만 500 ③ `@Validated`가 없는 쪽은 검사를 안 해서 200

```bash
./gradlew -q errLab -Pscenario=valid
```

<details>
<summary>답 펼치기</summary>

본문의 `timestamp` · `error` 칸과 긴 로그는 줄였다(runbook ②).

```text
POST /members  본문 {"name":"","email":"not-an-email","age":0}
  → 400 application/json
  본문: {…,"status":400,…,"path":"/members"}
  MVC 예외: MethodArgumentNotValidException
  로그 1줄:
    WARN  DefaultHandlerExceptionResolver | Resolved
      [org.springframework.web.bind.MethodArgumentNotValidException:
      Validation failed for argument [0] … with 3 errors: [Field error in
      object 'memberForm' on field 'email': rejected value
      [not-an-email]; … default message [must be a well-formed email
      address]] …

GET /members/0
  → 400 application/json
  MVC 예외: HandlerMethodValidationException
  로그: 없음

---- 클래스에 @Validated 가 붙은 컨트롤러 ----
GET /v/members/0
  → 500 application/json
  MVC 예외: ConstraintViolationException
  로그 1줄:
    ERROR [dispatcherServlet] | … jakarta.validation.
      ConstraintViolationException: get.id: must be greater than or
      equal to 1] with root cause [스택: ConstraintViolationException]

POST /v/members  본문 {"name":"","email":"not-an-email","age":0}
  → 400 application/json
  MVC 예외: MethodArgumentNotValidException
```

쿼리 파라미터(`/members?size=0`, `@Min(1) @Max(100)`)도 경로 변수와 같았다. `@Validated`가 없으면 400, 있으면 500.

</details>

### 3-1. 틀린 필드는 본문이 아니라 로그에 있다

기본 400 본문에는 필드 이름이 없었다. 반대로 WARN 로그에는 필드 셋, 거부된 값(`rejected value [not-an-email]`), 메시지가 다 있었다. **사용자가 보낸 값이 로그에 남는다.** 비밀번호 같은 필드에 제약을 걸면 그 값도 이 줄에 찍힐 것이다(추론).

`server.error.include-binding-errors=always`를 주면 본문에 `errors`가 생긴다.

```text
  본문: {"timestamp":"…","status":400,"error":"Bad Request",
        "errors":[{"objectName":"memberForm","field":"name","rejectedValue":"",
        "codes":["NotBlank.memberForm.name","NotBlank.name",
        "NotBlank.java.lang.String","NotBlank"], …
```

필드 하나에 `objectName` · `codes` · `arguments`까지 붙은 Spring 내부 구조다. 클라이언트가 쓰기 좋은 모양이 아니다. 필드 목록은 4-1처럼 advice에서 직접 만든다.

### 3-2. 경로 변수 검사는 Spring 6.1부터 MVC가 한다

`@PathVariable @Min(1)`은 Spring 6.1부터 디스패처 서블릿이 컨트롤러를 부르기 전에 검사한다(**메서드 검증**). 실패하면 `HandlerMethodValidationException`, 400이다.

이 400은 **로그가 한 줄도 없었다.** 이 예외는 `ResponseStatusException`의 자식이다. 그래서 기본 처리기보다 앞선 `@ResponseStatus` 처리기가 받는다. 이 처리기는 경고 로거를 켜지 않는다(둘 다 소스). 같은 "검증 실패 400"인데 본문 검증은 WARN이 남고 경로 변수 검증은 아무것도 안 남는다.

### 3-3. `@Validated`를 붙이면 500이 된다

클래스에 `@Validated`가 있으면 Spring은 그 빈을 **AOP 프록시**로 감싸 메서드를 부를 때 검사한다(`MethodValidationPostProcessor`). 프록시가 던지는 것은 Bean Validation 표준 예외 `ConstraintViolationException`이다. Spring MVC의 리졸버 셋 중 아무도 이 예외를 모른다. 그래서 2절의 `RuntimeException`과 똑같이 500 + ERROR가 됐다.

6.1의 내장 메서드 검증은 클래스에 `@Validated`가 있으면 **꺼진다.** 같은 인자를 두 번 검사하지 않으려고 프록시에 맡긴다(소스 `HandlerMethod`의 주석). 6.1 이전에는 경로 변수 검증이 프록시로만 됐기 때문에, 오래된 컨트롤러에는 클래스 `@Validated`가 흔하다(Spring 문서 기준).

`@RequestBody @Valid`는 `@Validated`가 있어도 400이었다. 본문 검사는 프록시가 아니라 인자를 만드는 단계(argument resolver)에서 먼저 일어나기 때문이다. 고치는 길은 둘이다. `@Validated`를 지우거나(6.1 이상), advice에서 `ConstraintViolationException`을 400으로 바꾼다(4-1).

---

## 4. `@RestControllerAdvice`로 한 형식 만들기

`@RestControllerAdvice`는 모든 컨트롤러에 공통으로 붙는 예외 처리기 모음이다(`@ControllerAdvice` + `@ResponseBody`, [Spring 기초 6절](../spring-fundamentals/concept.md#조합-공식)). 안의 `@ExceptionHandler(타입)` 메서드가 그 타입의 예외를 받아 응답을 만든다. 2절의 리졸버 순서에서 맨 앞이다.

흔한 첫 시도다(`Advices.NaiveAdvice`, 프로필 `naive`).

```java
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
        return ResponseEntity.status(500)
                .body(Map.of("code", "ERROR", "message", e.getMessage()));
    }
}
```

> **예측.** 이 advice를 켜고 2절의 요청을 다시 보낸다. 없는 주소 `/nope`과 `q`를 뺀 `/search`는 몇이 될까? ① 2절 그대로 404 · 400 ② 둘 다 500. 그리고 `/sql`의 500은 로그에 몇 줄 남을까?

```bash
./gradlew -q errLab -Pscenario=advice
```

<details>
<summary>답 펼치기</summary>

runbook ③. 본문은 그대로, 줄만 접었다.

```text
GET /sold-out
  → 400 application/json
  본문: {"message":"재고가 없다","code":"SOLD_OUT"}
  로그: 없음

POST /members  본문 {"name":"","email":"not-an-email","age":0}
  → 400 application/json
  본문: {"fields":["age","email","name"],"code":"INVALID"}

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

GET /search
  → 500 application/json
  본문: {"message":"Required request parameter 'q' for method parameter
        type String is not present","code":"ERROR"}
```

`/items/abc`와 깨진 JSON도 500이었다. 이 시나리오의 요청 여덟 개 모두 로그가 **0줄**이었다.

</details>

`Exception` 처리기가 세 가지를 망가뜨렸다.

1. **4xx가 500이 됐다.** advice 처리기는 리졸버 순서의 맨 앞이다. `NoResourceFoundException` · `MissingServletRequestParameterException`도 `Exception`의 자식이니, Spring MVC 기본 처리기가 보기 전에 `all`이 먼저 잡았다. 클라이언트는 자기 잘못을 서버 장애로 알고, 5xx 지표가 오른다.
2. **SQL이 새었다.** `e.getMessage()`를 그대로 실었다. 2-2의 `include-message=always`와 같은 결과다.
3. **로그가 사라졌다.** 2절에서는 Tomcat이 500을 ERROR + 스택으로 남겼다. 이제는 advice가 응답을 만들어 예외가 Tomcat까지 가지 않는다. advice가 안 찍으면 **아무도 안 찍는다.** `/sql`이 왜 실패했는지 알 길이 없다.

### 4-1. `ResponseEntityExceptionHandler`를 상속하고, 업무 / 시스템 예외를 나눈다

Spring은 MVC 예외를 원래 상태 코드로 바꿔 주는 advice 부모 클래스 `ResponseEntityExceptionHandler`를 준다. 상속하면 깨진 JSON · 타입 불일치 · 없는 주소 같은 예외를 부모가 먼저 처리한다. 본문은 4-2의 `ProblemDetail`이다. 나머지는 둘로 나눈다(`Advices.ApiErrors`, 프로필 `handler`, 줄였다).

```java
@RestControllerAdvice
class ApiErrors extends ResponseEntityExceptionHandler {

    /** 업무 예외: 보여도 되는 메시지와 code. 정상적인 거절이라 안 찍는다 */
    @ExceptionHandler(BusinessException.class)
    ProblemDetail business(BusinessException e) {
        return problem(HttpStatus.CONFLICT, e.code, e.getMessage());
    }

    /** @Validated 프록시가 던지는 것(3-3) */
    @ExceptionHandler(ConstraintViolationException.class)
    ProblemDetail violation(ConstraintViolationException e) { … 400 … }

    /** 시스템 예외: 내부 메시지는 싣지 않는다. 원인째 한 번 찍는다 */
    @ExceptionHandler(Exception.class)
    ProblemDetail unknown(Exception e) {
        String errorId = UUID.randomUUID().toString().substring(0, 8);
        log.error("처리하지 못한 예외 errorId={}", errorId, e);
        ProblemDetail p = problem(HttpStatus.INTERNAL_SERVER_ERROR,
                "INTERNAL", "서버 오류. 문의할 때 errorId를 알려 준다");
        p.setProperty("errorId", errorId);
        return p;
    }

    /** 부모가 처리하는 @Valid 본문 실패에 필드 목록을 더한다 */
    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(…) { … }
}
```

```bash
./gradlew -q errLab -Pscenario=handler
```

<details>
<summary>결과 펼치기</summary>

모든 응답의 `Content-Type`이 `application/problem+json`이었다. 본문의 `"type":"about:blank"`와 `"instance"`는 뺐다(runbook ④).

| 요청                       | 상태 | 본문 (줄임)                                                            | 로그             |
| -------------------------- | ---- | ---------------------------------------------------------------------- | ---------------- |
| `/sold-out` (업무 예외)    | 409  | `"detail":"재고가 없다","code":"SOLD_OUT"`                             | 없음             |
| `POST /members` (`@Valid`) | 400  | `"code":"INVALID","errors":["age: must be …","email: …","name: …"]`    | 없음             |
| `/v/members/0`             | 400  | `"code":"INVALID","errors":["id: must be greater than or equal to 1"]` | 없음             |
| `/members/0`               | 400  | `"title":"Bad Request","detail":"Validation failure"` — `code` 없음    | 없음             |
| `/nope`                    | 404  | `"detail":"No static resource nope."`                                  | 없음             |
| `/items/abc`               | 400  | `"detail":"Failed to convert 'id' with value: 'abc'"`                  | 없음             |
| `/search`                  | 400  | `"detail":"Required parameter 'q' is not present."`                    | 없음             |
| 깨진 JSON                  | 400  | `"detail":"Failed to read request"`                                    | 없음             |
| `/bad`                     | 500  | `"detail":"서버 오류. 문의할 때 errorId를 알려 준다","errorId":"…"`    | ERROR 1줄 + 스택 |
| `/sql`                     | 500  | `/bad`와 같은 문장, 다른 `errorId`                                     | ERROR 1줄 + 스택 |

</details>

- MVC 예외는 원래 상태(404 · 400)로 돌아왔다. SQL은 사라졌고, 로그에는 `errorId`와 함께 원인(`BadSqlGrammarException ← JdbcSQLSyntaxErrorException`)이 남았다. 사용자가 `errorId`를 알려 주면 로그에서 그 줄을 찾는다.
- **아직 한 형식이 아니다.** `/members/0`(3-2의 `HandlerMethodValidationException`)은 부모의 기본 처리로 나가서 `code`도 필드 목록도 없다. 부모가 처리하는 예외는 부모의 모양으로 나간다. 맞추려면 그 메서드도 오버라이드한다(아래 직접 해 보기).
- **4xx의 WARN이 사라졌다.** 부모가 처리하면 2-3의 기본 처리기 로그도 없다. 잘못된 요청이 얼마나 오는지는 로그 대신 지표(상태 코드별 요청 수)로 본다.
- `/bad`(`IllegalArgumentException`)는 일부러 500으로 뒀다. 라이브러리 버그도 이 예외를 던진다. 요청 값이 잘못된 경우는 검증(3절)이나 업무 예외로 표현한다.

> **직접 해 보기.** `ApiErrors`에 `handleHandlerMethodValidationException`을 오버라이드해서 `/members/0`도 `"code":"INVALID","errors":["id: must be greater than or equal to 1"]`로 나가게 한다. 힌트: `e.getParameterValidationResults()`의 각 결과에서 `getMethodParameter().getParameterName()`과 `getResolvableErrors()`의 `getDefaultMessage()`를 꺼낸다. `-Pscenario=handler`의 `/members/0` 줄로 확인한다. 이 답으로 실제로 위 본문이 나오는 것을 확인했다. 끝나면 `git restore`로 되돌린다.

### 4-2. ProblemDetail과 `spring.mvc.problemdetails.enabled`

**ProblemDetail**은 HTTP API 오류 본문의 표준 모양(RFC 9457, 이전 RFC 7807)이다. `type` · `title` · `status` · `detail` · `instance` 다섯 칸에 필요한 칸(`code`, `errors`)을 더한다. `Content-Type`은 `application/problem+json`이다. 클라이언트가 "이 응답은 오류 본문"임을 헤더로 안다.

advice를 직접 만들지 않고 설정 한 줄로 켤 수도 있다. 기본값은 `false`다(실행한 앱에서 읽었다). `true`면 Boot가 `ResponseEntityExceptionHandler`를 상속한 advice 하나를 대신 등록한다. 내 `ResponseEntityExceptionHandler`가 이미 있으면 등록하지 않는다(소스 `WebMvcAutoConfiguration`).

```bash
./gradlew -q errLab -Pscenario=problem
```

<details>
<summary>결과 펼치기</summary>

runbook ⑤.

```text
spring.mvc.problemdetails.enabled=true

GET /nope       → 404 application/problem+json
GET /items/abc  → 400 application/problem+json
POST /members   → 400 application/problem+json
  본문: {"type":"about:blank","title":"Bad Request","status":400,
        "detail":"Invalid request content.","instance":"/members"}
GET /v/members/0 → 500 application/json
  본문: {"timestamp":"…","status":500,"error":"Internal Server Error",
        "path":"/v/members/0"}
GET /bad        → 500 application/json   (위와 같은 /error 본문)
```

(한 요청을 한 줄로 모았다. 원본은 2절과 같은 꼴이다.)

</details>

MVC 예외는 problem+json이 됐다. 그런데 `ConstraintViolationException`과 내 예외는 여전히 2절의 `/error` JSON으로 나갔다. **한 API에 오류 본문 모양이 둘이다.** 설정만으로는 형식이 하나로 모이지 않는다. 내 예외까지 한 형식이어야 하면 4-1처럼 advice를 직접 쓴다.

### 4-3. 처리기 둘이 같은 예외를 잡을 수 있으면

`IllegalArgumentException`은 `RuntimeException`의 자식이다. 둘 다 받을 수 있는 처리기가 있으면 누가 받을까. 네 가지로 돌렸다.

```bash
./gradlew -q errLab -Pscenario=order
```

<details>
<summary>결과 펼치기</summary>

runbook ⑥. 각 처리기는 자기 이름을 본문으로 돌려준다.

| 설정                                                                        | `GET /bad`의 응답           |
| --------------------------------------------------------------------------- | --------------------------- |
| (a) advice 하나 안에 `RuntimeException` · `IllegalArgumentException` 처리기 | 400 `OneAdvice.iae`         |
| (b) advice 둘, `RuntimeAdvice` 순서 1 · `IaeAdvice` 순서 2                  | 500 `RuntimeAdvice.runtime` |
| (c) advice 둘, `RuntimeAdvice` 순서 2 · `IaeAdvice` 순서 1                  | 400 `IaeAdvice.iae`         |
| (d) advice 둘, 순서를 안 정함                                               | 400 `IaeAdvice.iae`         |
| (d)에서 `IaeAdvice`의 이름만 `ZzIaeAdvice`로 바꿈(임시로 고쳐 돌림)         | 500 `RuntimeAdvice.runtime` |

</details>

- **advice 하나 안에서는 가장 가까운 타입**이 이긴다(a).
- **advice가 둘이면 advice 순서가 먼저다.** 앞선 advice에 받을 수 있는 처리기가 하나라도 있으면, 뒤 advice의 더 구체적인 처리기는 보지도 않는다(b).
- **순서를 안 정하면 클래스 이름이 정했다**(d). 이름만 바꿨더니 결과가 뒤집혔다. 이 실험에서는 스캔 순서가 이름순이었던 것으로 보인다(추론). 운영 코드에서 이런 우연에 기대면, 누가 advice 하나를 더하거나 이름을 바꿀 때 응답이 바뀐다.

규칙: **advice는 하나로 모은다.** 라이브러리 advice와 섞여 둘 이상이어야 하면 `@Order`를 단다.

---

## 5. advice가 못 잡는 것 — 필터 · 커밋된 응답 · `@Async`

advice는 디스패처 서블릿 **안에서** 난 예외만 받는다. 4-1의 `ApiErrors`를 켠 채로, 그 밖에서 실패하는 넷을 돌린다.

- `/filtered/x` — 디스패처 서블릿 앞의 필터가 던진다(토큰 해석 같은 일).
- `/rows?n=…&failAt=…` — n행 목록을 JSON으로 돌려준다. `failAt`번째 행의 getter가 던진다. 컨트롤러는 끝났고, **응답을 쓰는 도중**의 실패다.
- `/flushed` — 본문을 조금 쓰고 `flushBuffer()`로 내보낸 뒤 던진다.
- `/async` — `@Async` 메서드를 부르고 바로 "접수됨"을 돌려준다. 그 메서드가 다른 스레드에서 던진다.

> **예측.** `/rows?n=5000&failAt=4000`. 4,000번째 행에서 예외가 난다. 클라이언트가 받는 것은? ① 500 + ProblemDetail ② 200 + 중간에 끊긴(파싱 안 되는) JSON ③ 200 + 파싱되는 JSON ④ 연결 오류. `n=20&failAt=10`이면?

```bash
./gradlew -q errLab -Pscenario=outside
```

<details>
<summary>답 펼치기</summary>

runbook ⑦. 네 번 돌려 바이트 수까지 같았다.

```text
GET /filtered/x
  → 500 application/json
  본문: {"timestamp":"…","status":500,"error":"Internal Server Error",
        "path":"/filtered/x"}
  MVC 예외: (없음)
  로그 1줄:
    ERROR [dispatcherServlet] | Servlet.service() for servlet
      [dispatcherServlet] in context with path [] threw exception [스택:
      IllegalStateException]

GET /rows?n=20&failAt=10
  → 500 application/problem+json
  본문: {"type":"about:blank","title":"Internal Server Error","status":500,
        "detail":"Failed to write request","instance":"/rows"}
  MVC 예외: HttpMessageNotWritableException
  로그: 없음

GET /rows?n=5000&failAt=4000
  → 200 application/json · Transfer-Encoding: chunked
  받은 본문 121,768바이트 · 행 4000개, 그중 3999개에 name
  끝: o":3999,"name":"item-3999"},{"no":4000}]
  읽기: 정상 종료
  JSON 으로 읽기: 된다 (배열 길이 4000)
  MVC 예외: HttpMessageNotWritableException
  로그 1줄:
    WARN  Advices$ApiErrors | Response already committed. Ignoring:
      org.springframework.http.converter.HttpMessageNotWritableException:
      Could not write JSON: 4000번째 행에서 실패

GET /flushed
  → 200 text/plain;charset=UTF-8 · Transfer-Encoding: chunked
  받은 본문 10바이트
  읽기: 예외 — IOException: closed
  로그 4줄:
    ERROR Advices$ApiErrors | 처리하지 못한 예외 errorId=… [스택:
      IllegalStateException]
    WARN  ExceptionHandlerExceptionResolver | Failure in @ExceptionHandler
      …Advices$ApiErrors#unknown(Exception) [스택:
      HttpMessageNotWritableException]
    ERROR [dispatcherServlet] | … [Request processing failed:
      java.lang.IllegalStateException: flush 뒤에 실패] …
    WARN  Advices$ApiErrors | Response already committed. Ignoring: …

GET /async
  → 200 text/plain;charset=UTF-8
  본문: 접수됨
  로그 1줄:
    ERROR SimpleAsyncUncaughtExceptionHandler | Unexpected exception
      occurred invoking async method: public void
      com.example.demo.notes.err.ErrApp$AsyncWork.fire() [스택:
      IllegalStateException]

GET /async-future
  → 200 text/plain;charset=UTF-8
  본문: 접수됨
  로그: 없음
(0.5초 뒤)
  로그: 없음
```

</details>

### 5-1. 필터의 예외는 `/error` 모양으로 나간다

필터는 디스패처 서블릿 바깥이다([Spring 기초 5절](../spring-fundamentals/concept.md#filter와-interceptor의-차이)). `MVC 예외: (없음)` — 디스패처 서블릿은 이 예외를 보지 못했다. Tomcat이 받아 2절처럼 `/error` 바퀴를 돌렸다. 그래서 본문이 `ApiErrors`의 problem+json이 아니라 2절의 JSON이다. **같은 API에서 필터 실패만 다른 모양으로 나간다.**

Spring Security의 401 · 403도 필터에서 정해진다. 그쪽은 Security가 따로 응답을 쓰는 곳(`AuthenticationEntryPoint` · `AccessDeniedHandler`)이 있다. [Security 노트 4-1](../security-chain/concept.md#4-1-403이-401로-바뀌는-길)과 [5절](../security-chain/concept.md#5-내-필터--몇-번-어디서-도나)을 본다. 내 필터라면 필터 안에서 직접 응답을 쓰거나, 예외를 요청 속성에 담아 넘기는 방법이 있다(재지 않았다).

### 5-2. 응답이 커밋된 뒤에는 상태 코드를 못 바꾼다

상태 코드와 헤더는 본문보다 먼저 나간다. 한번 클라이언트로 보낸 뒤에는 되돌릴 수 없다. 이 시점을 **커밋**이라 한다. Tomcat은 본문을 응답 버퍼(기본 8KB, 소스 `OutputBuffer`)에 모으다가, 버퍼가 차거나 `flush`하면 커밋한다.

- **20행**(약 500바이트)은 버퍼 안에서 실패했다. 아직 커밋 전이라 부모 처리기가 500 ProblemDetail로 바꿨다. 그런데 **로그가 없다.** `HttpMessageNotWritableException`은 부모가 처리하는 예외라 `unknown`의 `log.error`까지 오지 않았다. 4-1의 "시스템 예외는 원인째 한 번 찍는다"에 구멍이 있다.
- **5,000행**은 4,000번째에서 실패했을 때 이미 12만 바이트를 보낸 뒤였다. 상태 200은 나갔다. 부모 처리기는 "이미 커밋됐다"는 WARN 한 줄만 찍고 손을 뗐다. **클라이언트는 200과 파싱되는 JSON 배열 4,000개를 받았다.** 마지막 행은 `name`이 없고, 4,001 ~ 5,000번째 행은 없다. Jackson은 생성기를 닫을 때 열린 괄호를 자동으로 닫는다(`AUTO_CLOSE_JSON_CONTENT`, 기본 켜짐, 소스). 그래서 끊긴 자리가 정상 JSON처럼 보였다.
- **`/flushed`**는 클라이언트가 10바이트를 받은 뒤 `IOException: closed`를 받았다. 끝을 알리는 조각 없이 연결이 닫혔다. 서버 로그는 4줄이었다. advice가 오류 본문을 쓰려다 실패하고(`Failure in @ExceptionHandler`), Tomcat도 찍었다.

5,000행 경우가 가장 위험하다. **상태도 200, JSON도 정상이라 클라이언트가 실패를 알 방법이 없다.** 서버에도 스택 없는 WARN 한 줄뿐이다. 큰 목록은 직렬화 전에 실패할 일을 끝낸다. getter에서 계산 · 지연 로딩을 하지 않고, 응답용 DTO를 컨트롤러 안에서 다 채운 뒤 돌려준다. 그리고 목록 크기를 페이지로 자른다.

### 5-3. `@Async`의 예외는 요청과 따로 산다

`/async`는 200 "접수됨"이 먼저 나갔다. 예외는 다른 스레드에서 났고, `SimpleAsyncUncaughtExceptionHandler`가 ERROR로 찍었다. 반환형이 `void`일 때 Spring이 쓰는 기본 처리기다. 요청 · 응답과는 이미 관계가 없어서 advice도 오류 응답도 없다.

`CompletableFuture`를 돌려주는 `@Async`는 **아무것도 안 남았다.** 예외는 future 안에 담겼고, 아무도 그 future를 보지 않았다. 반환값을 버리는 비동기 호출은 실패도 버린다. 비동기 작업은 그 작업 안에서 실패를 처리(찍기 · 재시도 · 상태 저장)한다.

---

## 6. 트랜잭션과 함께 — 409로 바꿔도 커밋될 수 있다

`@Transactional` 서비스가 행을 넣고 업무 예외를 던진다. advice(4-1의 `ApiErrors`)가 그 예외를 409로 바꾼다. 업무 예외를 언체크와 체크 두 가지로 만들었다(`Extras.OrderService`).

```java
@Transactional
public void placeUnchecked(String item) {
    jdbc.update("INSERT INTO orders(item) VALUES (?)", item);
    throw new BusinessException("SOLD_OUT", "재고가 없다");        // 언체크
}

@Transactional
public void placeChecked(String item) throws CheckedBusinessException {
    jdbc.update("INSERT INTO orders(item) VALUES (?)", item);
    throw new CheckedBusinessException("SOLD_OUT", "재고가 없다"); // 체크
}
```

> **예측.** 두 요청 모두 클라이언트는 409 "재고가 없다"를 받는다. 요청 뒤 `orders` 행 수는 각각 늘었을까? 기초 08 3절의 "기억할 것"을 떠올린다.

```bash
./gradlew -q errLab -Pscenario=tx
```

<details>
<summary>답 펼치기</summary>

runbook ⑧. 본문은 줄였다.

```text
POST /orders/unchecked
  → 409 application/problem+json
  본문: {…,"status":409,"detail":"재고가 없다",…,"code":"SOLD_OUT"}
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

세 번째는 같은 체크 예외에 `@Transactional(rollbackFor = Exception.class)`를 단 것이다.

</details>

**응답은 셋 다 같은 409인데, 체크 예외만 행이 남았다.** 롤백할지는 예외가 `@Transactional` 프록시를 빠져나가는 순간 예외 종류로 정해진다. 기본은 언체크면 롤백, 체크면 커밋이다([기초 08 3절](../basics/08-exceptions.md#3-체크-예외와-언체크-예외--컴파일러가-강제하느냐), [실패 신호 3-4](../failure-signals/concept.md#3-4-rollbackfor는-체크-예외만-고친다)). advice는 그 **뒤**에 예외를 받는다. 이미 커밋된 뒤에 409를 쓴 것이다.

"오류 응답이 나갔으니 저장도 안 됐겠지"는 성립하지 않는다. 응답 코드는 advice가, 커밋은 트랜잭션 경계가 따로 정한다. 업무 예외는 언체크로 만들거나, 체크라면 `rollbackFor`를 단다.

---

## 7. 로그 두 번 — 찍고 다시 던지면

같은 `/boom`(`RuntimeException`)과, 서비스가 `log.error` 후 다시 던지는 `POST /pay`를 네 가지 advice로 보낸다.

```java
// (b) advice 가 찍고 다시 던진다
@ExceptionHandler(Exception.class)
ResponseEntity<…> all(Exception e) throws Exception {
    log.error("advice 가 잡은 예외", e);
    throw e;
}

// POST /pay 의 서비스
try { … } catch (IllegalStateException e) {
    log.error("결제 실패", e);
    throw e;
}
```

> **예측.** (b)에서 `/boom` 하나에 스택이 붙은 ERROR가 몇 줄 남을까? ① 1 ② 2 ③ 3. `/pay`라면?

```bash
./gradlew -q errLab -Pscenario=log
```

<details>
<summary>답 펼치기</summary>

runbook ⑨. 로그 줄만 모았다. 모든 줄에 스택 트레이스가 붙어 있었다.

| advice                      | `/boom` 로그                | `/pay` 로그                            | 응답              |
| --------------------------- | --------------------------- | -------------------------------------- | ----------------- |
| (a) 없음                    | Tomcat 1                    | 서비스 1 · Tomcat 1 = **2**            | 500 `/error`      |
| (b) `log.error` + 다시 던짐 | advice 1 · Tomcat 1 = **2** | 서비스 1 · advice 1 · Tomcat 1 = **3** | 500 `/error`      |
| (c) `log.error` + 500 응답  | advice 1                    | 서비스 1 · advice 1 = 2                | 500 advice 본문   |
| (d) 4-1의 `ApiErrors`       | advice 1                    | 서비스 1 · advice 1 = 2                | 500 ProblemDetail |

(d)에서 `/sold-out`(업무 예외 409)은 0줄이었다.

</details>

- advice가 다시 던지면 예외는 리졸버를 빠져나가 Tomcat까지 간다. Tomcat이 한 번 더 찍는다(2-3). 처리기가 **같은 예외**를 다시 던질 때는 `Failure in @ExceptionHandler` 경고가 없었다. Spring은 처리기가 던진 예외가 원래 예외와 같으면 이 경고를 건너뛴다(소스 `ExceptionHandlerExceptionResolver`). 5-2의 `/flushed`처럼 **다른** 예외가 나면 경고가 붙는다.
- 서비스가 찍고 던지면, advice를 어떻게 짜도 한 줄이 더 붙는다.
- 같은 스택이 두세 번 찍히면 로그 양이 그만큼 늘고([관측 비용 노트 5절](../observability/concept.md#5-예외-로그--스택-트레이스-한-번)), 알람이 같은 장애를 두세 건으로 센다.

규칙 한 줄: **예외는 처리하는 곳 한 곳에서 한 번 찍는다. 던질 거면 찍지 않고, 찍었으면 던지지 않는다.** 웹 요청에서 "처리하는 곳"은 대개 advice다. 4-1처럼 시스템 예외는 advice에서 원인째 한 번, 업무 예외는 찍지 않는다.

---

## 8. 할 수 있다 · PR에서 물어볼 것

이 노트를 끝내면 손으로 할 수 있는 것. 명령과 출력은 [runbook.md](runbook.md)에 있다.

- [ ] **노트를 닫고** 2절의 요청 일곱 개가 각각 몇 번 상태로 나가는지 적고, `IllegalArgumentException`이 500인 이유를 리졸버 순서로 설명한다(2-1).
- [ ] 4-1의 직접 해 보기를 끝내고, `-Pscenario=handler`에서 `/members/0`의 본문이 `/v/members/0`과 같은 모양인지 확인한다(4-1).
- [ ] `@ExceptionHandler(Exception.class)`만 있는 advice를 보고, 망가지는 세 가지(4xx → 500, 메시지 유출, 로그 사라짐)를 `-Pscenario=advice` 출력으로 짚는다(4).
- [ ] `/rows?n=5000&failAt=4000`이 왜 200과 정상 JSON이 되는지 커밋과 Jackson 자동 닫기로 설명한다(5-2).
- [ ] 6절 출력의 "응답 409인데 행 1"을 롤백 규칙과 advice가 끼는 시점으로 설명한다(6).

PR에서 이런 코드를 보면 물어볼 것.

| 코드                                                  | 물어볼 것                                                                                                   |
| ----------------------------------------------------- | ----------------------------------------------------------------------------------------------------------- |
| `@ExceptionHandler(Exception.class)` + `extends` 없음 | 없는 주소 · 깨진 JSON이 500이 되지 않나? 로그는 누가 찍나?(4)                                               |
| 응답 본문에 `e.getMessage()`                          | SQL · 내부 주소가 나가지 않나? 업무 예외의 메시지만 싣나?(2-2, 4)                                           |
| `server.error.include-message=always` (운영 설정)     | 예외 메시지가 그대로 공개되는데 괜찮나?(2-2)                                                                |
| 컨트롤러 클래스의 `@Validated`                        | 경로 변수 · 파라미터 검증 실패가 500이 된다. 지우거나 `ConstraintViolationException`을 400으로 바꾸나?(3-3) |
| `@RestControllerAdvice`가 둘 이상, `@Order` 없음      | 같은 예외를 둘 다 받을 수 있나? 지금은 이름순 우연이다(4-3)                                                 |
| 큰 목록을 그대로 반환, getter에서 계산 · 지연 로딩    | 직렬화 중 실패하면 200 + 잘린 JSON이다. DTO를 다 채우고 돌려주나?(5-2)                                      |
| 반환값을 버리는 `CompletableFuture` `@Async`          | 실패하면 아무 로그도 안 남는다. 어디서 처리하나?(5-3)                                                       |
| `@Transactional` 서비스의 체크 업무 예외              | advice가 4xx로 바꿔도 커밋된다. `rollbackFor`는?(6)                                                         |
| `log.error(…, e); throw e;`                           | 위에서 또 찍지 않나? 한 곳에서만 찍나?(7)                                                                   |

---

## 9. 핵심 정리 · 지금은 건너뛰어도 되는 것

<details>
<summary>핵심 정리 (복습용, 1절 답 맞춰 보기)</summary>

1. `IllegalArgumentException`은 500이었다. Spring MVC의 리졸버 셋 중 아무도 모르는 예외는 Tomcat까지 가서 500이 된다. 400은 깨진 JSON · 타입 불일치 · 빠진 파라미터처럼 Spring이 아는 예외만이다.
2. 기본 본문은 `timestamp` · `status` · `error` · `path`뿐이다. `include-message` · `include-stacktrace` · `include-binding-errors`의 기본값은 모두 `never`다. `always`로 바꾸면 SQL과 내부 주소가 본문에 나갔다.
3. `Accept: text/html`이면 같은 500이 Whitelabel HTML로 나갔다. 본문은 컨트롤러가 아니라 Tomcat이 다시 보낸 `/error` 요청(`BasicErrorController`)이 만든다.
4. MockMvc에는 `/error` 바퀴가 없다. 4xx는 본문이 비고, 처리 못 한 예외는 `perform()`이 던진다.
5. `@Valid` 실패 400 본문에 필드 이름은 없었다. 필드와 거부된 값은 WARN 로그에만 있었다. `include-binding-errors=always`의 `errors`는 Spring 내부 구조다.
6. 클래스에 `@Validated`가 있으면 경로 변수 `@Min` 실패가 `ConstraintViolationException` → **500**이었다. 없으면 Spring 6.1의 메서드 검증이 `HandlerMethodValidationException` → 400(로그 없음). `@RequestBody @Valid`는 어느 쪽이든 400.
7. `Exception` 처리기 하나만 둔 advice는 404 · 400을 **500**으로 바꿨고, SQL을 본문에 실었고, 로그를 0줄로 만들었다. `ResponseEntityExceptionHandler`를 상속하면 MVC 예외는 원래 상태로 돌아온다. `spring.mvc.problemdetails.enabled`의 기본값은 `false`이고, 켜도 내 예외는 `/error` 모양이었다.
8. 한 advice 안에서는 가까운 타입이, advice 둘 사이에서는 **advice 순서**가 먼저였다. 순서가 없으면 클래스 이름을 바꾸자 결과가 뒤집혔다.
9. 필터의 예외는 advice를 거치지 않고 `/error` 모양 500으로 나갔다.
10. 4,000번째 행 실패: **200 + 파싱되는 JSON 4,000개**(마지막 행은 반쪽). 응답이 이미 커밋돼 상태를 못 바꿨고, Jackson이 괄호를 닫았다. 서버에는 스택 없는 WARN 한 줄. 20행 중 10번째 실패는 커밋 전이라 500 ProblemDetail이었지만 로그가 없었다.
11. 언체크 업무 예외는 롤백(행 0), **체크 업무 예외는 커밋(행 1)**. 응답은 둘 다 409. 롤백은 advice보다 먼저, 트랜잭션 경계에서 정해진다.
12. advice가 찍고 다시 던지면 2줄(advice · Tomcat), 서비스까지 찍으면 3줄. 처리하는 곳 한 곳에서 한 번 찍는다.

</details>

**지금은 건너뛰어도 되는 것**

| 지금은 건너뛰어도 되는 것                                                      | 언제 볼까                                                                                                                     |
| ------------------------------------------------------------------------------ | ----------------------------------------------------------------------------------------------------------------------------- |
| `ErrorController` · `ErrorAttributes`를 직접 바꾸기                            | 필터 · Security에서 난 오류까지 `/error` 본문을 내 형식으로 맞춰야 할 때(5-1). 재지 않았다                                    |
| 오류 메시지 국제화(`MessageSource`, `ProblemDetail`의 `title` · `detail` 코드) | 검증 메시지를 한국어 · 여러 언어로 내보내야 할 때. 지금 메시지는 Hibernate Validator 기본 영어다                              |
| `@ResponseStatus`를 단 예외 클래스                                             | advice 없이 예외 하나를 특정 상태로 보내고 싶을 때. 2-1의 두 번째 리졸버가 처리한다                                           |
| 컨트롤러 안의 `@ExceptionHandler`                                              | 한 컨트롤러만 다른 형식이 필요할 때. advice보다 먼저 본다(Spring 문서 기준, 재지 않았다)                                      |
| `spring-boot-starter-validation` 없이 `@Valid`                                 | 검증이 조용히 안 될 때. 검증기 구현체가 없으면 검사하지 않는다(Boot 문서 기준, 재지 않았다)                                   |
| 검증 그룹(`groups`) · 사용자 정의 제약                                         | 같은 DTO를 등록 · 수정에서 다르게 검사해야 할 때                                                                              |
| `AsyncUncaughtExceptionHandler` 바꾸기 · `@Async`의 실행기                     | 비동기 작업 실패를 알람으로 받아야 할 때(5-3)                                                                                 |
| WebFlux의 오류 처리(`WebExceptionHandler`)                                     | 리액티브 스택으로 API를 만들 때. 이 노트는 서블릿(MVC)만 다룬다                                                               |
| 지표에 예외 이름 붙이기(`http.server.requests`의 `exception` 태그)             | 4-1 뒤 4xx 로그가 사라져서 잘못된 요청 수를 지표로 봐야 할 때 → [관측 비용 노트](../observability/concept.md)                 |
| 내 예외 계층 설계(업무 예외의 `code` 체계)                                     | 프로젝트의 오류 코드 표를 정할 때 → [기초 08 지금은 건너뛰어도 되는 것](../basics/08-exceptions.md#지금은-건너뛰어도-되는-것) |

**이 노트가 확인하지 못한 것**

- **실제 Security · 게이트웨이.** 5-1은 내 필터 하나로만 쟀다. 리버스 프록시(nginx 등)가 5xx 본문을 자기 페이지로 바꾸는 경우도 보지 않았다.
- **커밋 문턱.** 20행(커밋 전)과 4,000행(커밋 뒤) 두 점만 봤다. 몇 바이트에서 커밋되는지는 Tomcat 버퍼 기본값을 소스로 봤을 뿐 재지 않았다. `server.tomcat` 설정이나 압축(gzip)을 켜면 달라질 수 있다.
- **HTTP/2.** 클라이언트를 HTTP/1.1로 고정했다. 5-2의 `/flushed`가 HTTP/2에서 어떻게 보이는지(스트림 리셋 등)는 모른다.
- **클라이언트 라이브러리마다의 반응.** 끊긴 응답을 `HttpClient`로만 읽었다. 브라우저 · RestClient · 프런트 라이브러리가 `IOException: closed`를 어떻게 보이는지는 재지 않았다.
- **`@Async` 실행기 설정.** Boot 기본 실행기로만 돌렸다.

**더 보기**

- [runbook.md](runbook.md) — 명령 · 원본 출력 · 확인한 것과 추론
- 실험 코드: [`src/err/java/com/example/demo/notes/err/`](../../../src/err/java/com/example/demo/notes/err/README.md)
- 관련: [Security 노트 4-1](../security-chain/concept.md#4-1-403이-401로-바뀌는-길) — `/error` 바퀴가 403을 401로 덮는 길 · [실패 신호 노트 9절](../failure-signals/concept.md#9-고치기--통합-메서드에서-실패-신호를-하나로) — 실패를 업무 예외 하나로 · [관측 비용 노트 5절](../observability/concept.md#5-예외-로그--스택-트레이스-한-번) — 스택 트레이스 한 줄의 비용

**이전 / 다음**

- 이전: [Spring 기초](../spring-fundamentals/concept.md) — 디스패처 서블릿과 어노테이션 지도
- 같은 부모의 실무 노트: [Spring Security 필터 체인](../security-chain/concept.md) — 디스패처 서블릿 앞의 필터에서 정해지는 401 · 403
- 다음: [스레드 모델](../thread-model/concept.md) — 요청 하나를 누가(어느 스레드가) 처리하나
