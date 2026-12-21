# 07. 웹 — 서블릿과 Tomcat

컨트롤러 메서드에 `@GetMapping`을 붙이면 요청이 알아서 들어온다. 그 아래에는 20년 넘은 표준이 하나 있다. **서블릿(Servlet)** 이다.
`HttpServletRequest`, `HttpSession`, 필터, `RequestContextHolder` 같은 이름이 다 여기서 나온다.
이 문서는 Spring을 빼고 서블릿 하나를 Tomcat에 직접 올린다. 그리고 요청 · 스레드 · 세션이 실제로 어떻게 움직이는지 돌려서 본다.

> 이 문서가 받쳐 주는 노트: [Spring 기초](../spring-fundamentals/concept.md) (5절 DispatcherServlet · 7절 스코프), [스레드 모델](../thread-model/concept.md) (요청마다 스레드 하나), [트랜잭션](../transactions/concept.md) (커넥션을 `ThreadLocal`에), [관측 비용](../observability/concept.md) (MDC).
>
> 먼저 보면 좋은 것: [04. 네트워크](04-network.md) (HTTP · 소켓), [06. 동시성](06-concurrency.md) (경쟁 조건 · `ThreadLocal`).
>
> 읽는 데 40분, 마지막 연습까지 하면 1시간 30분쯤 걸린다. **예측 질문이 나오면 답을 펼치기 전에 먼저 적는다.**

## 목차

