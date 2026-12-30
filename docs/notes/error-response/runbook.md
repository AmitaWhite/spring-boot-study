# 예외가 HTTP 응답이 될 때 — 런북

[concept.md](concept.md)의 실험을 돌리는 절차와, 2026-12-25 새벽(00:42 ~ 00:48, `sec`는 머리 줄을 고친 뒤 01:49)에 이 맥에서 얻은 출력이다. 그 전에 시나리오마다 1 ~ 4번 더 돌렸다. 상태 코드 · 본문 모양 · 로그 줄 수는 매번 같았다. 회차마다 달라진 것은 `errorId` 값, `Map`으로 만든 본문의 필드 순서(`advice`), 검증 오류의 순서(`valid`)뿐이다. 시간을 재는 실험은 없다.

## 목차

- [준비](#준비)
- [명령과 옵션](#명령과-옵션)
- [출력 읽는 법](#출력-읽는-법)
- [① 기본 응답 — basic](#-기본-응답--basic)
- [② @Valid — valid](#-valid--valid)
- [③ 흔한 첫 advice — advice](#-흔한-첫-advice--advice)
- [④ ResponseEntityExceptionHandler 상속 — handler](#-responseentityexceptionhandler-상속--handler)
- [⑤ problemdetails 설정 — problem](#-problemdetails-설정--problem)
- [⑥ 처리기 순서 — order](#-처리기-순서--order)
- [⑦ advice가 못 잡는 것 — outside](#-advice가-못-잡는-것--outside)
- [⑧ @Async — async](#-async--async)
- [⑨ 트랜잭션 — tx](#-트랜잭션--tx)
- [⑩ 로그 줄 수 — log](#-로그-줄-수--log)
- [⑪ Spring Security와 함께 — sec](#-spring-security와-함께--sec)
- [단서 — 확인한 것과 추론](#단서--확인한-것과-추론)

## 준비

- Docker는 필요 없다. DB는 앱 안의 H2 인메모리다.
- 새 의존성은 하나다. `spring-boot-starter-validation`(Boot 3.5.15가 버전을 정한다)을 2026-12-25에 받았다. 이것이 `jakarta.validation-api` 3.0.2와 `hibernate-validator` 8.0.3.Final을 끌어왔다. 소스 세트 `err`(`src/err`)에만 넣었다. 그 밖의 jar(web · jdbc · H2 · spring-test · spring-boot-starter-security)는 레포의 다른 소스 세트가 이미 받아 둔 것이다. Security는 `sec` 시나리오에서만 켜고, 나머지 시나리오는 Security 자동 설정을 뺀 채 띄운다.
- 실험 앱은 `127.0.0.1`의 빈 포트(`server.port=0`)에 뜨고, 시나리오가 끝나면 내려간다. 맥의 8080은 건드리지 않는다.
- 명령은 레포 루트(`build.gradle`이 있는 곳)에서 친다. Gradle은 JDK 17로 띄우고, 실험 코드는 툴체인 JDK 21로 빌드된다(레포 규칙). fish · zsh 모두에서 도는 `env` 형태다.

```bash
env JAVA_HOME=$HOME/.sdkman/candidates/java/17.0.18-amzn \
  ./gradlew -q errLab -Pscenario=basic
```

`JAVA_HOME`은 이 맥의 sdkman 경로다. 자기 JDK 17 경로로 바꿔 쓴다. 아래에서는 짧게 `./gradlew -q errLab ...`으로 적는다. 한 시나리오는 앱을 한 번 ~ 네 번 띄우고, 5 ~ 15초쯤 걸린다.

## 명령과 옵션

| 시나리오  | 노트      | 켜는 프로필                   | 하는 일                                                         |
| --------- | --------- | ----------------------------- | --------------------------------------------------------------- |
| `basic`   | 2절       | 없음                          | 기본 설정값을 읽고, 요청 여덟 개                                |
| `mock`    | 2-4       | 없음                          | 같은 요청을 실제 HTTP와 MockMvc로                               |
| `valid`   | 3절       | 없음                          | `@Valid` · 메서드 검증 · `@Validated`, `include-binding-errors` |
| `advice`  | 4절       | `naive`                       | `Exception`을 다 잡는 advice                                    |
| `handler` | 4-1       | `handler`                     | `ResponseEntityExceptionHandler` 상속 + 업무 / 시스템 예외      |
| `problem` | 4-2       | 없음                          | `spring.mvc.problemdetails.enabled=true`만                      |
| `order`   | 4-3       | `order1` · `order2`           | 처리기 둘이 같은 예외를 받을 수 있을 때                         |
| `outside` | 5-1 · 5-2 | `handler` · `outside`         | 필터 · 응답 커밋 전후의 실패 · 커밋 문턱                        |
| `async`   | 5-3       | `handler` · `outside`         | `@Async`의 `void` · `CompletableFuture`                         |
| `tx`      | 6절       | `handler`                     | `@Transactional` 서비스의 업무 예외                             |
| `log`     | 7절       | 없음 · `log` · `handler`      | 같은 예외의 로그 줄 수                                          |
| `sec`     | 2-1 · 4-1 | `sec` · `outside` · `handler` | Security와 함께 — `/error` 막힘 · `@PreAuthorize`               |

앱 설정은 `-Pargs`로 넘긴다. 공백으로 여럿을 줄 수 있다.

```bash
./gradlew -q errLab -Pscenario=basic \
  -Pargs='--server.error.include-message=always'
```

## 출력 읽는 법

```text
GET /bad                           ← 보낸 요청
  → 500 application/json           ← 상태 코드 · Content-Type 헤더
  본문: {...}                      ← 응답 본문(timestamp 값은 …로 가렸다)
  MVC 예외: IllegalArgumentException
  로그 1줄:                        ← 그동안 찍힌 WARN 이상 로그
    ERROR [dispatcherServlet] | 메시지 첫 줄 [스택: 예외 ← cause]
```

- `MVC 예외`는 관찰용 리졸버 `ExceptionSpy`가 적는다. 디스패처 서블릿이 받은 예외 이름이다. 맨 앞 순서에서 이름만 적고 처리는 하지 않으므로 응답 · 로그에는 영향이 없다. `(없음)`이면 디스패처 서블릿 밖에서 난 예외다.
- `로그`는 `LogTap`이 루트 로거에 붙인 목록 어펜더에서 온다. 콘솔 로그는 껐다(`logging.threshold.console=OFF`). 한 줄 요약은 레벨 · 로거 이름의 끝 · 메시지 첫 줄(240자까지) · 붙은 예외 사슬이다. `[스택: …]`이 있으면 실제 콘솔에서는 스택 트레이스 전체가 찍히는 줄이다.
- 응답을 받은 뒤 0.15초 기다렸다가 로그를 모은다. 응답 뒤에 찍히는 로그를 놓치지 않기 위해서다.
- 클라이언트는 `java.net.http.HttpClient`이고 HTTP/1.1로 고정했다. 리다이렉트는 따라가지 않는다.
- 줄은 78칸(한글 2칸)에서 접었다. 접힌 줄은 들여쓰기가 더 깊다.
- `(user 로그인)`은 HTTP Basic으로 `user`(역할 `USER`)를 보낸 요청이다(`sec`만). `WWW-Authenticate` 줄은 그 헤더가 있을 때만 찍는다.
- 앱이 뜨지 못하면 `앱 시작 실패: 예외: 메시지`(맨 안쪽 원인)를 찍고 끝난다. 전체 로그는 `-Pargs='--logging.threshold.console=ERROR'`를 붙여 본다.

## ① 기본 응답 — basic

```bash
./gradlew -q errLab -Pscenario=basic
```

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

GET /bad
  → 500 application/json
  본문: {"timestamp":"…","status":500,"error":"Internal Server Error",
        "path":"/bad"}
  MVC 예외: IllegalArgumentException
  로그 1줄:
    ERROR [dispatcherServlet] | Servlet.service() for servlet
      [dispatcherServlet] in context with path [] threw exception [Request
      processing failed: java.lang.IllegalArgumentException: 수량은 1
      이상이어야 한다] with root cause [스택: IllegalArgumentException]

GET /sql
  → 500 application/json
  본문: {"timestamp":"…","status":500,"error":"Internal Server Error",
        "path":"/sql"}
  MVC 예외: BadSqlGrammarException
  로그 1줄:
    ERROR [dispatcherServlet] | Servlet.service() for servlet
      [dispatcherServlet] in context with path [] threw exception [Request
      processing failed: org.springframework.jdbc.BadSqlGrammarException:
      PreparedStatementCallback; bad SQL grammar [SELECT secret FROM member
      WHE… [스택: JdbcSQLSyntaxErrorException]

GET /nope
  → 404 application/json
  본문: {"timestamp":"…","status":404,"error":"Not Found","path":"/nope"}
  MVC 예외: NoResourceFoundException
  로그: 없음

POST /items  본문 {"name":"A","qty":
  → 400 application/json
  본문: {"timestamp":"…","status":400,"error":"Bad Request","path":"/items"}
  MVC 예외: HttpMessageNotReadableException
  로그 1줄:
    WARN  DefaultHandlerExceptionResolver | Resolved
      [org.springframework.http.converter.HttpMessageNotReadableException:
      JSON parse error: Unexpected end-of-input within/between Object entries]

GET /items/abc
  → 400 application/json
  본문: {"timestamp":"…","status":400,"error":"Bad Request",
        "path":"/items/abc"}
  MVC 예외: MethodArgumentTypeMismatchException
  로그 1줄:
    WARN  DefaultHandlerExceptionResolver | Resolved
      [org.springframework.web.method.annotation.MethodArgumentTypeMismatchExc
      eption: Method parameter 'id': Failed to convert value of type
      'java.lang.String' to required type 'long'; For input string: "abc"]

GET /search
  → 400 application/json
  본문: {"timestamp":"…","status":400,"error":"Bad Request","path":"/search"}
  MVC 예외: MissingServletRequestParameterException
  로그 1줄:
    WARN  DefaultHandlerExceptionResolver | Resolved
      [org.springframework.web.bind.MissingServletRequestParameterException:
      Required request parameter 'q' for method parameter type String is not
      present]

GET /boom  (Accept: text/html)
  → 500 text/html;charset=UTF-8
  본문: <html><body><h1>Whitelabel Error Page</h1><p>This application has no
        explicit mapping for /error, so you are seeing this as a
        fallback.</p><div id='created'>Fri Dec 25 00:43:49 KST
        2026</div><div>There was an unexpected error (type=Internal Server
        Error, status=500).</div></body></html>
  MVC 예외: RuntimeException
  로그 1줄:
    ERROR [dispatcherServlet] | Servlet.service() for servlet
      [dispatcherServlet] in context with path [] threw exception [Request
      processing failed: java.lang.RuntimeException: 결제 서버 10.0.3.7:9000
      연결 실패] with root cause [스택: RuntimeException]
```

### ①-2 include-message=always

같은 요청에 `-Pargs='--server.error.include-message=always'`를 줬다. 본문에 `message`가 생긴 것만 다르다. 로그 줄은 ①과 같아서 뺐다.

```text
server.error.include-message=ALWAYS · include-stacktrace=NEVER
server.error.include-binding-errors=NEVER · include-exception=false
server.error.whitelabel.enabled=true

GET /boom
  → 500 application/json
  본문: {"timestamp":"…","status":500,"error":"Internal Server Error",
        "message":"결제 서버 10.0.3.7:9000 연결 실패","path":"/boom"}
  MVC 예외: RuntimeException

GET /bad
  → 500 application/json
  본문: {"timestamp":"…","status":500,"error":"Internal Server Error",
        "message":"수량은 1 이상이어야 한다","path":"/bad"}
  MVC 예외: IllegalArgumentException

GET /sql
  → 500 application/json
  본문: {"timestamp":"…","status":500,"error":"Internal Server Error",
        "message":"PreparedStatementCallback; bad SQL grammar [SELECT secret
        FROM member WHERE email = ?]","path":"/sql"}
  MVC 예외: BadSqlGrammarException

GET /nope
  → 404 application/json
  본문: {"timestamp":"…","status":404,"error":"Not Found","message":"No static
        resource nope.","path":"/nope"}
  MVC 예외: NoResourceFoundException

POST /items  본문 {"name":"A","qty":
  → 400 application/json
  본문: {"timestamp":"…","status":400,"error":"Bad Request","message":"JSON
        parse error: Unexpected end-of-input within/between Object entries",
        "path":"/items"}
  MVC 예외: HttpMessageNotReadableException

GET /items/abc
  → 400 application/json
  본문: {"timestamp":"…","status":400,"error":"Bad Request","message":"Method
        parameter 'id': Failed to convert value of type 'java.lang.String' to
        required type 'long'; For input string: \"abc\"","path":"/items/abc"}
  MVC 예외: MethodArgumentTypeMismatchException

GET /search
  → 400 application/json
  본문: {"timestamp":"…","status":400,"error":"Bad Request",
        "message":"Required parameter 'q' is not present.","path":"/search"}
  MVC 예외: MissingServletRequestParameterException

GET /boom  (Accept: text/html)
  → 500 text/html;charset=UTF-8
  본문: <html><body><h1>Whitelabel Error Page</h1><p>This application has no
        explicit mapping for /error, so you are seeing this as a
        fallback.</p><div id='created'>Fri Dec 25 00:44:55 KST
        2026</div><div>There was an unexpected error (type=Internal Server
        Error, status=500).</div><div>결제 서버 10.0.3.7:9000 연결…
  MVC 예외: RuntimeException
```

### ①-3 MockMvc와 비교 — mock

같은 앱에 실제 HTTP와 MockMvc(`MockMvcBuilders.webAppContextSetup`)로 같은 요청을 보냈다. MockMvc는 `Accept: application/json`을 달았다.

```bash
./gradlew -q errLab -Pscenario=mock
```

```text
GET /bad
  → 500 application/json
  본문: {"timestamp":"…","status":500,"error":"Internal Server Error",
        "path":"/bad"}
  MVC 예외: IllegalArgumentException
  로그 1줄:
    ERROR [dispatcherServlet] | Servlet.service() for servlet
      [dispatcherServlet] in context with path [] threw exception [Request
      processing failed: java.lang.IllegalArgumentException: 수량은 1
      이상이어야 한다] with root cause [스택: IllegalArgumentException]

MockMvc GET /bad
  perform 이 예외를 던졌다: ServletException: Request processing failed:
    java.lang.IllegalArgumentException: 수량은 1 이상이어야 한다
  MVC 예외: IllegalArgumentException
  로그: 없음

GET /nope
  → 404 application/json
  본문: {"timestamp":"…","status":404,"error":"Not Found","path":"/nope"}
  MVC 예외: NoResourceFoundException
  로그: 없음

MockMvc GET /nope
  → 404 null
  본문: (비어 있음)
  errorMessage: No static resource nope. · resolvedException:
    NoResourceFoundException
  MVC 예외: NoResourceFoundException
  로그: 없음

GET /items/abc
  → 400 application/json
  본문: {"timestamp":"…","status":400,"error":"Bad Request",
        "path":"/items/abc"}
  MVC 예외: MethodArgumentTypeMismatchException
  로그 1줄:
    WARN  DefaultHandlerExceptionResolver | Resolved
      [org.springframework.web.method.annotation.MethodArgumentTypeMismatchExc
      eption: Method parameter 'id': Failed to convert value of type
      'java.lang.String' to required type 'long'; For input string: "abc"]

MockMvc GET /items/abc
  → 400 null
  본문: (비어 있음)
  errorMessage: null · resolvedException: MethodArgumentTypeMismatchException
  MVC 예외: MethodArgumentTypeMismatchException
  로그 1줄:
    WARN  DefaultHandlerExceptionResolver | Resolved
      [org.springframework.web.method.annotation.MethodArgumentTypeMismatchExc
      eption: Method parameter 'id': Failed to convert value of type
      'java.lang.String' to required type 'long'; For input string: "abc"]
```

## ② @Valid — valid

```bash
./gradlew -q errLab -Pscenario=valid
```

`MethodArgumentNotValidException`의 WARN은 원래 한 줄이 훨씬 길다(필드 오류 셋의 코드 · 인자 · 거부된 값까지). 240자에서 잘렸다. 전체 줄은 `-Pargs='--logging.threshold.console=WARN'`으로 콘솔에서 본다. 필드 오류의 순서는 회차마다 달랐다.

```text
POST /members  본문 {"name":"","email":"not-an-email","age":0}
  → 400 application/json
  본문: {"timestamp":"…","status":400,"error":"Bad Request","path":"/members"}
  MVC 예외: MethodArgumentNotValidException
  로그 1줄:
    WARN  DefaultHandlerExceptionResolver | Resolved
      [org.springframework.web.bind.MethodArgumentNotValidException:
      Validation failed for argument [0] in java.lang.String
      com.example.demo.notes.err.ErrApp$MemberApi.join(com.example.demo.notes.
      err.ErrApp$MemberForm) with 3 errors: [Fi…

GET /members/0
  → 400 application/json
  본문: {"timestamp":"…","status":400,"error":"Bad Request",
        "path":"/members/0"}
  MVC 예외: HandlerMethodValidationException
  로그: 없음

GET /members?size=0
  → 400 application/json
  본문: {"timestamp":"…","status":400,"error":"Bad Request","path":"/members"}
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

GET /v/members?size=0
  → 500 application/json
  본문: {"timestamp":"…","status":500,"error":"Internal Server Error",
        "path":"/v/members"}
  MVC 예외: ConstraintViolationException
  로그 1줄:
    ERROR [dispatcherServlet] | Servlet.service() for servlet
      [dispatcherServlet] in context with path [] threw exception [Request
      processing failed: jakarta.validation.ConstraintViolationException:
      list.size: must be greater than or equal to 1] with root cause [스택:
      ConstraintViolationException]

POST /v/members  본문 {"name":"","email":"not-an-email","age":0}
  → 400 application/json
  본문: {"timestamp":"…","status":400,"error":"Bad Request",
        "path":"/v/members"}
  MVC 예외: MethodArgumentNotValidException
  로그 1줄:
    WARN  DefaultHandlerExceptionResolver | Resolved
      [org.springframework.web.bind.MethodArgumentNotValidException:
      Validation failed for argument [0] in java.lang.String
      com.example.demo.notes.err.ErrApp$ValidatedMemberApi.join(com.example.de
      mo.notes.err.ErrApp$MemberForm) with 3 er…

---- server.error.include-binding-errors=always ----
POST /members  본문 {"name":"","email":"not-an-email","age":0}
  → 400 application/json
  본문: {"timestamp":"…","status":400,"error":"Bad Request",
        "errors":[{"objectName":"memberForm","field":"age","rejectedValue":0,
        "codes":["Min.memberForm.age","Min.age","Min.int","Min"],
        "arguments":[{"codes":["memberForm.age","age"],"arguments":null,
        "defaultMessage":"age","code":"age"},1],"defaultMessage":"…
  MVC 예외: MethodArgumentNotValidException
  로그 1줄:
    WARN  DefaultHandlerExceptionResolver | Resolved
      [org.springframework.web.bind.MethodArgumentNotValidException:
      Validation failed for argument [0] in java.lang.String
      com.example.demo.notes.err.ErrApp$MemberApi.join(com.example.demo.notes.
      err.ErrApp$MemberForm) with 3 errors: [Fi…

GET /members/0
  → 400 application/json
  본문: {"timestamp":"…","status":400,"error":"Bad Request",
        "errors":[{"arguments":[{"codes":["memberApi#get.id","id"],
        "arguments":null,"defaultMessage":"id","code":"id"},1],
        "codes":["Min.memberApi#get.id","Min.id","Min.long","Min"],
        "defaultMessage":"must be greater than or equal to 1"}],
        "path":"/members/0"…
  MVC 예외: HandlerMethodValidationException
  로그: 없음
```

## ③ 흔한 첫 advice — advice

```bash
./gradlew -q errLab -Pscenario=advice
```

```text
GET /sold-out
  → 400 application/json
  본문: {"message":"재고가 없다","code":"SOLD_OUT"}
  MVC 예외: BusinessException
  로그: 없음

POST /members  본문 {"name":"","email":"not-an-email","age":0}
  → 400 application/json
  본문: {"fields":["age","email","name"],"code":"INVALID"}
  MVC 예외: MethodArgumentNotValidException
  로그: 없음

GET /bad
  → 500 application/json
  본문: {"message":"수량은 1 이상이어야 한다","code":"ERROR"}
  MVC 예외: IllegalArgumentException
  로그: 없음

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

GET /items/abc
  → 500 application/json
  본문: {"message":"Method parameter 'id': Failed to convert value of type
        'java.lang.String' to required type 'long'; For input string: \"abc\"",
        "code":"ERROR"}
  MVC 예외: MethodArgumentTypeMismatchException
  로그: 없음

GET /search
  → 500 application/json
  본문: {"message":"Required request parameter 'q' for method parameter type
        String is not present","code":"ERROR"}
  MVC 예외: MissingServletRequestParameterException
  로그: 없음

POST /items  본문 {"name":"A","qty":
  → 500 application/json
  본문: {"message":"JSON parse error: Unexpected end-of-input within/between
        Object entries","code":"ERROR"}
  MVC 예외: HttpMessageNotReadableException
  로그: 없음
```

## ④ ResponseEntityExceptionHandler 상속 — handler

```bash
./gradlew -q errLab -Pscenario=handler
```

```text
GET /sold-out
  → 409 application/problem+json
  본문: {"type":"about:blank","title":"Conflict","status":409,"detail":"재고가
        없다","instance":"/sold-out","code":"SOLD_OUT"}
  MVC 예외: BusinessException
  로그: 없음

POST /members  본문 {"name":"","email":"not-an-email","age":0}
  → 400 application/problem+json
  본문: {"type":"about:blank","title":"Bad Request","status":400,
        "detail":"입력값을 확인한다","instance":"/members","code":"INVALID",
        "errors":[{"field":"age","message":"must be greater than or equal to
        1"},{"field":"email","message":"must be a well-formed email address"},
        {"field":"name","message":"must not be blank…
  MVC 예외: MethodArgumentNotValidException
  로그: 없음

GET /v/members/0
  → 400 application/problem+json
  본문: {"type":"about:blank","title":"Bad Request","status":400,
        "detail":"입력값을 확인한다","instance":"/v/members/0",
        "code":"INVALID","errors":[{"field":"id","message":"must be greater
        than or equal to 1"}]}
  MVC 예외: ConstraintViolationException
  로그: 없음

GET /members/0
  → 400 application/problem+json
  본문: {"type":"about:blank","title":"Bad Request","status":400,
        "detail":"Validation failure","instance":"/members/0"}
  MVC 예외: HandlerMethodValidationException
  로그: 없음

GET /nope
  → 404 application/problem+json
  본문: {"type":"about:blank","title":"Not Found","status":404,"detail":"No
        static resource nope.","instance":"/nope"}
  MVC 예외: NoResourceFoundException
  로그: 없음

GET /items/abc
  → 400 application/problem+json
  본문: {"type":"about:blank","title":"Bad Request","status":400,
        "detail":"Failed to convert 'id' with value: 'abc'",
        "instance":"/items/abc"}
  MVC 예외: MethodArgumentTypeMismatchException
  로그: 없음

GET /search
  → 400 application/problem+json
  본문: {"type":"about:blank","title":"Bad Request","status":400,
        "detail":"Required parameter 'q' is not present.",
        "instance":"/search"}
  MVC 예외: MissingServletRequestParameterException
  로그: 없음

POST /items  본문 {"name":"A","qty":
  → 400 application/problem+json
  본문: {"type":"about:blank","title":"Bad Request","status":400,
        "detail":"Failed to read request","instance":"/items"}
  MVC 예외: HttpMessageNotReadableException
  로그: 없음

GET /bad
  → 500 application/problem+json
  본문: {"type":"about:blank","title":"Internal Server Error","status":500,
        "detail":"서버 오류. 문의할 때 errorId를 알려 준다","instance":"/bad",
        "code":"INTERNAL","errorId":"3f7b2c96"}
  MVC 예외: IllegalArgumentException
  로그 1줄:
    ERROR Advices$ApiErrors | 처리하지 못한 예외 errorId=3f7b2c96 [스택:
      IllegalArgumentException]

GET /sql
  → 500 application/problem+json
  본문: {"type":"about:blank","title":"Internal Server Error","status":500,
        "detail":"서버 오류. 문의할 때 errorId를 알려 준다","instance":"/sql",
        "code":"INTERNAL","errorId":"7aacc5c7"}
  MVC 예외: BadSqlGrammarException
  로그 1줄:
    ERROR Advices$ApiErrors | 처리하지 못한 예외 errorId=7aacc5c7 [스택:
      BadSqlGrammarException ← JdbcSQLSyntaxErrorException]

POST /members  (Accept-Language: ko-KR,ko;q=0.9)  본문 {"name":"",
    "email":"not-an-email","age":0}
  → 400 application/problem+json
  본문: {"type":"about:blank","title":"Bad Request","status":400,
        "detail":"입력값을 확인한다","instance":"/members","code":"INVALID",
        "errors":[{"field":"age","message":"1 이상이어야 합니다"},
        {"field":"email","message":"올바른 형식의 이메일 주소여야 합니다"},
        {"field":"name","message":"공백일 수 없습니다"}]}
  MVC 예외: MethodArgumentNotValidException
  로그: 없음

GET /rs-annot
  → 404 application/problem+json
  본문: {"type":"about:blank","title":"Not Found","status":404,"detail":"Not
        Found","instance":"/rs-annot","code":"NOT_FOUND"}
  MVC 예외: MemberNotFound
  로그: 없음

GET /rs-ex
  → 404 application/problem+json
  본문: {"type":"about:blank","title":"Not Found","status":404,"detail":"회원
        없음","instance":"/rs-ex"}
  MVC 예외: ResponseStatusException
  로그: 없음

GET /mpv/1
  → 500 application/problem+json
  본문: {"type":"about:blank","title":"Internal Server Error","status":500,
        "detail":"Required path variable 'other' is not present.",
        "instance":"/mpv/1","errorId":"b507dab0"}
  MVC 예외: MissingPathVariableException
  로그 1줄:
    ERROR Advices$ApiErrors | Spring MVC 가 500로 처리한 예외 errorId=b507dab0
      [스택: MissingPathVariableException]
```

4-1의 직접 해 보기(`handleHandlerMethodValidationException` 오버라이드)를 임시로 넣고 돌렸을 때 `/members/0` 줄이다. 확인한 뒤 되돌렸다.

```text
GET /members/0
  → 400 application/problem+json
  본문: {"type":"about:blank","title":"Bad Request","status":400,
        "detail":"입력값을 확인한다","instance":"/members/0","code":"INVALID",
        "errors":[{"field":"id","message":"must be greater than or equal to
        1"}]}
  MVC 예외: HandlerMethodValidationException
  로그: 없음
```

오버라이드 대신 `@ExceptionHandler(HandlerMethodValidationException.class)` 메서드를 임시로 달았을 때다. 앱이 뜨지 않는다. 확인한 뒤 되돌렸다.

```text
앱 시작 실패: IllegalStateException: Ambiguous @ExceptionHandler method mapped
  for [ExceptionHandler{exceptionType=org.springframework.web.method.annotatio
  n.HandlerMethodValidationException, mediaT…
  (전체 로그: -Pargs='--logging.threshold.console=ERROR')
```

### ④-2 log-resolved-exception=true

같은 시나리오에 `-Pargs='--spring.mvc.log-resolved-exception=true'`를 줬다. advice가 처리한 예외마다 `ExceptionHandlerExceptionResolver`의 WARN이 한 줄 붙었다. 5xx(`/bad` · `/sql` · `/mpv/1`)는 advice의 ERROR와 합쳐 2줄이다. 두 요청만 옮긴다.

```text
GET /nope
  → 404 application/problem+json
  본문: {"type":"about:blank","title":"Not Found","status":404,"detail":"No
        static resource nope.","instance":"/nope"}
  MVC 예외: NoResourceFoundException
  로그 1줄:
    WARN  ExceptionHandlerExceptionResolver | Resolved
      [org.springframework.web.servlet.resource.NoResourceFoundException: No
      static resource nope.]

GET /bad
  → 500 application/problem+json
  본문: {"type":"about:blank","title":"Internal Server Error","status":500,
        "detail":"서버 오류. 문의할 때 errorId를 알려 준다","instance":"/bad",
        "code":"INTERNAL","errorId":"f5f2675e"}
  MVC 예외: IllegalArgumentException
  로그 2줄:
    ERROR Advices$ApiErrors | 처리하지 못한 예외 errorId=f5f2675e [스택:
      IllegalArgumentException]
    WARN  ExceptionHandlerExceptionResolver | Resolved
      [java.lang.IllegalArgumentException: 수량은 1 이상이어야 한다]
```

## ⑤ problemdetails 설정 — problem

```bash
./gradlew -q errLab -Pscenario=problem
```

```text
spring.mvc.problemdetails.enabled=true

GET /nope
  → 404 application/problem+json
  본문: {"type":"about:blank","title":"Not Found","status":404,"detail":"No
        static resource nope.","instance":"/nope"}
  MVC 예외: NoResourceFoundException
  로그: 없음

GET /items/abc
  → 400 application/problem+json
  본문: {"type":"about:blank","title":"Bad Request","status":400,
        "detail":"Failed to convert 'id' with value: 'abc'",
        "instance":"/items/abc"}
  MVC 예외: MethodArgumentTypeMismatchException
  로그: 없음

POST /members  본문 {"name":"","email":"not-an-email","age":0}
  → 400 application/problem+json
  본문: {"type":"about:blank","title":"Bad Request","status":400,
        "detail":"Invalid request content.","instance":"/members"}
  MVC 예외: MethodArgumentNotValidException
  로그: 없음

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

GET /bad
  → 500 application/json
  본문: {"timestamp":"…","status":500,"error":"Internal Server Error",
        "path":"/bad"}
  MVC 예외: IllegalArgumentException
  로그 1줄:
    ERROR [dispatcherServlet] | Servlet.service() for servlet
      [dispatcherServlet] in context with path [] threw exception [Request
      processing failed: java.lang.IllegalArgumentException: 수량은 1
      이상이어야 한다] with root cause [스택: IllegalArgumentException]

(설정을 안 줬을 때) spring.mvc.problemdetails.enabled=false
```

### ⑤-2 설정을 켜고 상속하지 않은 advice와 함께

`-Pscenario=advice -Pargs='--spring.mvc.problemdetails.enabled=true'`. 4절의 `NaiveAdvice`와 Boot의 advice(순서 0)가 같이 있다.

```text
GET /sold-out
  → 400 application/json
  본문: {"code":"SOLD_OUT","message":"재고가 없다"}
  MVC 예외: BusinessException
  로그: 없음

POST /members  본문 {"name":"","email":"not-an-email","age":0}
  → 400 application/problem+json
  본문: {"type":"about:blank","title":"Bad Request","status":400,
        "detail":"Invalid request content.","instance":"/members"}
  MVC 예외: MethodArgumentNotValidException
  로그: 없음

GET /bad
  → 500 application/json
  본문: {"code":"ERROR","message":"수량은 1 이상이어야 한다"}
  MVC 예외: IllegalArgumentException
  로그: 없음

GET /sql
  → 500 application/json
  본문: {"code":"ERROR","message":"PreparedStatementCallback; bad SQL grammar
        [SELECT secret FROM member WHERE email = ?]"}
  MVC 예외: BadSqlGrammarException
  로그: 없음

GET /nope
  → 404 application/problem+json
  본문: {"type":"about:blank","title":"Not Found","status":404,"detail":"No
        static resource nope.","instance":"/nope"}
  MVC 예외: NoResourceFoundException
  로그: 없음

GET /items/abc
  → 400 application/problem+json
  본문: {"type":"about:blank","title":"Bad Request","status":400,
        "detail":"Failed to convert 'id' with value: 'abc'",
        "instance":"/items/abc"}
  MVC 예외: MethodArgumentTypeMismatchException
  로그: 없음

GET /search
  → 400 application/problem+json
  본문: {"type":"about:blank","title":"Bad Request","status":400,
        "detail":"Required parameter 'q' is not present.",
        "instance":"/search"}
  MVC 예외: MissingServletRequestParameterException
  로그: 없음

POST /items  본문 {"name":"A","qty":
  → 400 application/problem+json
  본문: {"type":"about:blank","title":"Bad Request","status":400,
        "detail":"Failed to read request","instance":"/items"}
  MVC 예외: HttpMessageNotReadableException
  로그: 없음
```

## ⑥ 처리기 순서 — order

```bash
./gradlew -q errLab -Pscenario=order
```

```text
---- (a) advice 하나에 RuntimeException · IllegalArgumentException 처리기 ----
GET /bad
  → 400 text/plain;charset=UTF-8
  본문: OneAdvice.iae
  MVC 예외: IllegalArgumentException
  로그: 없음

GET /boom
  → 500 text/plain;charset=UTF-8
  본문: OneAdvice.runtime
  MVC 예외: RuntimeException
  로그: 없음

---- (b) advice 둘: RuntimeAdvice 순서 1 · IaeAdvice 순서 2 ----
GET /bad
  → 500 text/plain;charset=UTF-8
  본문: RuntimeAdvice.runtime
  MVC 예외: IllegalArgumentException
  로그: 없음

---- (c) advice 둘: RuntimeAdvice 순서 2 · IaeAdvice 순서 1 ----
GET /bad
  → 400 text/plain;charset=UTF-8
  본문: IaeAdvice.iae
  MVC 예외: IllegalArgumentException
  로그: 없음

---- (d) advice 둘: 순서를 안 정함 ----
GET /bad
  → 400 text/plain;charset=UTF-8
  본문: IaeAdvice.iae
  MVC 예외: IllegalArgumentException
  로그: 없음
```

(d)에서 클래스 이름이 결과를 정하는지 보려고, `Advices.java`의 `IaeAdvice`를 임시로 `ZzIaeAdvice`로 바꿔 한 번 돌렸다. (d)만 옮긴다. 확인한 뒤 되돌렸다.

```text
---- (d) advice 둘: 순서를 안 정함 ----
GET /bad
  → 500 text/plain;charset=UTF-8
  본문: RuntimeAdvice.runtime
  MVC 예외: IllegalArgumentException
  로그: 없음
```

## ⑦ advice가 못 잡는 것 — outside

```bash
./gradlew -q errLab -Pscenario=outside
```

`/rows?n=5000…` · `/flushed` · `/stream`은 본문을 스트림으로 끝까지 읽는다. 받은 바이트 수, 앞 · 끝 40자, 읽기가 정상으로 끝났는지, (배열이면) Jackson으로 다시 읽히는지를 찍는다. 다섯 번 돌려 바이트 수(121,768 · 10 · 98)까지 같았다. 커밋 문턱은 5,000행 목록에서 290 · 291번째 행에 실패를 넣어 상태만 찍는다. 마지막 부분은 `unknown`의 응답 커밋 검사를 끈(`err.commit-check=off`) 앱에서 `/stream`을 다시 부른 것이다.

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

GET /flushed
  → 200 text/plain;charset=UTF-8 · Transfer-Encoding: chunked
  받은 본문 10바이트
  앞: 앞부분\n
  끝: 앞부분\n
  읽기: 예외 — IOException: closed
  MVC 예외: IllegalStateException, HttpMessageNotWritableException
  로그 3줄:
    ERROR [dispatcherServlet] | Servlet.service() for servlet
      [dispatcherServlet] in context with path [] threw exception [Request
      processing failed: java.lang.IllegalStateException: flush 뒤에 실패]
      with root cause [스택: IllegalStateException]
    WARN  Advices$ApiErrors | Response already committed. Ignoring:
      org.springframework.http.converter.HttpMessageNotWritableException: No
      converter for [class java.util.LinkedHashMap] with preset Content-Type
      'text/plain;charset=UTF-8'
    ERROR Advices$ApiErrors | Spring MVC 가 500로 처리한 예외 errorId=638bf24f
      [스택: HttpMessageNotWritableException]

GET /stream
  → 200 (Content-Type 없음) · Transfer-Encoding: chunked
  받은 본문 98바이트
  앞: 앞부분\n{"timestamp":"2026-12-24T15:44:33.15
  끝: atus":200,"error":"OK","path":"/stream"}
  읽기: 예외 — IOException: closed
  MVC 예외: IllegalStateException
  로그 2줄:
    ERROR [dispatcherServlet] | Servlet.service() for servlet
      [dispatcherServlet] threw exception [스택: IllegalStateException]
    ERROR [dispatcherServlet] | Servlet.service() for servlet
      [dispatcherServlet] in context with path [] threw exception [Request
      processing failed: java.lang.IllegalStateException: 스트리밍 도중 실패]
      with root cause [스택: IllegalStateException]

---- 응답 커밋 문턱: 몇 번째 행에서 실패하면 200 이 되나 ----
  failAt=290 → 500
  failAt=291 → 200

---- unknown 의 응답 커밋 검사를 끄면 (err.commit-check=off) ----
GET /stream
  → 200 (Content-Type 없음) · Transfer-Encoding: chunked
  받은 본문 202바이트
  앞: 앞부분\n{"type":"about:blank","title":"Inter
  끝: ,"code":"INTERNAL","errorId":"da55ffe5"}
  읽기: 정상 종료
  MVC 예외: IllegalStateException
  로그 1줄:
    ERROR Advices$ApiErrors | 처리하지 못한 예외 errorId=da55ffe5 [스택:
      IllegalStateException]
```

### ⑦-2 auto-close-json-content=false

같은 시나리오에 `-Pargs='--spring.jackson.generator.auto-close-json-content=false'`를 줬다. `/rows?n=5000&failAt=4000`만 옮긴다. 열린 괄호가 닫히지 않아 2바이트 짧고, 다시 읽으면 실패한다. HTTP 상태는 여전히 200이다.

```text
GET /rows?n=5000&failAt=4000
  → 200 application/json · Transfer-Encoding: chunked
  받은 본문 121,766바이트 · 행 4000개, 그중 3999개에 name
  앞: [{"no":1,"name":"item-1"},{"no":2,"name"
  끝: "no":3999,"name":"item-3999"},{"no":4000
  읽기: 정상 종료
  JSON 으로 읽기: 안 된다 — JsonEOFException
  MVC 예외: HttpMessageNotWritableException
  로그 2줄:
    WARN  Advices$ApiErrors | Response already committed. Ignoring:
      org.springframework.http.converter.HttpMessageNotWritableException:
      Could not write JSON: 4000번째 행에서 실패
    ERROR Advices$ApiErrors | Spring MVC 가 500로 처리한 예외 errorId=a6f6e91f
      [스택: HttpMessageNotWritableException ← JsonMappingException ←
      IllegalStateException]
```

## ⑧ @Async — async

```bash
./gradlew -q errLab -Pscenario=async
```

요청마다 응답을 받은 뒤 0.5초를 더 기다려 로그를 한 번 더 모은다.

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

## ⑨ 트랜잭션 — tx

```bash
./gradlew -q errLab -Pscenario=tx
```

요청마다 앞뒤로 `GET /orders/count`를 불러 `orders` 행 수를 센다. H2 인메모리 DB이고, 트랜잭션 매니저는 Boot 3.5가 만든 `JdbcTransactionManager`다.

```text
POST /orders/unchecked
  → 409 application/problem+json
  본문: {"type":"about:blank","title":"Conflict","status":409,"detail":"재고가
        없다","instance":"/orders/unchecked","code":"SOLD_OUT"}
  MVC 예외: BusinessException
  로그: 없음
  orders 행: 요청 전 0 → 요청 뒤 0

POST /orders/checked
  → 409 application/problem+json
  본문: {"type":"about:blank","title":"Conflict","status":409,"detail":"재고가
        없다","instance":"/orders/checked","code":"SOLD_OUT"}
  MVC 예외: CheckedBusinessException
  로그: 없음
  orders 행: 요청 전 0 → 요청 뒤 1

POST /orders/checked-rollback-for
  → 409 application/problem+json
  본문: {"type":"about:blank","title":"Conflict","status":409,"detail":"재고가
        없다","instance":"/orders/checked-rollback-for","code":"SOLD_OUT"}
  MVC 예외: CheckedBusinessException
  로그: 없음
  orders 행: 요청 전 1 → 요청 뒤 1
```

## ⑩ 로그 줄 수 — log

```bash
./gradlew -q errLab -Pscenario=log
```

```text
---- (a) advice 없음 ----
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

POST /pay
  → 500 application/json
  본문: {"timestamp":"…","status":500,"error":"Internal Server Error",
        "path":"/pay"}
  MVC 예외: IllegalStateException
  로그 2줄:
    ERROR Extras$PayService | 결제 실패 [스택: IllegalStateException]
    ERROR [dispatcherServlet] | Servlet.service() for servlet
      [dispatcherServlet] in context with path [] threw exception [Request
      processing failed: java.lang.IllegalStateException: 결제 서버 응답 없음]
      with root cause [스택: IllegalStateException]

---- (b) advice 가 log.error 하고 다시 던짐 ----
GET /boom
  → 500 application/json
  본문: {"timestamp":"…","status":500,"error":"Internal Server Error",
        "path":"/boom"}
  MVC 예외: RuntimeException
  로그 2줄:
    ERROR Advices$LogAdvice | advice 가 잡은 예외 [스택: RuntimeException]
    ERROR [dispatcherServlet] | Servlet.service() for servlet
      [dispatcherServlet] in context with path [] threw exception [Request
      processing failed: java.lang.RuntimeException: 결제 서버 10.0.3.7:9000
      연결 실패] with root cause [스택: RuntimeException]

POST /pay
  → 500 application/json
  본문: {"timestamp":"…","status":500,"error":"Internal Server Error",
        "path":"/pay"}
  MVC 예외: IllegalStateException
  로그 3줄:
    ERROR Extras$PayService | 결제 실패 [스택: IllegalStateException]
    ERROR Advices$LogAdvice | advice 가 잡은 예외 [스택:
      IllegalStateException]
    ERROR [dispatcherServlet] | Servlet.service() for servlet
      [dispatcherServlet] in context with path [] threw exception [Request
      processing failed: java.lang.IllegalStateException: 결제 서버 응답 없음]
      with root cause [스택: IllegalStateException]

---- (c) advice 가 log.error 하고 500 응답 ----
GET /boom
  → 500 application/json
  본문: {"code":"INTERNAL"}
  MVC 예외: RuntimeException
  로그 1줄:
    ERROR Advices$LogAdvice | advice 가 잡은 예외 [스택: RuntimeException]

POST /pay
  → 500 application/json
  본문: {"code":"INTERNAL"}
  MVC 예외: IllegalStateException
  로그 2줄:
    ERROR Extras$PayService | 결제 실패 [스택: IllegalStateException]
    ERROR Advices$LogAdvice | advice 가 잡은 예외 [스택:
      IllegalStateException]

---- (d) 4-1의 ApiErrors (5xx 만 advice 에서 한 번) ----
GET /boom
  → 500 application/problem+json
  본문: {"type":"about:blank","title":"Internal Server Error","status":500,
        "detail":"서버 오류. 문의할 때 errorId를 알려 준다","instance":"/boom",
        "code":"INTERNAL","errorId":"cd9800ad"}
  MVC 예외: RuntimeException
  로그 1줄:
    ERROR Advices$ApiErrors | 처리하지 못한 예외 errorId=cd9800ad [스택:
      RuntimeException]

POST /pay
  → 500 application/problem+json
  본문: {"type":"about:blank","title":"Internal Server Error","status":500,
        "detail":"서버 오류. 문의할 때 errorId를 알려 준다","instance":"/pay",
        "code":"INTERNAL","errorId":"ee81237b"}
  MVC 예외: IllegalStateException
  로그 2줄:
    ERROR Extras$PayService | 결제 실패 [스택: IllegalStateException]
    ERROR Advices$ApiErrors | 처리하지 못한 예외 errorId=ee81237b [스택:
      IllegalStateException]

GET /sold-out
  → 409 application/problem+json
  본문: {"type":"about:blank","title":"Conflict","status":409,"detail":"재고가
        없다","instance":"/sold-out","code":"SOLD_OUT"}
  MVC 예외: BusinessException
  로그: 없음
```

## ⑪ Spring Security와 함께 — sec

```bash
./gradlew -q errLab -Pscenario=sec
```

`SecConfig`(프로필 `sec`)는 사용자 하나(`user`, 역할 `USER`), HTTP Basic, CSRF 끔, `/pub/**` · `/filtered/**` · `/nope`은 누구나, 나머지는 로그인 필요다. `@EnableMethodSecurity`로 `/admin`에 `@PreAuthorize("hasRole('ADMIN')")`를 붙였다. (b)는 `err.error-open=true`로 `dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()`을 더한 것이다. (c)는 `ApiErrors`의 Security 예외 처리기가 다시 던지지 않고 `unknown`에 넘기게 한 것이다(`err.sec-rethrow=off`).

```text
---- (a) advice 없음 · /error 를 열지 않음 ----
GET /pub/boom
  → 401 (Content-Type 없음)
  WWW-Authenticate: Basic realm="Realm"
  본문: (비어 있음)
  MVC 예외: RuntimeException
  로그 1줄:
    ERROR [dispatcherServlet] | Servlet.service() for servlet
      [dispatcherServlet] in context with path [] threw exception [Request
      processing failed: java.lang.RuntimeException: 공개 주소에서 실패] with
      root cause [스택: RuntimeException]

GET /pub/boom  (user 로그인)
  → 500 application/json
  본문: {"timestamp":"…","status":500,"error":"Internal Server Error",
        "path":"/pub/boom"}
  MVC 예외: RuntimeException
  로그 1줄:
    ERROR [dispatcherServlet] | Servlet.service() for servlet
      [dispatcherServlet] in context with path [] threw exception [Request
      processing failed: java.lang.RuntimeException: 공개 주소에서 실패] with
      root cause [스택: RuntimeException]

GET /filtered/x
  → 401 (Content-Type 없음)
  WWW-Authenticate: Basic realm="Realm"
  본문: (비어 있음)
  MVC 예외: (없음)
  로그 1줄:
    ERROR [dispatcherServlet] | Servlet.service() for servlet
      [dispatcherServlet] in context with path [] threw exception [스택:
      IllegalStateException]

GET /nope
  → 401 (Content-Type 없음)
  WWW-Authenticate: Basic realm="Realm"
  본문: (비어 있음)
  MVC 예외: NoResourceFoundException
  로그: 없음

---- (b) advice 없음 · 오류 디스패치만 누구나 (err.error-open=true) ----
GET /pub/boom
  → 500 application/json
  본문: {"timestamp":"…","status":500,"error":"Internal Server Error",
        "path":"/pub/boom"}
  MVC 예외: RuntimeException
  로그 1줄:
    ERROR [dispatcherServlet] | Servlet.service() for servlet
      [dispatcherServlet] in context with path [] threw exception [Request
      processing failed: java.lang.RuntimeException: 공개 주소에서 실패] with
      root cause [스택: RuntimeException]

GET /filtered/x
  → 500 application/json
  본문: {"timestamp":"…","status":500,"error":"Internal Server Error",
        "path":"/filtered/x"}
  MVC 예외: (없음)
  로그 1줄:
    ERROR [dispatcherServlet] | Servlet.service() for servlet
      [dispatcherServlet] in context with path [] threw exception [스택:
      IllegalStateException]

---- (c) ApiErrors · Security 예외도 unknown 으로 (err.sec-rethrow=off) ----
GET /admin  (user 로그인)
  → 500 application/problem+json
  본문: {"type":"about:blank","title":"Internal Server Error","status":500,
        "detail":"서버 오류. 문의할 때 errorId를 알려 준다",
        "instance":"/admin","code":"INTERNAL","errorId":"c736580f"}
  MVC 예외: AuthorizationDeniedException
  로그 1줄:
    ERROR Advices$ApiErrors | 처리하지 못한 예외 errorId=c736580f [스택:
      AuthorizationDeniedException]

---- (d) ApiErrors · Security 예외를 다시 던짐 (4-1의 코드) ----
GET /admin  (user 로그인)
  → 403 application/json
  본문: {"timestamp":"…","status":403,"error":"Forbidden","path":"/admin"}
  MVC 예외: AuthorizationDeniedException
  로그: 없음

GET /admin
  → 401 (Content-Type 없음)
  WWW-Authenticate: Basic realm="Realm"
  본문: (비어 있음)
  MVC 예외: (없음)
  로그: 없음

GET /pub/boom
  → 500 application/problem+json
  본문: {"type":"about:blank","title":"Internal Server Error","status":500,
        "detail":"서버 오류. 문의할 때 errorId를 알려 준다",
        "instance":"/pub/boom","code":"INTERNAL","errorId":"0227568b"}
  MVC 예외: RuntimeException
  로그 1줄:
    ERROR Advices$ApiErrors | 처리하지 못한 예외 errorId=0227568b [스택:
      RuntimeException]
```

## 단서 — 확인한 것과 추론

| 노트의 문장                                                              | 근거                                                                                                                                                                               |
| ------------------------------------------------------------------------ | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `server.error.include-*` 기본값 `never`                                  | 소스 `ErrorProperties`(Boot 3.5.15) + 실행한 앱에서 읽은 값(① 첫 줄)                                                                                                               |
| 리졸버 순서: advice → `@ResponseStatus` → 기본                           | 소스 `WebMvcConfigurationSupport.addDefaultHandlerExceptionResolvers`                                                                                                              |
| 400은 WARN, 404는 로그 없음                                              | 실측(①) + 소스 `DefaultHandlerExceptionResolver`(생성자의 `setWarnLogCategory`, `logException`이 `NoResourceFoundException`은 DEBUG)                                               |
| 404를 DEBUG로 낮춘 이유가 스캐너 소음이다                                | 추론                                                                                                                                                                               |
| `on_param`은 값이 `false`만 아니면 참                                    | 소스 `AbstractErrorController.getBooleanParameter`                                                                                                                                 |
| `HandlerMethodValidationException`에 로그가 없다                         | 실측(②) + 소스(이 예외는 `ResponseStatusException` 자식, `ResponseStatusExceptionResolver`는 경고 로거가 없다)                                                                     |
| `@Validated`가 있으면 내장 메서드 검증이 꺼진다                          | 소스 `HandlerMethod.shouldValidateArguments`의 주석과 `checkArguments`                                                                                                             |
| 6.1 이전에는 경로 변수 검증이 `@Validated`로만 됐다                      | Spring 문서 기준, 재지 않았다                                                                                                                                                      |
| 제약에 걸린 필드의 거부된 값이 로그에 남는다                             | 실측(② 콘솔) + 소스 `FieldError.toString`(`rejected value [값]`). 비밀번호 필드는 재지 않았다                                                                                      |
| 검증 메시지가 `Accept-Language`를 따른다                                 | 실측(④, `ko-KR`이면 한국어)                                                                                                                                                        |
| `@ResponseStatus` 예외는 `Exception` 처리기가 먼저 잡는다                | 따로 돌린 실측. `ApiErrors.unknown`이 그 상태를 읽어 404가 된다(④ `/rs-annot`)                                                                                                     |
| `problemdetails.enabled`의 기본값 `false`, 켜면 advice 하나 등록         | 실행한 앱에서 읽은 값(⑤) + 소스 `WebMvcAutoConfiguration`(`@ConditionalOnMissingBean(ResponseEntityExceptionHandler.class)`)                                                       |
| 순서가 없으면 이름순                                                     | 실측(⑥, 이름을 바꾸자 뒤집혔다) + 소스 `ControllerAdviceBean`(안정 정렬) · `PathMatchingResourcePatternResolver`(경로를 정렬해 돈다)                                               |
| Tomcat 응답 버퍼 기본 8KB · 문턱 약 8KB                                  | 소스 `OutputBuffer.DEFAULT_BUFFER_SIZE`(Tomcat 10.1.55) + 실측(⑦, 290행째 500 · 291행째 200). 실패 전 JSON 약 8,166 · 8,195바이트는 따로 돌려 셌다                                 |
| 20행 실패의 `Content-Type`이 `application/json`으로 남는다               | 실측(⑦) + 소스 `DispatcherServlet.processHandlerException`의 `setHeader(…, null)`을 Tomcat `Response.setHeader`가 무시                                                             |
| 커밋 뒤에는 "Response already committed. Ignoring"                       | 실측(⑦) + 소스 `ResponseEntityExceptionHandler.handleExceptionInternal`                                                                                                            |
| 변환기가 생성기를 닫으며 열린 괄호를 닫는다                              | 실측(⑦ 배열 길이 4000, ⑦-2 끄면 `JsonEOFException`) + 소스 `AbstractJackson2HttpMessageConverter`(try-with-resources) · `JsonGenerator.Feature.AUTO_CLOSE_JSON_CONTENT`(기본 켜짐) |
| advice를 빼도 · `problemdetails`만 켜도 200 · 배열 4000                  | 따로 돌린 실측. 이 노트의 시나리오에는 없다                                                                                                                                        |
| 커밋된 응답에 오류가 나면 Tomcat이 연결을 끊는다                         | 실측(⑦ `/flushed` · `/stream`의 `IOException: closed`) + 소스 `StandardHostValve`(`CLOSE_NOW`)                                                                                     |
| 내 `@ExceptionHandler`는 응답 커밋을 보지 않는다                         | 실측(⑦ 마지막, 검사를 끄면 `/stream` 본문 뒤에 ProblemDetail이 붙어 200 · 정상 종료)                                                                                               |
| 클라이언트 끊김(`AsyncRequestNotUsableException`)을 부모가 말없이 넘긴다 | 따로 돌린 실측 + 소스 `ResponseEntityExceptionHandler.handleAsyncRequestNotUsableException`. 이 노트의 시나리오에는 없다                                                           |
| 같은 예외를 다시 던지면 `Failure in @ExceptionHandler`가 없다            | 실측(⑩ b · ⑪ d) + 소스 `ExceptionHandlerExceptionResolver`(던진 예외가 원래 예외 목록에 있으면 건너뛴다)                                                                           |
| 한 줄 요약의 `[스택: …]`은 콘솔에서 스택 트레이스 전체                   | `LogTap`이 로그 이벤트에 붙은 예외를 읽는다. 콘솔을 켜고 줄 수를 세지는 않았다                                                                                                     |