1. [서블릿 표준 — 인터페이스와 구현](#1-서블릿-표준--인터페이스와-구현)
2. [서블릿 하나를 직접 띄워 보기](#2-서블릿-하나를-직접-띄워-보기)
3. [요청이 서블릿에 닿기까지](#3-요청이-서블릿에-닿기까지)
4. [세션 — 쿠키 한 장으로 서버 메모리를 찾는다](#4-세션--쿠키-한-장으로-서버-메모리를-찾는다)
5. [같은 세션을 동시에 — 탭 두 개, ajax 두 개](#5-같은-세션을-동시에--탭-두-개-ajax-두-개)
6. [서버가 두 대면 세션은?](#6-서버가-두-대면-세션은)
7. [RequestContextHolder — 인자 없이 요청을 꺼내는 법](#7-requestcontextholder--인자-없이-요청을-꺼내는-법)
8. [직접 해 보기 — 세션 값 덮어쓰기](#8-직접-해-보기--세션-값-덮어쓰기)
9. [다 했다면](#9-다-했다면)

---

## 1. 서블릿 표준 — 인터페이스와 구현

[05. 데이터베이스](05-database.md)의 JDBC를 떠올리면 쉽다. JDBC는 `Connection` · `PreparedStatement` 같은 **인터페이스 묶음**이고, 실제로 MySQL과 이야기하는 코드는 드라이버가 구현한다.
서블릿도 같다.

```text
서블릿 표준 (jakarta.servlet)   인터페이스 묶음. "웹 요청은 이렇게 다룬다"
                               는 약속
  └ 구현: 서블릿 컨테이너        Tomcat · Jetty · Undertow
            Spring Boot는 기본으로 Tomcat을 내장한다

Spring MVC                     표준 위에 올린 프레임워크
  └ DispatcherServlet           Spring MVC도 결국 서블릿 하나다
```

자주 보는 이름은 이렇다.

| 이름                  | 무엇                                                                 | 누가 구현하나        |
| --------------------- | -------------------------------------------------------------------- | -------------------- |
| `Servlet`             | 요청을 받아 응답을 만드는 객체. 보통 `HttpServlet`을 상속해 만든다   | 개발자 (또는 Spring) |
| `ServletRequest`      | 프로토콜과 무관한 요청: 파라미터, 입력 스트림, 요청 속성             | 컨테이너             |
| `HttpServletRequest`  | 위에 HTTP를 더함: 메서드, URL, 헤더, 쿠키, `getSession()`            | 컨테이너             |
| `HttpSession`         | 같은 브라우저의 요청끼리 공유하는 서버 쪽 보관함                     | 컨테이너             |
| `Filter`              | 모든 요청 앞뒤에 끼는 관문. 인코딩, CORS, Spring Security가 여기     | 개발자               |

요청이 **두 겹**(`ServletRequest` → `HttpServletRequest`)인 이유는 역사다. 서블릿은 처음에 HTTP가 아닌 프로토콜도 받을 수 있게 설계됐다. 그래서 공통 부분과 HTTP 부분을 나눴다. 지금은 거의 HTTP만 쓰지만 그 흔적이 남았다.

### 상속과 구현 — 세 갈래

위 이름들은 따로 노는 게 아니라 족보가 있다. 크게 세 갈래다. `└`는 상속(`extends`, 인터페이스끼리도 `extends`), `··▷`는 구현(`implements`)이다.

```text
① 서블릿 — 내가(또는 Spring이) 만드는 쪽. 위가 부모

Servlet                  interface  init · service · destroy
 └ GenericServlet        abstract   service만 빼고 다 채워 둠
    └ HttpServlet        abstract   service → doGet · doPost 로 나눔
       ├ LabServlet                 이 문서의 데모 (2절)
       └ HttpServletBean            ── 여기부터 Spring ──
          └ FrameworkServlet        요청 앞뒤 정리 (7절)
             └ DispatcherServlet    컨트롤러로 보낸다

② 요청 · 응답 — 컨테이너(Tomcat)가 만드는 쪽

ServletRequest           interface  파라미터 · 입력 스트림
 └ HttpServletRequest    interface  + 메서드 · URL · 헤더 · 세션
    ··▷ RequestFacade    Tomcat     내 코드가 받는 객체 (2절)
    ··▷ Request          Tomcat     진짜 내용. Facade가 감싼다

ServletResponse          interface
 └ HttpServletResponse   interface
    ··▷ ResponseFacade   Tomcat

③ 세션

HttpSession              interface
 ··▷ StandardSessionFacade  Tomcat  내 코드가 받는 객체
 ··▷ StandardSession        Tomcat  진짜 내용. 세션 맵에 들어 있다
```

읽는 법은 하나다. **①은 내가 상속해서 만들고, ②③은 컨테이너가 구현해서 건네준다.**

- ①에서 내가 고르는 건 `HttpServlet`이다. `GenericServlet`의 `service(ServletRequest, ServletResponse)`는 추상 메서드라 직접 상속하면 HTTP 형변환부터 해야 한다. `HttpServlet`이 그 일을 해 두고 `doGet` · `doPost`만 남겨 준다. `doGet`을 안 만들면 기본 구현이 405(허용 안 된 메서드)로 답한다. 3절 호출 스택에서 `HttpServlet.service`가 두 번 보이는 게 이 계단이다.
- `DispatcherServlet`도 같은 계단 끝에 있다. Spring MVC가 "결국 서블릿 하나"라는 말이 이 뜻이다.
- ②③에서 내 코드는 인터페이스 이름(`HttpServletRequest`, `HttpSession`)만 쓴다. 실제 객체는 Tomcat의 `…Facade`다. Facade는 Tomcat 내부 객체(`Request`, `StandardSession`) 앞에 세운 얇은 껍데기다. 내 코드가 Tomcat 내부용 메서드까지 건드리지 못하게 막는다.
- 그래서 같은 코드가 Jetty에서도 돈다. 구현 클래스 이름은 바뀌어도 인터페이스는 표준이니까.

> **직접 확인하기**: 에디터에서 `ServletDemo.java`의 `extends HttpServlet`에 있는 `HttpServlet`을 정의로 이동(Go to Definition)해 본다. 클래스 선언 줄에 `extends GenericServlet`이 보인다. 한 번 더 들어가면 `implements Servlet, ServletConfig, Serializable`이다. 위 그림 ①을 두 번 클릭으로 거슬러 올라가는 것이다.

> **`javax.servlet`을 본 적이 있다면** 같은 것이다. 표준이 Oracle에서 Eclipse 재단으로 넘어가며 Jakarta EE 9(2020)에서 패키지 이름이 `javax.*` → `jakarta.*`로 바뀌었다. Spring Boot 2 · Tomcat 9까지는 `javax`, Spring Boot 3 · Tomcat 10부터는 `jakarta`다. 오래된 프로젝트에서 `javax.servlet.http.HttpSession`을 보면 이 문서의 `HttpSession`과 같은 것으로 읽으면 된다.

---

## 2. 서블릿 하나를 직접 띄워 보기

`src/main/java/com/example/demo/notes/basics/ServletDemo.java`는 Spring 없이 내장 Tomcat에 서블릿 하나와 필터 하나를 올린다. 서블릿의 핵심은 이 정도다.

```java
public static class LabServlet extends HttpServlet {
    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse res)
            throws IOException {
        res.setContentType("text/plain; charset=UTF-8");
        String body = switch (req.getRequestURI()) {
            case "/who" -> who(req);      // 서블릿 · 스레드 · 요청 객체
            case "/stack" -> stack();     // 여기까지 온 호출 스택
            case "/count" -> count(req);  // 세션의 n 을 1 올린다
            case "/ctx" -> ctx(req);      // RequestContextHolder
            default -> "?";
        };
        res.getWriter().print(body);
    }
```

### 데모 파일 지도

`ServletDemo.java` 한 파일 안에 **요청을 받는 서버**와 **요청을 보내는 손님**이 같이 들어 있다. 처음 보면 헷갈리는 부분이라 먼저 그려 둔다.

```text
ServletDemo.java
├ 서버 쪽 — 요청을 받는다
│   start()        Tomcat 을 띄우고 아래 둘을 등록한다
│   CountFilter    모든 요청 앞에 서서 지나간 수만 센다
│   LabServlet     주소(doGet 의 switch)를 보고 나눈다
│     /who        → who()        서블릿 번호 · 스레드 이름 · 요청 객체 클래스
│     /stack      → stack()      여기까지 온 호출 스택
│     /count      → count()      세션의 n 을 1 올린다
│     /count-sync → countSync()  같은 일을 잠그고 한다
│     /ctx        → ctx()        RequestContextHolder 실험
└ 손님 쪽 — 요청을 보낸다 (브라우저 대신)
    main → experiments()   출력의 ## 1 ~ ## 6 을 차례로: 요청을 보내고 찍는다
    burst()                같은 쿠키로 100개 보내기 (## 4)
```

| 출력   | 이 문서 | 손님(`experiments`)이 하는 일                                | 서버에서 도는 곳          |
| ------ | ------- | ------------------------------------------------------------ | ------------------------- |
| `## 1` | 2절     | `/who`를 3번, 이어서 20번                                    | `who()`                   |
| `## 2` | 3절     | `/stack`을 1번                                               | `CountFilter` → `stack()` |
| `## 3` | 4절     | `/count`를 쿠키 없이 → 받은 쿠키로 → 다시 쿠키 없이          | `count()`                 |
| `## 4` | 5절     | 같은 쿠키로 `/count` 100개 (동시에 · 차례로 · `/count-sync`) | `count()` · `countSync()` |
| `## 5` | 6절     | 8094에 Tomcat을 하나 더 띄우고 8093의 쿠키를 보낸다          | `count()`                 |
| `## 6` | 7절     | `/ctx`를 1번                                                 | `ctx()`                   |

**남이 만든 코드를 따라가는 순서**는 이렇다. 출력의 `## 번호`를 보고 → `experiments()`에서 같은 번호를 찍는 `println`을 찾고 → 그 아래 `get(PORT, "/주소", …)`의 주소를 보고 → 위 지도에서 그 주소의 메서드로 간다. 처음부터 끝까지 읽지 않고 **출력에서 거꾸로** 찾아가는 것이다.

### 예측은 찍는 것이다

각 절의 "예측해 보기"는 **코드를 읽거나 찾아보지 않고 감으로 찍는 것**이다. 상황 · 질문 · 힌트만 보고 한 줄씩 적는다. 틀려도 된다. 틀린 예측이 가장 오래 남는다.

### 실행

실행하면 포트 8093에 Tomcat을 띄우고, 스스로 요청을 보내 결과를 찍은 뒤 끝난다. **2 ~ 7절의 실험 여섯 개가 한꺼번에 찍힌다.** 그러니 돌리기 전에 2 ~ 7절의 "예측해 보기"를 먼저 다 적어 둔다. 출력을 먼저 보면 예측할 거리가 사라진다.

```bash
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.ServletDemo
```

### 첫 실험 — `/who`

**예측해 보기.**

> **상황**: 손님(데모)이 `/who` 주소로 요청을 3번 보낸다. 서버에는 요청을 받는 자바 객체(서블릿 `LabServlet`)가 있다. `/who`는 "어느 서블릿 객체가, 어느 스레드에서, 어떤 요청 객체로 처리했나"를 돌려준다. 이어서 `/who`를 차례로 20번 더 보낸다.

1. 요청이 올 때마다 서블릿 객체를 새로 만들까(`new LabServlet()` 세 번), 한 번 만든 걸 계속 쓸까?
   - 힌트: Spring `@RestController`의 객체는 요청마다 새로 만들어질까?
2. 스레드는 요청을 처리하는 일꾼이다. 세 요청을 한 일꾼이 다 처리할까, 매번 다른 일꾼일까? 20번 더 부르면 일꾼이 20명 더 생길까?
   - 힌트: 식당은 손님이 올 때마다 직원을 새로 뽑을까?
3. 코드에는 `HttpServletRequest req`라고 적혀 있다. 이 객체의 실제 클래스 이름을 찍으면 무엇이 나올까?
   - 힌트: `HttpServletRequest`는 인터페이스다. 인터페이스를 `new` 할 수 있나?

<details>
<summary>결과와 읽는 법</summary>

```text
## 1. 서블릿 객체와 스레드 — /who 세 번
  servlet=214034933 thread=http-nio-8093-exec-1
  servlet=214034933 thread=http-nio-8093-exec-2
  servlet=214034933 thread=http-nio-8093-exec-3
  요청 객체 = org.apache.catalina.connector.RequestFacade
  순차로 20번 더 → 쓰인 스레드 10개, exec-1 다시 나옴=true
  init() 불린 횟수 = 1
```

(이 맥에서 12번 돌렸다. 번호는 매번 다르지만 모양은 12번 모두 같았다.)

1. **서블릿은 하나다.** 세 요청 모두 같은 객체(`214034933`)가 받았고 `init()`도 한 번뿐이다. 컨테이너는 서블릿을 하나 만들어 두고 모든 요청에 다시 쓴다.
2. **요청과 스레드는 묶여 있지 않다.** `exec-1`, `exec-2`, `exec-3`은 Tomcat 스레드 풀의 스레드다. 처음 세 요청은 쉬고 있던 스레드가 돌아가며 받았을 뿐이다. 20번을 더 불러도 스레드는 10개뿐이었고 `exec-1`이 다시 나왔다. **요청이 끝나면 스레드는 풀로 돌아가 다음 요청을 받는다.** 스레드는 10개로 시작해 바쁘면 늘어나고, 기본 최대는 200개다(Spring Boot의 `server.tomcat.threads.max`). 이 "돌려 쓰기"가 8절 연습에서 다시 나온다.
3. **요청 객체는 Tomcat의 `RequestFacade`다.** `HttpServletRequest`는 인터페이스라서 객체가 될 수 없다. 코드에서 보는 이름은 약속일 뿐이고, 실제 객체는 컨테이너가 만든 구현 클래스다. JDBC의 `Connection` 뒤에 드라이버 클래스가 있는 것과 같다.

1과 2를 합치면 규칙이 하나 나온다. **객체 하나를 여러 스레드가 동시에 쓴다.** 그래서 서블릿 필드에 요청마다 바뀌는 값을 두면 다른 요청과 섞인다. Spring의 싱글톤 빈이 같은 이유로 같은 규칙을 갖는다([06. 동시성 9절](06-concurrency.md#9-스레드-안전하게-짜는-습관), [Spring 기초 7절](../spring-fundamentals/concept.md#싱글톤에-상태를-두면-안-되는-이유)).

</details>

---

## 3. 요청이 서블릿에 닿기까지

`/stack`은 `doGet` 안에서 지금 스레드의 호출 스택을 찍는다. Tomcat · 서블릿 쪽 줄만 남겼다.

**예측해 보기.**

> **상황**: 호출 스택은 "누가 누구를 불러서 여기까지 왔나"의 목록이다. `main`이 `a()`를, `a()`가 `b()`를 불렀다면 `main → a → b`가 남는다. 예외가 났을 때 보는 스택 트레이스가 바로 이것이다. 데모에는 필터(`CountFilter`)가 하나 있다. 필터는 모든 요청이 지나가는 관문이다([Spring 기초 5절](../spring-fundamentals/concept.md#5-요청-처리-흐름--dispatcherservlet)의 흐름도 ②).

1. 요청이 서블릿의 `doGet`에 닿기까지, 필터는 서블릿보다 **먼저** 불렸을까, **나중에** 불렸을까?
2. 소켓에서 바이트를 받는 일부터 `doGet`까지, 메서드가 몇 단계쯤 거칠까? (5개 안팎 / 20개 안팎 / 100개 넘게)
   - 힌트: 스레드 풀, HTTP 해석, "어느 앱의 어느 서블릿인가" 고르기, 필터를 다 지나야 한다.

<details>
<summary>결과와 읽는 법</summary>

스택은 나중에 부른 것이 위에 쌓인다. 데모는 그걸 뒤집어서, **위에서 아래로 불린 순서**로 찍는다.

```text
## 2. 요청이 서블릿에 닿기까지 — /stack (위가 먼저)
  TaskThread$WrappingRunnable.run
  ThreadPoolExecutor$Worker.run
  ThreadPoolExecutor.runWorker
  SocketProcessorBase.run
  NioEndpoint$SocketProcessor.doRun
  AbstractProtocol$ConnectionHandler.process
  AbstractProcessorLight.process
  Http11Processor.service
  CoyoteAdapter.service
  StandardEngineValve.invoke
  ErrorReportValve.invoke
  StandardHostValve.invoke
  AuthenticatorBase.invoke
  StandardContextValve.invoke
  StandardWrapperValve.invoke
  ApplicationFilterChain.doFilter
  ApplicationFilterChain.internalDoFilter
  ServletDemo$CountFilter.doFilter
  ApplicationFilterChain.doFilter
  ApplicationFilterChain.internalDoFilter
  HttpServlet.service
  HttpServlet.service
  ServletDemo$LabServlet.doGet
  ServletDemo$LabServlet.stack
  필터를 지나간 요청 수 = 24
```

Tomcat · 서블릿 쪽만 골라도 **24줄**이다. 자바 기본 라이브러리 줄(`java.lang.Thread.run` 등)은 뺐으니 실제 스택은 이보다 조금 더 깊다. 덩어리로 나누면 이렇다.

| 줄                                    | 하는 일                                                                 |
| ------------------------------------- | ----------------------------------------------------------------------- |
| `ThreadPoolExecutor` …                | 풀의 스레드 하나가 일을 받는다 (2절의 `exec-N`)                          |
| `NioEndpoint` · `Http11Processor`     | 소켓에서 바이트를 읽어 HTTP로 해석한다 ([04. 네트워크](04-network.md))    |
| `CoyoteAdapter`                       | 해석한 결과로 `Request` 객체를 만들어 컨테이너에 넘긴다                 |
| `…Valve.invoke`                       | "어느 앱의 어느 서블릿인가"를 고른다. 단계 이름(Engine · Host …)은 몰라도 된다 |
| `ApplicationFilterChain` · `doFilter` | **필터가 서블릿보다 먼저.** 필터가 `chain.doFilter()`를 불러야 다음으로 간다 |
| `HttpServlet.service` 두 번           | 첫째는 `ServletRequest`를 `HttpServletRequest`로 바꾸고, 둘째는 GET · POST를 보고 `doGet`으로 나눈다 |

`HttpServlet.service`가 두 번인 이유가 1절의 "두 겹"이다. 표준이 정한 진입점은 `service(ServletRequest, ServletResponse)`이고, `HttpServlet`이 그걸 HTTP용으로 형변환해서 `service(HttpServletRequest, HttpServletResponse)`로 다시 부른다.

Spring MVC 앱이라면 `LabServlet.doGet` 자리에 `DispatcherServlet`이 있고, 그 뒤로 컨트롤러를 찾고 부르는 단계가 이어진다. [Spring 기초 5절](../spring-fundamentals/concept.md#5-요청-처리-흐름--dispatcherservlet)의 흐름도 ①②가 이 표의 위쪽 전부이고, ③부터가 그 뒤다.

필터 수가 4인 것은 지금까지의 요청(`/who` 3번 + `/stack` 1번)이 모두 필터를 지났기 때문이다.

</details>

---

## 4. 세션 — 쿠키 한 장으로 서버 메모리를 찾는다

HTTP는 요청 하나하나가 따로다([04. 네트워크](04-network.md)). 서버는 지난 요청이 누구였는지 모른다. 그래서 "로그인한 사람"을 기억하려면 브라우저가 매번 표를 내밀어야 한다. 그 표가 쿠키이고, 표에 적힌 번호로 서버가 찾는 보관함이 세션이다.

`/count`는 세션에 숫자 `n`을 두고 1씩 올린다.

```java
HttpSession s = req.getSession();             // 없으면 만든다
Integer n = (Integer) s.getAttribute("n");
int next = (n == null ? 0 : n) + 1;
s.setAttribute("n", next);
```

데모는 이 순서로 부른다. ① 쿠키 없이 → ② ①이 받은 쿠키를 붙여서 → ③ 다시 쿠키 없이.

**예측해 보기.**

> **상황**: 손님이 `/count`를 세 번 보낸다. ① 쿠키 없이 → ② ①의 응답으로 받은 쿠키를 붙여서 → ③ 다시 쿠키 없이. `Set-Cookie`는 서버가 "다음부터 이 쿠키를 들고 와"라고 보내는 응답 헤더다.

1. 세 번의 `n`은 각각 얼마일까?
   - 힌트: 서버는 쿠키를 보고 세션(보관함)을 찾는다. 쿠키가 없으면 누군지 모른다.
2. 서버는 `Set-Cookie`를 세 번 중 언제 보낼까?

<details>
<summary>결과와 읽는 법</summary>

```text
## 3. 세션 — 쿠키 JSESSIONID
  쿠키 없이      → session=1E4F9B31 n=1 thread=http-nio-8093-exec-5
                   Set-Cookie: JSESSIONID=1E4F9B3172EBEA535DCE884E56837F8E
  같은 쿠키로    → session=1E4F9B31 n=2 thread=http-nio-8093-exec-6
                   Set-Cookie: null
  쿠키 없이 다시 → session=462348DB n=1 thread=http-nio-8093-exec-7
                   Set-Cookie: JSESSIONID=462348DB5693181E1DCD3E09B01A9618
```

- ① 쿠키가 없으니 `getSession()`이 **새 세션을 만들고**, 응답에 `Set-Cookie: JSESSIONID=…`를 실어 보낸다.
- ② 같은 쿠키를 보내니 **같은 세션**(`1E4F9B31`)을 찾아 `n=2`. 이미 쿠키가 있으니 `Set-Cookie`는 다시 오지 않는다. 스레드는 ①과 다르다. 세션은 스레드가 아니라 **쿠키**를 따라간다.
- ③ 쿠키가 없으면 서버 입장에서는 처음 보는 사람이다. 새 세션, `n=1`, 새 쿠키.

서버 안쪽은 이렇다.

```text
브라우저                          Tomcat (서버 메모리)
  Cookie: JSESSIONID=1E4F9B31 ──▶ sessions (ConcurrentHashMap)
                                    "1E4F9B31…" → 세션 { n=2 }
                                    "462348DB…" → 세션 { n=1 }
```

Tomcat은 세션들을 서버 메모리의 `ConcurrentHashMap`에 둔다(Tomcat 10.1 소스 `ManagerBase`). 아무 요청도 없이 일정 시간이 지나면 세션은 지워지고, 기본은 30분이다(`StandardContext`의 `sessionTimeout = 30`, Spring Boot는 `server.servlet.session.timeout`).

</details>

### 직접 두드려 보기 (5분)

데모를 `serve` 모드로 띄우면 5분 동안 기다린다(먼저 끝내려면 `Ctrl-C`). 그동안 다른 터미널에서 curl을 보낸다.

```bash
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.ServletDemo \
    -Pargs=serve
```

```bash
curl -i http://127.0.0.1:8093/count
```

```bash
curl -s -c c.txt -b c.txt http://127.0.0.1:8093/count
```

첫 줄은 `-i`로 응답 헤더까지 본다. 둘째 줄은 쿠키를 `c.txt`에 저장하고(`-c`) 다음 요청에 붙인다(`-b`). 두세 번 되풀이하면 `n`이 올라가고, `c.txt`를 지우면 처음부터 다시 시작한다.

이 맥에서 받은 출력:

```text
HTTP/1.1 200
Set-Cookie: JSESSIONID=E64C10C58F9F1241AEA86BA8F6E50200; Path=/; HttpOnly
Content-Type: text/plain;charset=UTF-8
...
session=E64C10C5 n=1 thread=http-nio-8093-exec-2
```

`HttpOnly`는 브라우저의 자바스크립트가 이 쿠키를 읽지 못하게 하는 표시다.

---

## 5. 같은 세션을 동시에 — 탭 두 개, ajax 두 개

4절에서 세션은 **쿠키를 따라간다**고 했다. 같은 브라우저에서 탭을 두 개 열거나, 한 화면이 ajax 요청을 동시에 두 개 보내면 둘 다 같은 쿠키를 보낸다. 그러면 서로 다른 스레드 두 개가 **같은 세션 객체**를 만진다.

데모는 `n=1`인 새 세션을 만들고, 같은 쿠키로 `/count` 100개를 동시에 보낸다. 다 끝나면 한 번 더 부른다. 더하기를 102번 한 셈이다.

비교를 위해 두 가지를 더 한다. ① 같은 100개를 하나씩 차례로 보낸다. ② 동시에 보내되, 서버가 `count()`를 세션 객체로 잠그고(`synchronized`) 한다.

**예측해 보기.**

> **상황**: 위 세 경우 모두, 시작은 `n=1`이고 더하기를 101번 하니 102가 나와야 맞다.

1. 동시에 보낸 경우, 마지막 `n`은 102일까, 그보다 작을까, 그보다 클까?
   - 힌트: [06. 동시성 2절](06-concurrency.md#2-경쟁-조건--400만-번-더했는데-111만)의 `count++`를 떠올린다. `count()`도 읽고 → 더하고 → 쓴다.
2. 하나씩 차례로 보내면? 잠그고(`synchronized`) 동시에 보내면?

<details>
<summary>결과와 읽는 법</summary>

```text
## 4. 같은 쿠키로 100개를 동시에
    n=99 (기대 102) · 실패 응답 0 · 겹친 응답 3개 · 스레드 14개
  대조군 ① 같은 100개를 하나씩 차례로
    n=102 (기대 102) · 실패 응답 0 · 겹친 응답 0개 · 스레드 14개
  대조군 ② 동시에, 단 세션으로 잠그고 (/count-sync)
    n=102 (기대 102) · 실패 응답 0 · 겹친 응답 0개 · 스레드 14개
```

읽는 법: `n`은 마지막에 본 값, `실패 응답`은 200이 아닌 응답 수, `겹친 응답`은 100개의 응답 중 **같은 `n`을 받은 응답이 몇 개 더 있었나**다.

이 맥에서 12번 돌린 결과다. 동시에 보낸 경우만 적는다. 대조군 ① · ②는 12번 모두 `n=102`, 겹친 응답 0이었다.

| 회차          | 1  | 2  | 3  | 4  | 5   | 6  | 7  | 8  | 9  | 10 | 11 | 12 |
| ------------- | -- | -- | -- | -- | --- | -- | -- | -- | -- | -- | -- | -- |
| 마지막 `n`    | 99 | 97 | 95 | 99 | 100 | 95 | 96 | 93 | 98 | 96 | 99 | 95 |
| 사라진 더하기 | 3  | 5  | 7  | 3  | 2   | 7  | 6  | 9  | 4  | 6  | 3  | 7  |
| 겹친 응답     | 3  | 5  | 7  | 3  | 2   | 7  | 6  | 9  | 4  | 6  | 3  | 7  |

- **동시에 보내면 한 번도 102가 나오지 않았다.** 매번 2 ~ 9번의 더하기가 사라졌다. 실패 응답은 늘 0이었으니 요청이 실패해서 빠진 게 아니다.
- **사라진 수와 겹친 응답 수가 12번 모두 정확히 같다.** 두 요청이 같은 `n`을 받았다는 것은, 둘이 같은 값을 읽고 같은 값을 썼다는 뜻이다. 하나가 사라진다.
- **차례로 보내거나(①) 잠그면(②) 102다.** 클라이언트나 쿠키 문제가 아니라, 동시에 "읽고 더하고 쓰기"를 한 것이 원인이다.

사라지는 개수는 기계와 부하에 따라 다르다. 이 실험은 클라이언트도 같은 JVM 안에서 돌았다. 숫자보다 "동시에면 사라지고, 잠그면 안 사라진다"는 모양을 본다.

[06. 동시성 2절](06-concurrency.md#2-경쟁-조건--400만-번-더했는데-111만)의 경쟁 조건과 같은 모양이다. `count()`는 읽고(`getAttribute`) → 더하고 → 쓴다(`setAttribute`). 두 스레드가 같은 `n=40`을 읽으면 둘 다 41을 쓰고, 둘 다 `n=41`을 응답한다. 위 표의 "겹친 응답"이 바로 그 흔적이다.

Tomcat의 세션 보관함이 `ConcurrentHashMap`인데 왜 틀릴까? 맵은 `get` 하나, `put` 하나를 안전하게 해 줄 뿐이다. **"읽고 더하고 쓰기"를 한 덩어리로 묶어 주지는 않는다**([06. 동시성 3절](06-concurrency.md#3-원자성--쪼개지지-않는-한-덩어리)). 서블릿 명세(Servlet 6.0, 7.7.1 스레드 문제)도 같은 입장이다. 컨테이너는 세션의 속성 맵 자체를 스레드 안전하게 다루고, 속성 값을 여러 요청이 동시에 만질 때의 안전은 개발자 몫이다. 대조군 ②처럼 잠그는 방법이 있고, Spring MVC에는 같은 세션의 요청을 한 줄로 세우는 설정(`synchronizeOnSession`)도 있다.

이 실험은 100개를 일부러 한꺼번에 보냈다. 실제로는 사용자 한 명이 이렇게 몰아 보낼 일이 드물어서 평소에는 잘 안 보인다. 그래서 더 위험하다. 실무에서 만나는 모양은 이렇다.

- 장바구니를 세션에 두고 두 탭에서 동시에 담으면 하나가 사라진다.
- **세션 값을 잠깐 바꿨다가 `finally`로 되돌리는 코드.** 바꿔 둔 사이에 같은 사용자의 다른 요청이 들어오면 그 요청이 바뀐 값을 읽는다. `finally`는 예외에서 원래대로 돌려 줄 뿐, **그 사이에 다른 스레드가 보는 것은 막지 못한다.** 8절 연습의 출발점이다.

</details>

---

## 6. 서버가 두 대면 세션은?

배포할 때는 보통 서버를 두 대 이상 띄우고 앞에 로드 밸런서를 둔다([배포 생명주기 노트](../deploy/concept.md)). 데모는 포트 8094에 Tomcat을 하나 더 띄우고, 8093에서 받은 쿠키를 8094에 보낸다.

**예측해 보기.**

> **상황**: 로드 밸런서가 같은 사용자의 요청을 이번엔 서버 A(8093)로, 다음엔 서버 B(8094)로 보냈다고 치자. 쿠키는 A가 내준 것이다.

1. B는 이 쿠키로 세션을 찾을까?
   - 힌트: 4절의 그림에서 세션 보관함은 어디에 있었나?

<details>
<summary>결과와 읽는 법</summary>

```text
## 5. 8093 의 쿠키를 8094 에 보낸다
  보낸 쿠키 JSESSIONID=E55F000A8A944ED5ECB625360AC66760
  8094 → session=3D447258 n=1
  Set-Cookie: JSESSIONID=3D44725847853D2F8CAC450621F9002A
  대조군: 지어낸 쿠키를 8093 에 → session=086E8267 n=1 (새 쿠키 true)
```

**못 찾는다.** 4절의 세션 보관함은 그 Tomcat의 세션 매니저 안, 즉 그 서버의 메모리에만 있다(이 실험은 두 Tomcat이 같은 JVM 안에 있었는데도 못 찾았다). 8094는 처음 보는 번호라고 보고 새 세션을 만들어 새 쿠키를 내준다. 마지막 줄의 대조군처럼, 아무렇게나 지어낸 쿠키를 8093에 보내도 똑같이 새 세션이 생긴다. 8094에게 8093의 쿠키는 지어낸 쿠키와 다를 게 없다. 로그인 정보를 세션에 두었다면 요청이 다른 서버로 갈 때마다 로그아웃된다.

해결은 세 갈래다.

| 방법                         | 어떻게                                                         | 대가                                               |
| ---------------------------- | -------------------------------------------------------------- | -------------------------------------------------- |
| 고정 세션 (sticky session)   | 로드 밸런서가 같은 쿠키를 늘 같은 서버로 보낸다                | 그 서버가 죽거나 배포로 내려가면 세션도 사라진다   |
| 세션 저장소 공유             | Spring Session으로 세션을 Redis · DB에 둔다                    | 요청마다 세션 저장소와 네트워크 왕복이 생긴다      |
| 서버에 세션을 두지 않기      | 로그인 정보를 서명한 토큰(JWT 등)에 담아 요청마다 보낸다        | 토큰을 중간에 무효로 만들기 어렵다                 |

**예측해 보기 (하나 더).** 고정 세션을 쓰는데 서버 하나를 재배포했다. 그 서버에 붙어 있던 사용자는 어떻게 될까?

<details>
<summary>답</summary>

다른 서버로 옮겨지면서 세션을 잃고 다시 로그인해야 한다. 표의 첫 줄 "대가"가 이것이다. 그래서 배포가 잦으면 세션 저장소를 공유하거나 세션을 아예 두지 않는 쪽으로 간다.

</details>

Spring Session은 기본 설정에서 바꾼 값을 그때그때 저장소에 쓰지 않는다. 요청마다 세션을 따로 읽어 오고, 요청을 마친 뒤 저장한다(`FlushMode` 기본값, 즉시 쓰는 `IMMEDIATE`면 다르다). 그래서 5절의 "잠깐 바꿨다 되돌리기"가 옆 요청에 보이는 문제는 오히려 줄어든다. 대신 같은 세션을 동시에 저장하는 요청끼리 서로의 변경을 덮어쓸 수 있다고 Spring Session 문서가 경고한다. 5절에서 더하기가 사라진 것과 같은 모양이다.

</details>

---

## 7. RequestContextHolder — 인자 없이 요청을 꺼내는 법

실무 코드에는 메서드 인자로 `HttpServletRequest`를 받지 않는데도 세션 값을 꺼내 주는 static 유틸이 흔하다. 어떻게 가능할까?

```java
var attrs = (ServletRequestAttributes)
        RequestContextHolder.currentRequestAttributes();
HttpSession session = attrs.getRequest().getSession();
```

`RequestContextHolder`는 지금 요청을 **`ThreadLocal`에 담아 두는 클래스**다([06. 동시성 9절](06-concurrency.md#9-스레드-안전하게-짜는-습관)). Spring의 `FrameworkServlet`(`DispatcherServlet`의 부모)은 요청 처리를 시작할 때 지금 요청을 여기에 넣고, `finally`에서 이전 상태로 되돌린다(spring-webmvc 6.2 소스 `processRequest` → `initContextHolders` · `resetContextHolders`). Spring Boot는 그보다 앞의 필터(`RequestContextFilter`)에서도 같은 일을 한다. 요청 하나를 스레드 하나가 처음부터 끝까지 처리하니까, 그 사이 어디서든 "지금 이 스레드의 요청"을 꺼낼 수 있다.

데모의 `/ctx`는 Spring 없이 이 일을 손으로 한다. 요청을 `RequestContextHolder`에 넣고, 같은 스레드와 **새로 만든 스레드**에서 각각 꺼내 본다.

**예측해 보기.**

> **상황**: 요청을 처리하는 스레드가 `RequestContextHolder`에 지금 요청을 넣어 두었다. 그 스레드 안에서 `new Thread(...)`로 스레드를 하나 더 만들어, 그 안에서 요청을 꺼낸다. `@Async`로 일을 넘기는 것과 같은 모양이다.

1. 같은 스레드에서 꺼내면 요청이 보일까?
2. 새로 만든 스레드에서 꺼내면 보일까?
   - 힌트: `ThreadLocal`은 이름 그대로 "스레드마다 따로"인 보관함이다([06. 동시성 9절](06-concurrency.md#9-스레드-안전하게-짜는-습관)).

<details>
<summary>결과와 읽는 법</summary>

```text
## 6. RequestContextHolder — 요청을 ThreadLocal 에
  같은 스레드=true 새 스레드=false
```

**새 스레드에서는 안 보인다.** `ThreadLocal`은 스레드마다 따로인 보관함이라 다른 스레드의 칸은 비어 있다. 그래서 `@Async`, `CompletableFuture.supplyAsync` 안에서 이런 유틸을 부르면 `IllegalStateException: No thread-bound request found`가 난다. `parallelStream()`은 더 헷갈린다. 부른 스레드도 일부 원소를 처리하기 때문에, 어떤 원소는 되고 어떤 원소는 안 된다. `@Transactional`이 새 스레드로 이어지지 않는 것과 같은 이유다([06. 동시성 9절](06-concurrency.md#9-스레드-안전하게-짜는-습관)).

이걸 거꾸로 쓸 수도 있다. 세션 유틸을 부르는 곳이 수백 군데여도 **모두 유틸 한 곳을 지나간다.** 그 유틸 안에 "덮어쓴 값이 있으면 그것을 먼저" 보는 `ThreadLocal`을 하나 두면, 부르는 쪽은 한 줄도 고치지 않고 이 스레드에서만 값을 바꿀 수 있다. 세션은 건드리지 않으니 5절 · 6절의 문제도 없다. 다음 절의 연습이 이것이다.

</details>

---

## 8. 직접 해 보기 — 세션 값 덮어쓰기

### 상황

- `SessionUtility.getUserId()`는 세션에서 사용자 id를 꺼내 주는 static 유틸이다. 저장 서비스 수백 곳이 이걸 직접 부른다.
- 묶음 저장 서비스(`BatchSaveService`)는 여러 저장 서비스를 **다른 사용자 이름으로** 실행해야 한다.
- 지금은 세션 값을 바꿨다가 `finally`로 되돌린다(`saveAllBySwappingSession`). 5절에서 본 대로 그 사이에 같은 세션의 다른 요청이 남의 id를 읽는다.
- 테스트는 하나도 없다. 유틸을 고치기가 무섭다.

목표는 **이음매(seam)를 쓰는 것**이다. 레거시 코드 책(Michael Feathers, 『Working Effectively with Legacy Code』)의 말로, **그 자리를 고치지 않고도 동작을 바꿀 수 있는 곳**을 뜻한다. 여기서는 `getUserId()`를 부르는 수백 곳이 이음매다. 그곳들은 한 줄도 고치지 않는다. 대신 유틸 안에 `ThreadLocal`을 하나 두고, 그 동작을 켜는 스위치로 `runAs`를 만든다.

### 연습 공간 쓰는 법

- **위치**: `src/practice/java/com/example/demo/practice/session/`. 파일마다 맨 위에 **(주어진 것)** 인지 **TODO** 인지 적혀 있다.
- 학습자용 브랜치에서 푼다. main의 빈칸은 그대로 두어 다시 풀 수 있게 한다.

```bash
git switch -c practice/session-1
```

| 단계 | 할 일                                                        | 실행                                               | 처음 상태       |
| ---- | ------------------------------------------------------------ | -------------------------------------------------- | --------------- |
| 1    | `SessionUtility`에 `ThreadLocal` 덮어쓰기와 `runAs` (TODO 1) | `./gradlew practiceTest --tests '*session.Step1*'` | 초록 1 · 빨강 6 |
| 2    | `BatchSaveService.saveAll`을 `runAs`로 (TODO 2)              | `./gradlew practiceTest --tests '*session.Step2*'` | 초록 1 · 빨강 2 |

**두 단계 모두 첫 테스트는 처음부터 초록이다.** 일부러 그렇게 만들었다.

- 1단계의 `덮어쓰지_않으면_세션_값_그대로`는 **고치기 전의 동작을 고정하는 테스트**다. 수백 곳의 호출부가 안전하다는 근거가 이 한 줄이다. "덮어쓰지 않으면 예전과 똑같다"가 테스트로 묶여 있으면, 부르는 곳이 몇 군데든 바뀐 게 없다고 말할 수 있다. 다 고친 뒤에도 초록이어야 한다.
- 2단계의 `옛_방식은_같은_세션의_다른_요청에게_바꾼_값이_보인다`는 5절의 위험을 그대로 보여 주는 테스트다. 옆 탭 요청이 `999`를 본다.

테스트가 하나도 없는 프로젝트라면 이렇게 **지금 고치는 곳 주변부터** 쌓는 게 현실적인 시작이다.

### 1단계에서 지켜야 할 것

테스트 일곱 개가 각각 하나씩 지킨다. 테스트의 "다른 요청"은 실제 Tomcat처럼 **미리 떠 있는 풀 스레드**가 받는다(`Requests.Worker`).

1. 덮어쓰지 않으면 세션 값 그대로
2. `runAs` 안에서는 덮어쓴 값
3. `runAs`가 끝나면 원래대로, **안에서 예외가 나도**
4. `runAs` 안에서 `runAs`를 또 불러도 한 겹씩 돌아온다
5. 같은 세션의 **다른 요청(다른 스레드)** 은 덮어쓴 값을 보지 않는다
6. **같은 스레드가 다음에 받는 요청**에 값이 남지 않는다 (2절의 "돌려 쓰기")
7. 요청이 없는 스레드(배치 · `@Async`)에서도 `runAs` 안에서는 덮어쓴 값

<details>
<summary>막혔을 때 — 틀린 답이 내는 모양 (직접 돌려 본 것)</summary>

1단계 명령(`--tests '*session.Step1*'`)으로 돌렸을 때다.

| 이렇게 짜면                                     | 깨지는 테스트                   |
| ----------------------------------------------- | ------------------------------- |
| `ThreadLocal` 대신 `static` 필드 하나           | 5번 (2단계에서 하나 더)         |
| `finally` 없이 끝에서만 되돌리기                | 3번 · 6번 + 1번 · 4번 (4개)     |
| `finally`에서 이전 값을 보지 않고 늘 `remove()` | 4번                             |
| 세션을 먼저 읽고 나서 덮어쓴 값을 본다          | 7번 (요청이 없으면 세션이 없다) |
| `InheritableThreadLocal`                        | 안 깨진다 (아래)                |

- **둘째 줄**: 예외로 빠져나가면 `999`가 그 스레드에 **남는다.** 6번이 바로 그걸 잡는다. 같은 풀 스레드가 받은 다음 요청(사용자 2)이 `999`를 본다. 1번 · 4번까지 깨지는 것도 같은 이유다. JUnit은 테스트를 같은 스레드에서 차례로 돌리니, 앞 테스트가 남긴 `999`를 뒤 테스트가 받는다. 몇 개가 깨지는지는 테스트가 도는 순서에 달려 있다. `remove()`를 `finally`에 두는 이유다.
- **마지막 줄**: `InheritableThreadLocal`은 스레드를 **새로 만들 때** 부모의 값을 물려준다. Tomcat 풀 스레드는 미리 떠 있으니 옆 요청으로는 새지 않는다. 위험은 다른 데 있다. `runAs` 안에서 처음 만들어진 스레드(예: 처음 쓰는 스레드 풀의 워커)가 `999`를 물려받고, 그 스레드가 풀에 남아 계속 일한다. 이 테스트들로는 잡지 않으니, 그냥 `ThreadLocal`을 쓴다.
- 테스트가 가려내지 못하는 차이도 있다. `finally`에서 이전 값이 `null`일 때 `remove()` 대신 `set(null)`을 해도 테스트는 통과한다. 값은 같고, 스레드에 빈 칸이 하나 남느냐의 차이다. 정답지는 `remove()`를 쓴다.

</details>

정답지는 `src/main/java/com/example/demo/notes/basics/session/SessionOverrideAnswer.java`다. **10분 넘게 막혔을 때만** 연다.

---

## 9. 다 했다면

### 할 수 있다

- [ ] `ServletRequest` · `HttpServletRequest` · `HttpSession`이 각각 무엇이고, 실제 객체는 누가 만드는지 말할 수 있다
- [ ] 1절 그림 ①(`Servlet` → `GenericServlet` → `HttpServlet` → `DispatcherServlet`)을 보지 않고 그릴 수 있다
- [ ] 서블릿(또는 Spring 싱글톤 빈) 필드에 요청 값을 두면 왜 섞이는지 2절 결과로 설명할 수 있다
- [ ] curl로 `JSESSIONID`를 받아 같은 세션을 이어 쓰고, 쿠키를 빼서 새 세션을 만들 수 있다
- [ ] 같은 사용자의 동시 요청에서 세션 값이 사라지는 이유를 06의 경쟁 조건과 이어서 설명할 수 있다
- [ ] 서버 두 대에서 세션이 사라지는 이유와 해결 세 갈래를 말할 수 있다
- [ ] 인자 없이 세션을 꺼내는 유틸이 무엇에 기대는지, `@Async` 안에서 왜 깨지는지 말할 수 있다
- [ ] 8절 연습을 정답지 없이 초록으로 만들 수 있다
- [ ] 코드 리뷰에서 "세션 값을 잠깐 바꿨다 `finally`로 되돌리는" 코드를 보면 무엇이 위험한지 짚을 수 있다

### 기억할 숫자 셋

| 숫자           | 무엇                                                              |
| -------------- | ----------------------------------------------------------------- |
| 1              | 서블릿 객체 수. 요청이 몇 개든 하나를 모든 스레드가 같이 쓴다     |
| 30분           | 세션 기본 만료 시간 (Tomcat · Spring Boot 기본값)                 |
| 102 → 93 ~ 100 | 같은 세션에 100개를 동시에 더했을 때 (이 맥에서 12번). 잠그면 102 |

### 지금은 건너뛰어도 되는 것

| 주제                                              | 이런 일이 생기면 펼친다                                         | 어디서                                                                                      |
| ------------------------------------------------- | --------------------------------------------------------------- | ------------------------------------------------------------------------------------------- |
| Filter와 Interceptor의 차이                       | 공통 처리를 어디에 둘지 고를 때                                 | [Spring 기초 5절](../spring-fundamentals/concept.md#filter와-interceptor의-차이)            |
| 서블릿 비동기 · WebFlux                           | 요청 하나가 스레드 하나를 오래 붙잡아 스레드가 모자랄 때         | [스레드 모델](../thread-model/concept.md)                                                   |
| 가상 스레드와 `ThreadLocal`                       | 가상 스레드를 켰는데 MDC · 요청 정보가 이상할 때                 | [관측 비용 노트](../observability/concept.md)                                               |
| `ScopedValue`                                     | "범위 안에서만 바꾸는 값"을 `ThreadLocal` 없이 쓰고 싶을 때. Java 21에서는 미리보기 기능이고, Java 25에서 정식이 됐다 | [JEP 506](https://openjdk.org/jeps/506)                                                                                     |
| Spring Session (Redis)                            | 서버를 여러 대로 늘리는데 세션을 써야 할 때                      | Spring Session 문서                                                                          |
| `synchronizeOnSession`                            | 같은 세션의 요청을 한 줄로 세워야 할 때 (Spring MVC 설정)        | `RequestMappingHandlerAdapter`                                                               |
| 세션 고정 공격 · 쿠키 속성(`Secure` · `SameSite`) | 로그인 · 보안 설정을 만질 때                                    | Spring Security 문서                                                                         |
| `web.xml` · WAR 배포                              | 내장 Tomcat이 아닌 외부 Tomcat에 올리는 옛 프로젝트를 만날 때    | Tomcat 문서                                                                                  |

다음: [Spring 기초 5절](../spring-fundamentals/concept.md#5-요청-처리-흐름--dispatcherservlet)에서 `DispatcherServlet` 뒤의 길(핸들러 매핑 → 컨트롤러 → JSON 변환)을 이어서 본다.

[기초 목차](README.md)
