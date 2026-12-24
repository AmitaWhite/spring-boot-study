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

| 이름                 | 무엇                                                               | 누가 구현하나        |
| -------------------- | ------------------------------------------------------------------ | -------------------- |
| `Servlet`            | 요청을 받아 응답을 만드는 객체. 보통 `HttpServlet`을 상속해 만든다 | 개발자 (또는 Spring) |
| `ServletRequest`     | 프로토콜과 무관한 요청: 파라미터, 입력 스트림, 요청 속성           | 컨테이너             |
| `HttpServletRequest` | 위에 HTTP를 더함: 메서드, URL, 헤더, 쿠키, `getSession()`          | 컨테이너             |
| `HttpSession`        | 같은 브라우저의 요청끼리 공유하는 서버 쪽 보관함                   | 컨테이너             |
| `Filter`             | 모든 요청 앞뒤에 끼는 관문. 인코딩, CORS, Spring Security가 여기   | 개발자               |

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
    main → experiments(N)  N절의 sectionN() 만 부른다
    section2() ~ section7()  요청을 보내고 결과를 찍는다
    burst()                같은 쿠키로 100개 보내기 (5절)
```

| 이 문서 | 실행 인자  | 손님(`sectionN`)이 하는 일                                   | 서버에서 도는 곳          |
| ------- | ---------- | ------------------------------------------------------------ | ------------------------- |
| 2절     | `-Pargs=2` | `/who`를 3번, 이어서 20번                                    | `who()`                   |
| 3절     | `-Pargs=3` | `/stack`을 1번                                               | `CountFilter` → `stack()` |
| 4절     | `-Pargs=4` | `/count`를 쿠키 없이 → 받은 쿠키로 → 다시 쿠키 없이          | `count()`                 |
| 5절     | `-Pargs=5` | 같은 쿠키로 `/count` 100개 (동시에 · 차례로 · `/count-sync`) | `count()` · `countSync()` |
| 6절     | `-Pargs=6` | 8094에 Tomcat을 하나 더 띄우고 8093의 쿠키를 보낸다          | `count()`                 |
| 7절     | `-Pargs=7` | `/ctx`를 1번                                                 | `ctx()`                   |

**남이 만든 코드를 따라가는 순서**는 이렇다. 출력의 `## N절`을 보고 → `sectionN()`을 찾고 → 그 안의 `get(PORT, "/주소", …)`나 `burst("/주소", …)`에서 주소를 보고 → 위 지도에서 그 주소의 메서드로 간다. 처음부터 끝까지 읽지 않고 **출력에서 거꾸로** 찾아가는 것이다.

### 절마다 이렇게 한다

1. **읽는다.** 절 앞부분의 설명과 코드.
2. **찍는다.** "예측해 보기"의 질문에 한 줄씩 적는다. 코드를 읽거나 찾아보지 않고 감으로 찍는 것이다. 틀려도 된다. 틀린 예측이 가장 오래 남는다.
3. **돌린다.** 그 절 번호를 인자로 준다. 포트 8093에 Tomcat을 띄우고, 그 절의 요청만 보내 찍은 뒤 끝난다.
4. **맞춰 본다.** "결과와 읽는 법"을 펼친다.

```bash
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.ServletDemo -Pargs=2
```

인자를 빼면 2 ~ 7절을 한 번에 다 찍는다. 다 읽은 뒤 다시 훑어볼 때 쓴다.

### 첫 실험 — `/who`

**예측해 보기.**

> **상황**: 손님(데모)이 `/who` 주소로 요청을 3번 보낸다. 서버에는 요청을 받는 자바 객체(서블릿 `LabServlet`)가 있다. `/who`는 "어느 서블릿 객체가, 어느 스레드에서, 어떤 요청 객체로 처리했나"를 돌려준다. 이어서 `/who`를 차례로 20번 더 보낸다.

1. 요청이 올 때마다 서블릿 객체를 새로 만들까(`new LabServlet()` 세 번), 한 번 만든 걸 계속 쓸까?
   - 힌트: Spring `@RestController`의 객체는 요청마다 새로 만들어질까?
2. 스레드는 요청을 처리하는 일꾼이다. 세 요청을 한 일꾼이 다 처리할까, 매번 다른 일꾼일까? 20번 더 부르면 일꾼이 20명 더 생길까?
   - 힌트: 식당은 손님이 올 때마다 직원을 새로 뽑을까?
3. 코드에는 `HttpServletRequest req`라고 적혀 있다. 이 객체의 실제 클래스 이름을 찍으면 무엇이 나올까?
   - 힌트: `HttpServletRequest`는 인터페이스다. 인터페이스를 `new` 할 수 있나?

적었으면 위의 명령(`-Pargs=2`)을 돌린다.

<details>
<summary>결과와 읽는 법</summary>

```text
## 2절 · 서블릿 객체와 스레드 — /who 세 번
  servlet=259033993 thread=http-nio-8093-exec-1
  servlet=259033993 thread=http-nio-8093-exec-2
  servlet=259033993 thread=http-nio-8093-exec-3
  요청 객체 = org.apache.catalina.connector.RequestFacade
  순차로 20번 더 → 쓰인 스레드 10개, exec-1 다시 나옴=true
  init() 불린 횟수 = 1
```

(이 맥에서 12번 돌렸다. 번호는 실행마다 다를 수 있지만 모양은 12번 모두 같았다.)

1. **서블릿은 하나다.** 세 요청 모두 같은 객체(`259033993`)가 받았고 `init()`도 한 번뿐이다. 컨테이너는 서블릿을 하나 만들어 두고 모든 요청에 다시 쓴다.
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

적었으면 돌린다.

```bash
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.ServletDemo -Pargs=3
```

<details>
<summary>결과와 읽는 법</summary>

스택은 나중에 부른 것이 위에 쌓인다. 데모는 그걸 뒤집어서, **위에서 아래로 불린 순서**로 찍는다.

```text
## 3절 · 요청이 서블릿에 닿기까지 — /stack (위가 먼저)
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
  필터를 지나간 요청 수 = 1
```

Tomcat · 서블릿 쪽만 골라도 **24줄**이다. 자바 기본 라이브러리 줄(`java.lang.Thread.run` 등)은 뺐으니 실제 스택은 이보다 조금 더 깊다. 덩어리로 나누면 이렇다.

| 줄                                    | 하는 일                                                                                              |
| ------------------------------------- | ---------------------------------------------------------------------------------------------------- |
| `ThreadPoolExecutor` …                | 풀의 스레드 하나가 일을 받는다 (2절의 `exec-N`)                                                      |
| `NioEndpoint` · `Http11Processor`     | 소켓에서 바이트를 읽어 HTTP로 해석한다 ([04. 네트워크](04-network.md))                               |
| `CoyoteAdapter`                       | 해석한 결과로 `Request` 객체를 만들어 컨테이너에 넘긴다                                              |
| `…Valve.invoke`                       | "어느 앱의 어느 서블릿인가"를 고른다. 단계 이름(Engine · Host …)은 몰라도 된다                       |
| `ApplicationFilterChain` · `doFilter` | **필터가 서블릿보다 먼저.** 필터가 `chain.doFilter()`를 불러야 다음으로 간다                         |
| `HttpServlet.service` 두 번           | 첫째는 `ServletRequest`를 `HttpServletRequest`로 바꾸고, 둘째는 GET · POST를 보고 `doGet`으로 나눈다 |

`HttpServlet.service`가 두 번인 이유가 1절의 "두 겹"이다. 표준이 정한 진입점은 `service(ServletRequest, ServletResponse)`이고, `HttpServlet`이 그걸 HTTP용으로 형변환해서 `service(HttpServletRequest, HttpServletResponse)`로 다시 부른다.

Spring MVC 앱이라면 `LabServlet.doGet` 자리에 `DispatcherServlet`이 있고, 그 뒤로 컨트롤러를 찾고 부르는 단계가 이어진다. [Spring 기초 5절](../spring-fundamentals/concept.md#5-요청-처리-흐름--dispatcherservlet)의 흐름도 ①②가 이 표의 위쪽 전부이고, ③부터가 그 뒤다.

마지막 줄의 1은 이 절에서 보낸 `/stack` 한 번이 필터를 지났다는 뜻이다. 인자 없이 전부 돌리면 앞 절의 `/who` 23번까지 더해 24가 나온다. 모든 요청이 필터를 지난다.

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

적었으면 돌린다.

```bash
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.ServletDemo -Pargs=4
```

<details>
<summary>결과와 읽는 법</summary>

```text
## 4절 · 세션 — 쿠키 JSESSIONID
  쿠키 없이      → session=449BDA41 n=1 thread=http-nio-8093-exec-1
                   Set-Cookie: JSESSIONID=449BDA41DDEBDD38A512FB0F3AFAAC6D
  같은 쿠키로    → session=449BDA41 n=2 thread=http-nio-8093-exec-2
                   Set-Cookie: null
  쿠키 없이 다시 → session=70032FEB n=1 thread=http-nio-8093-exec-3
                   Set-Cookie: JSESSIONID=70032FEB39FF70B866ECC6EB1543F278
```

- ① 쿠키가 없으니 `getSession()`이 **새 세션을 만들고**, 응답에 `Set-Cookie: JSESSIONID=…`를 실어 보낸다.
- ② 같은 쿠키를 보내니 **같은 세션**(`449BDA41`)을 찾아 `n=2`. 이미 쿠키가 있으니 `Set-Cookie`는 다시 오지 않는다. 스레드는 ①과 다르다. 세션은 스레드가 아니라 **쿠키**를 따라간다.
- ③ 쿠키가 없으면 서버 입장에서는 처음 보는 사람이다. 새 세션, `n=1`, 새 쿠키.

서버 안쪽은 이렇다.

```text
브라우저                          Tomcat (서버 메모리)
  Cookie: JSESSIONID=449BDA41 ──▶ sessions (ConcurrentHashMap)
                                    "449BDA41…" → 세션 { n=2 }
                                    "70032FEB…" → 세션 { n=1 }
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

데모는 `/count`를 한 번 불러 `n=1`인 새 세션을 만든다. 그 쿠키로 `/count` 100개를 동시에 보내고, 다 끝나면 한 번 더 부른다. `n=1`에서 101번 더하니 102가 나와야 맞다.

비교를 위해 두 가지를 더 한다. ① 같은 100개를 하나씩 차례로 보낸다. ② 동시에 보내되, 서버가 `count()`를 세션 객체로 잠그고(`synchronized`) 한다.

**예측해 보기.**

> **상황**: 위 세 경우 모두 `n=1`에서 시작해 101번 더한다. 102가 나와야 맞다.

1. 동시에 보낸 경우, 마지막 `n`은 102일까, 그보다 작을까, 그보다 클까?
   - 힌트: [06. 동시성 2절](06-concurrency.md#2-경쟁-조건--400만-번-더하면-몇이-나올까)의 `count++`를 떠올린다. `count()`도 읽고 → 더하고 → 쓴다.
2. 하나씩 차례로 보내면? 잠그고(`synchronized`) 동시에 보내면?

적었으면 돌린다.

```bash
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.ServletDemo -Pargs=5
```

<details>
<summary>결과와 읽는 법</summary>

```text
## 5절 · 같은 쿠키로 100개를 동시에
    n=95 (기대 102) · 실패 응답 0 · 겹친 응답 7개 · 스레드 13개
  대조군 ① 같은 100개를 하나씩 차례로
    n=102 (기대 102) · 실패 응답 0 · 겹친 응답 0개 · 스레드 13개
  대조군 ② 동시에, 단 세션으로 잠그고 (/count-sync)
    n=102 (기대 102) · 실패 응답 0 · 겹친 응답 0개 · 스레드 15개
```

읽는 법: `n`은 마지막에 본 값, `실패 응답`은 200이 아닌 응답 수, `겹친 응답`은 100개의 응답 중 **같은 `n`을 받은 응답이 몇 개 더 있었나**다. `스레드`는 100개를 처리한 서로 다른 Tomcat 스레드 수다. 차례로 보내도 여러 개인 것은, 쉬던 스레드가 돌아가며 받기 때문이다(2절).

**동시에 보내면 더하기가 사라진다.** 원인은 [06. 동시성 2절](06-concurrency.md#2-경쟁-조건--400만-번-더하면-몇이-나올까)의 경쟁 조건과 같다. `count()`는 읽고(`getAttribute`) → 더하고 → 쓴다(`setAttribute`). 두 스레드가 같은 `n=40`을 읽으면 둘 다 41을 쓰고, 둘 다 `n=41`을 응답한다. 더하기 하나가 사라지고, 같은 `n`을 받은 응답이 하나 생긴다. "겹친 응답"이 그 흔적이다.

**차례로 보내거나(①) 잠그면(②) 102다.** 그러니 클라이언트나 쿠키 문제가 아니라, 동시에 "읽고 더하고 쓰기"를 한 것이 원인이다.

`-Pargs=5`로 이 맥에서 12번 돌렸다. 동시에 보낸 경우만 적는다. 대조군 ① · ②는 12번 모두 `n=102`였다.

| 회차          | 1   | 2   | 3   | 4   | 5   | 6   | 7   | 8   | 9   | 10  | 11      | 12  |
| ------------- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | ------- | --- |
| 마지막 `n`    | 95  | 99  | 94  | 98  | 96  | 99  | 96  | 94  | 95  | 94  | **102** | 98  |
| 사라진 더하기 | 7   | 3   | 8   | 4   | 6   | 3   | 6   | 8   | 7   | 8   | 0       | 4   |
| 겹친 응답     | 7   | 3   | 8   | 4   | 6   | 3   | 6   | 8   | 7   | 8   | 0       | 4   |

- **사라진 수와 겹친 응답 수가 12번 모두 같다.** 사라진 더하기는 모두 "같은 값을 읽고 같은 값을 쓴" 것이다. 실패 응답은 늘 0이었다.
- **11회차는 102다.** 이번에는 운 좋게 안 겹쳤을 뿐이다. 경쟁 조건은 한 번 돌려 맞았다고 없는 게 아니다. 사라지는 개수도 매번, 기계마다 다르다(2 ~ 7절을 한 번에 돌린 실행에서는 14개가 사라진 적도 있다).

Tomcat의 세션 보관함이 `ConcurrentHashMap`인데 왜 틀릴까? 맵은 `get` 하나, `put` 하나를 안전하게 해 줄 뿐이다. **"읽고 더하고 쓰기"를 한 덩어리로 묶어 주지는 않는다**([06. 동시성 3절](06-concurrency.md#3-원자성--쪼개지지-않는-한-덩어리)). 그 덩어리의 안전은 개발자 몫이다(서블릿 명세 6.0, 7.7.1). 대조군 ②처럼 잠그는 방법이 있다.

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

적었으면 돌린다.

```bash
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.ServletDemo -Pargs=6
```

<details>
<summary>결과와 읽는 법</summary>

```text
## 6절 · 8093 의 쿠키를 8094 에 보낸다
  보낸 쿠키 JSESSIONID=BC399DFBFCF53807E77654088C6ECE7E
  8094 → session=7A23AF99 n=1
  Set-Cookie: JSESSIONID=7A23AF9922BE9CD7AD63979E400CB3C0
  대조군: 지어낸 쿠키를 8093 에 → session=9E75E5D3 n=1 (새 쿠키 true)
```

**못 찾는다.** 4절의 세션 보관함은 그 Tomcat의 세션 매니저 안, 즉 그 서버의 메모리에만 있다(이 실험은 두 Tomcat이 같은 JVM 안에 있었는데도 못 찾았다). 8094는 처음 보는 번호라고 보고 새 세션을 만들어 새 쿠키를 내준다. 마지막 줄의 대조군처럼, 아무렇게나 지어낸 쿠키를 8093에 보내도 똑같이 새 세션이 생긴다. 8094에게 8093의 쿠키는 지어낸 쿠키와 다를 게 없다. 로그인 정보를 세션에 두었다면 요청이 다른 서버로 갈 때마다 로그아웃된다.

</details>

가장 쉬운 해결은 **고정 세션(sticky session)** 이다. 로드 밸런서가 같은 쿠키를 늘 같은 서버로 보낸다.

**예측해 보기 (하나 더).** 고정 세션을 쓰는데 서버 하나를 재배포했다. 그 서버에 붙어 있던 사용자는 어떻게 될까?

<details>
<summary>답</summary>

다른 서버로 옮겨지면서 세션을 잃고 다시 로그인해야 한다. 그래서 배포가 잦으면 세션 저장소를 공유하거나 세션을 아예 두지 않는 쪽으로 간다.

</details>

해결은 세 갈래다.

| 방법                       | 어떻게                                                   | 대가                                             |
| -------------------------- | -------------------------------------------------------- | ------------------------------------------------ |
| 고정 세션 (sticky session) | 로드 밸런서가 같은 쿠키를 늘 같은 서버로 보낸다          | 그 서버가 죽거나 배포로 내려가면 세션도 사라진다 |
| 세션 저장소 공유           | Spring Session으로 세션을 Redis · DB에 둔다              | 요청마다 세션 저장소와 네트워크 왕복이 생긴다    |
| 서버에 세션을 두지 않기    | 로그인 정보를 서명한 토큰(JWT 등)에 담아 요청마다 보낸다 | 토큰을 중간에 무효로 만들기 어렵다               |

Spring Session은 기본 설정에서 바꾼 값을 그때그때 저장소에 쓰지 않는다. 요청마다 세션을 따로 읽어 오고, 요청을 마친 뒤 저장한다(`FlushMode` 기본값, 즉시 쓰는 `IMMEDIATE`면 다르다). 그래서 5절의 "잠깐 바꿨다 되돌리기"가 옆 요청에 보이는 문제는 오히려 줄어든다. 대신 같은 세션을 동시에 저장하는 요청끼리 서로의 변경을 덮어쓸 수 있다고 Spring Session 문서가 경고한다. 5절에서 더하기가 사라진 것과 같은 모양이다.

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

적었으면 돌린다.

```bash
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.ServletDemo -Pargs=7
```

<details>
<summary>결과와 읽는 법</summary>

```text
## 7절 · RequestContextHolder — 요청을 ThreadLocal 에
  같은 스레드=true 새 스레드=false
```

**새 스레드에서는 안 보인다.** `ThreadLocal`은 스레드마다 따로인 보관함이라 다른 스레드의 칸은 비어 있다. 그래서 `@Async`, `CompletableFuture.supplyAsync` 안에서 이런 유틸을 부르면 `IllegalStateException: No thread-bound request found`가 난다. `parallelStream()`은 더 헷갈린다. 부른 스레드도 일부 원소를 처리하기 때문에, 어떤 원소는 되고 어떤 원소는 안 된다. `@Transactional`이 새 스레드로 이어지지 않는 것과 같은 이유다([06. 동시성 9절](06-concurrency.md#9-스레드-안전하게-짜는-습관)).

</details>

**"스레드마다 따로"를 거꾸로 쓸 수도 있다.** 세션 유틸을 부르는 곳이 수백 군데여도 **모두 유틸 한 곳을 지나간다.** 그 유틸 안에 `ThreadLocal`을 하나 두고 "여기에 덮어쓴 값이 있으면 세션보다 먼저 본다"고 하면, 부르는 쪽은 한 줄도 고치지 않고 **이 스레드에서만** 사용자 id를 바꿀 수 있다. 세션은 건드리지 않으니, 같은 세션의 다른 요청(5절)은 원래 값을 그대로 본다. 다음 절의 연습이 이것이다.

---

## 8. 직접 해 보기 — 세션 값 덮어쓰기

### 상황

- `SessionUtility.getUserId()`는 세션에서 사용자 id를 꺼내 주는 static 유틸이다. 저장 서비스 수백 곳이 이걸 직접 부른다.
- 묶음 저장 서비스(`BatchSaveService`)는 저장 서비스 두 개를 **다른 사용자 이름으로** 실행해야 한다.
- 지금은 세션 값을 바꿨다가 `finally`로 되돌린다. 5절에서 본 대로, 그 사이에 같은 세션의 다른 요청(옆 탭)이 남의 id를 읽는다.
- 테스트는 하나도 없다. 유틸을 고치기가 무섭다.

### 끝나면 이렇게 된다

```java
// 지금 — 세션을 잠깐 바꿨다 되돌린다 (BatchSaveService, 주어진 것)
session.setAttribute("userId", 999L);
try {
    return saveBoth();       // 이 사이에 옆 탭이 999를 본다
} finally {
    session.setAttribute("userId", original);
}

// 다 하면 — 세션은 그대로, 이 스레드에서만 999
return SessionUtility.runAs(999L, this::saveBoth);
```

- 고치는 곳은 두 군데다. `SessionUtility` 안쪽(1단계)과 `BatchSaveService.saveAll` 한 줄(2단계).
- `getUserId()`를 부르는 수백 곳은 **한 줄도 안 바뀐다.** 레거시 코드 책(Michael Feathers, 『Working Effectively with Legacy Code』)은 이런 자리를 **이음매(seam)** 라고 부른다. 그 자리를 고치지 않고도 동작을 바꿀 수 있는 곳이다. 테스트가 없는 코드에서 이음매를 내고 "지금 동작"을 고정하는 일반적인 순서는 [테스트 없는 코드 바꾸기](../legacy-seams/concept.md)가 다룬다(이 연습을 끝낸 뒤 펼친다).
- 끝은 테스트로 정해져 있다. 1단계 7개, 2단계 3개가 모두 초록이면 끝이다.

### 미리 알아 둘 문법 셋

| 문법                | 뜻                                                                                                |
| ------------------- | ------------------------------------------------------------------------------------------------- |
| `Supplier<T> work`  | 인자 없이 값 하나를 돌려주는 함수. `work.get()`을 부를 때 비로소 실행된다                         |
| `() -> "저장 성공"` | `Supplier`를 만드는 람다. `SessionUtility::getUserId`는 `() -> SessionUtility.getUserId()`의 줄임 |
| `<T> T runAs(…)`    | 제네릭 메서드. `work`가 `Long`을 돌려주면 `runAs`도 `Long`을, `String`이면 `String`을 돌려준다    |

`ThreadLocal`은 `set(값)` · `get()` · `remove()` 세 개만 쓴다([06. 동시성 9절](06-concurrency.md#9-스레드-안전하게-짜는-습관)).

### 준비

학습자용 브랜치에서 푼다. main의 빈칸은 그대로 두어 다시 풀 수 있게 한다.

```bash
git switch -c practice/session-1
```

파일은 `src/practice/java/com/example/demo/practice/session/`에 있다.

| 파일                    | 고치나        | 무엇                                                    |
| ----------------------- | ------------- | ------------------------------------------------------- |
| `SessionUtility.java`   | **TODO 1**    | 세션 유틸. 여기에 `ThreadLocal`과 `runAs`를 넣는다      |
| `BatchSaveService.java` | **TODO 2**    | 묶음 저장. 옛 방식(`saveAllBySwappingSession`)이 있다   |
| `OrderSaveService` 등   | 읽기만        | `"주문(커피) by " + getUserId()`를 돌려주는 저장 서비스 |
| `Requests.java`         | 읽기만        | 테스트용 요청 흉내 (아래 "테스트 하나 읽어 보기")       |
| `Step1_…` · `Step2_…`   | 고치지 않는다 | 테스트                                                  |

### 테스트 하나 읽어 보기

빨간 테스트가 무엇을 확인하는지 읽을 수 있어야 고칠 수 있다. 1단계의 5번 테스트를 풀어 본다.

```java
@BeforeEach
void 사용자_1로_로그인한_요청() {
    session = Requests.login(1L);    // 세션에 userId=1
    Requests.bind(session);          // 이 스레드가 그 요청을 처리 중
    otherTab = new Requests.Worker("옆-탭-요청");
}

@Test
void 같은_세션의_다른_요청은_덮어쓴_값을_보지_않는다() {
    Long seenByOther = SessionUtility.runAs(999L,
            () -> otherTab.handle(session, SessionUtility::getUserId));

    assertThat(seenByOther).isEqualTo(1L);
}
```

- **테스트 스레드** = 사용자 1의 요청을 처리하는 Tomcat 스레드다. `@BeforeEach`가 Spring 대신 요청을 묶어 준다.
- **`otherTab`** = 같은 사용자의 옆 탭 요청을 받는 **다른** 풀 스레드다. 실제 Tomcat처럼 미리 떠 있다.
- `runAs(999L, …)` 안에서 옆 탭에게 "같은 세션으로 `getUserId()`를 불러 봐"라고 시킨다.
- 옆 탭은 `1`을 봐야 한다. `999`가 보이면 5절의 문제가 그대로 남은 것이다.

다른 테스트에 나오는 것 셋도 같은 식이다.

- `Requests.Worker`의 `withoutRequest(…)`: 요청이 없는 스레드(배치 · `@Async`)에서 일한다.
- `session.writes`: 세션에 쓴 횟수.
- `batch.midway`: 2단계에서 두 저장 사이에 옆 탭이 끼어드는 틈.

### 1단계 — 한 걸음씩

```bash
./gradlew practiceTest --tests '*session.Step1*'
```

콘솔에는 테스트마다 `PASSED`나 `FAILED` 줄이 하나씩 찍힌다. 빨강이 있으면 끝에 `7 tests completed, 6 failed` 같은 줄과 `BUILD FAILED`가 나온다. 겁먹지 않아도 된다. 빨간 테스트가 있으면 늘 이렇게 나온다. 다 초록이면 그 줄 없이 `BUILD SUCCESSFUL`만 나온다.

테스트 일곱 개에 번호를 붙여 부른다. 콘솔에는 메서드 이름만 나오니, 이름 앞부분으로 번호를 찾는다.

| 번호 | 메서드 이름 앞부분           | 지키는 것                             |
| ---- | ---------------------------- | ------------------------------------- |
| 1    | `덮어쓰지_않으면_…`          | 덮어쓰지 않으면 세션 값 그대로        |
| 2    | `runAs_안에서는_…`           | `runAs` 안에서는 덮어쓴 값            |
| 3    | `runAs가_끝나면_…`           | 끝나면 돌아온다, 안에서 예외가 나도   |
| 4    | `runAs를_겹쳐_…`             | 겹쳐 불러도 한 겹씩 돌아온다          |
| 5    | `같은_세션의_다른_요청은_…`  | 옆 탭(다른 스레드)은 원래 값          |
| 6    | `같은_스레드가_받는_…`       | 같은 스레드의 다음 요청에 남지 않는다 |
| 7    | `요청이_없는_스레드에서도_…` | 요청 없는 스레드(배치)에서도          |

콘솔에 찍히는 순서가 실행 순서다. 파일 순서와 다르다. 이 맥에서는 늘 5 → 3 → 1 → 2 → 4 → 6 → 7 순서로 돌았다.

처음 돌리면 **초록 1 · 빨강 6**이다. 초록인 하나(1번 `덮어쓰지_않으면_세션_값_그대로`)는 **고치기 전의 동작을 고정하는 테스트**다. "덮어쓰지 않으면 예전과 똑같다"가 테스트로 묶여 있으니, 부르는 곳이 수백 군데여도 바뀐 게 없다고 말할 수 있다. 끝까지 초록이어야 한다.

아래 다섯 걸음을 차례로 간다. 걸음마다 테스트를 돌려 **초록 · 빨강 개수가 표와 같은지** 본다. ② ~ ④는 일부러 덜 된 코드다. 각 걸음에서 빨간 테스트가 다음 걸음이 왜 필요한지 알려 준다. 개수는 이 맥에서 걸음마다 돌린 결과다.

| 걸음 | 한 일                                   | 초록 · 빨강 | 빨간 테스트   |
| ---- | --------------------------------------- | ----------- | ------------- |
| 처음 | 없음                                    | 1 · 6       | 2 ~ 7         |
| ①    | 보관함 필드 + `getUserId`에서 먼저 보기 | 1 · 6       | 2 ~ 7         |
| ②    | `runAs`: 넣고 실행만                    | 3 · 4       | 1 · 3 · 4 · 6 |
| ③    | ② + 끝에서 `remove()`                   | 3 · 4       | 1 · 3 · 4 · 6 |
| ④    | `finally`에서 `remove()`                | 6 · 1       | 4             |
| ⑤    | `finally`에서 이전 값으로               | 7 · 0       | 없음          |

①과 ②는 먼저 직접 써 보고, 코드를 펼쳐 맞춰 본다. ③과 ④는 일부러 덜 된 코드라 펼쳐 둔다.

**① 보관함과 먼저 보기 (TODO 1-1).** 스레드마다 따로인 "덮어쓴 사용자 id" 보관함 필드를 하나 둔다. `getUserId()` 맨 앞에서, 거기 값이 있으면 그 값을 돌려준다. 없으면 원래처럼 세션에서 꺼낸다.

결과는 처음과 같다(1 · 6). `runAs`가 아직 예외를 던지니 정상이다.

<details>
<summary>①의 코드 — 먼저 직접 써 보고 펼친다</summary>

```java
private static final ThreadLocal<Long> OVERRIDE = new ThreadLocal<>();

public static Long getUserId() {
    Long override = OVERRIDE.get();
    if (override != null) return override;
    return (Long) session().getAttribute(USER_ID);
}
```

</details>

**② 가장 단순한 `runAs` (TODO 1-2).** 보관함에 넣고, `work`를 실행해 돌려준다. 아직 지우지 않는다.

<details>
<summary>②의 코드 — 먼저 직접 써 보고 펼친다</summary>

```java
OVERRIDE.set(userId);
return work.get();
```

</details>

2 · 5 · 7이 초록이 된다. 그런데 **1번이 빨개진다.** 손댄 적 없는 테스트다.

```text
Step1_SessionOverrideTest > 덮어쓰지_않으면_세션_값_그대로() FAILED
    org.opentest4j.AssertionFailedError:
    expected: 1L
     but was: 999L
```

<details>
<summary>왜 1번이 깨질까</summary>

1번은 파일에서는 처음이지만, 실제로는 세 번째로 돈다(5 → 3 → 1 …). 먼저 돈 5번이 `runAs(999L, …)`를 부르고 지우지 않았다. JUnit은 한 클래스의 테스트를 같은 스레드에서 차례로 돌리니, 그 스레드에 남은 `999`를 1번이 받는다. 2절에서 본 **스레드 돌려 쓰기**와 같은 일이다. 실제 서버라면 이 스레드가 받는 다음 사용자의 저장이 `999` 이름으로 들어간다. 6번이 바로 이걸 잡는 테스트다.

</details>

**③ 끝나면 지운다.** `work`를 실행한 뒤 `remove()`를 부른다.

```java
OVERRIDE.set(userId);
T result = work.get();
OVERRIDE.remove();
return result;
```

**개수는 ②와 같다(3 · 4).** 그런데 실패 메시지가 바뀐다. 돌리기 전에 찍어 본다. ②에서 3번 메시지의 대괄호 라벨은 `[정상으로 끝난 뒤]`, 4번의 결과는 `"999 → 500 → 500"`이었다. ③에서는 각각 어떻게 바뀔까?

<details>
<summary>결과와 왜</summary>

```text
runAs가_끝나면_…() FAILED
    [예외로 끝난 뒤] expected: 1L  but was: 999L
runAs를_겹쳐_…() FAILED
    expected: "999 → 500 → 999"  but was: "999 → 500 → 1"
```

(콘솔은 여러 줄로 찍힌다. 여기서는 한 줄로 줄였다.)

- **3번**: 정상으로 끝나면 이제 지우니 `[정상으로 끝난 뒤]`는 통과한다. 남은 건 `[예외로 끝난 뒤]`다. `work`가 예외를 던지면 `remove()` 줄까지 가지 못하고 빠져나가서 `999`가 남는다. 뒤 테스트들(1 · 6번)도 그걸 받는다. 예외가 나도 꼭 실행되는 자리가 필요하다.
- **4번**: 안쪽 `runAs(500)`이 끝나며 `remove()`로 보관함을 비웠다. 바깥의 `999`까지 지워져서 세션의 `1`이 보인다. 이건 ④에서도 남는 문제다.

</details>

**④ `finally`에서 지운다.**

```java
OVERRIDE.set(userId);
try {
    return work.get();
} finally {
    OVERRIDE.remove();
}
```

6 · 1이 된다. 남은 빨강은 ③에서 본 4번 그대로다.

```text
Step1_SessionOverrideTest > runAs를_겹쳐_불러도_한_겹씩_돌아온다() FAILED
    org.opentest4j.AssertionFailedError:
    expected: "999 → 500 → 999"
     but was: "999 → 500 → 1"
```

`runAs(999)` 안에서 `runAs(500)`을 부른 테스트다. 안쪽이 끝나면 바깥의 `999`로 돌아와야 하는데, 안쪽의 `finally`가 `remove()`로 보관함을 **통째로** 비워서 세션의 `1`이 나왔다. 안쪽 `runAs`는 시작할 때 보관함에 무엇이 있었는지 기억해 두었다가, 끝날 때 그 값으로 돌려놓아야 한다.

**⑤ 이전 값으로 되돌린다.** `runAs`를 시작할 때 지금 보관함의 값을 기억해 둔다. `finally`에서 그 값으로 돌려놓는다. 기억해 둔 값이 없었으면(`null`) `remove()`로 비운다.

7 · 0이 되면 1단계는 끝이다. 코드는 직접 짜 본다. 정 막히면 아래 "답지와 비교하기"의 정답지를 연다.

### 2단계 — `saveAll` 한 줄

```bash
./gradlew practiceTest --tests '*session.Step2*'
```

처음에는 **초록 1 · 빨강 2**다. 초록인 하나(`옛_방식은_같은_세션의_다른_요청에게_바꾼_값이_보인다`)는 5절의 위험을 보여 주는 테스트다. 옛 방식으로 저장하는 사이에 옆 탭이 `999`를 보고, 세션에는 두 번 쓴다. 이 테스트는 옛 방식의 동작을 그대로 적어 둔 것이라 처음부터 초록이다.

할 일은 TODO 2 하나다. `saveBoth()`를 `asUser` 이름으로 실행하되, 세션에는 한 번도 쓰지 않는다. 1단계에서 만든 것을 쓰면 한 줄이다. 맨 위 "끝나면 이렇게 된다"의 마지막 줄이 그것이다.

3 · 0이 되면 끝이다.

### 틀리기 쉬운 답 둘 더

걸음 ② ~ ④ 말고도 자주 나오는 모양이다. 1 · 2단계 테스트를 다 돌렸을 때다(`--tests '*session.*'`).

**보관함을 `ThreadLocal` 대신 static 필드 하나로.**

```java
private static Long override;          // 모든 스레드가 같은 칸을 본다
```

1단계 5번, 2단계 `saveAll은_같은_결과를…`이 깨진다. 옆 탭이 다른 스레드인데도 같은 칸의 `999`를 본다. 5절의 문제를 세션에서 static 필드로 옮겨 놓은 것이다.

**세션을 먼저 읽고, 덮어쓴 값은 나중에.**

```java
Long fromSession = (Long) session().getAttribute(USER_ID);
Long override = OVERRIDE.get();
if (override != null) return override;
return fromSession;
```

7번이 깨진다. 요청이 없는 스레드(배치)에서는 `session()`이 예외를 던진다(7절의 `No thread-bound request found`). 덮어쓴 값이 있으면 세션은 아예 보지 말아야 한다.

<details>
<summary>테스트가 못 잡는 것 둘</summary>

- **`InheritableThreadLocal`을 써도 안 깨진다.** 이 클래스는 스레드를 **새로 만들 때** 부모의 값을 물려준다. Tomcat 풀 스레드는 미리 떠 있으니 옆 탭으로는 새지 않는다. 위험은 다른 데 있다. `runAs` 안에서 처음 만들어진 스레드(예: 처음 쓰는 스레드 풀의 워커)가 `999`를 물려받고, 그 스레드가 풀에 남아 계속 일한다. 그냥 `ThreadLocal`을 쓴다.
- **`finally`에서 `remove()` 대신 `set(null)`을 해도 통과한다.** 값은 같고, 스레드에 빈 칸이 하나 남느냐의 차이다. 정답지는 `remove()`를 쓴다.

</details>

### 답지와 비교하기

정답지는 `src/main/java/com/example/demo/notes/basics/session/SessionOverrideAnswer.java`다. 1 · 2단계가 다 초록이 된 뒤에 연다. 10분 넘게 막혔을 때도 연다.

정답지는 한 파일 안에 `SessionUtility` 클래스를 넣어 두었고, 그 밑에 `saveAll`이 있다. 세션에서 꺼내는 부분은 연습 파일과 같아서 줄였다. 볼 곳은 네 군데다. 내 코드와 나란히 놓고 아래 질문에 "예"인지 본다.

| 볼 곳           | 질문                                                                               |
| --------------- | ---------------------------------------------------------------------------------- |
| `OVERRIDE` 필드 | `ThreadLocal`인가? static 필드 하나가 아니라                                       |
| `getUserId()`   | 덮어쓴 값을 세션보다 **먼저** 보나? 있으면 세션은 아예 안 보나?                    |
| `runAs(…)`      | 시작할 때 이전 값을 기억하고, `finally`에서 그 값으로(없으면 `remove()`) 되돌리나? |
| `saveAll(…)`    | 세션을 한 번도 만지지 않고 `runAs` 하나로 끝나나?                                  |

넷 다 "예"이면 모양이 달라도 괜찮다. 테스트가 같은 것을 지키고 있다.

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
- [ ] `runAs`의 `finally`가 왜 `remove()`가 아니라 "이전 값으로 되돌리기"여야 하는지 4번 테스트로 설명할 수 있다
- [ ] 코드 리뷰에서 "세션 값을 잠깐 바꿨다 `finally`로 되돌리는" 코드를 보면 무엇이 위험한지 짚을 수 있다

### 기억할 숫자 셋

| 숫자          | 무엇                                                                                                   |
| ------------- | ------------------------------------------------------------------------------------------------------ |
| 1             | 서블릿 객체 수. 요청이 몇 개든 하나를 모든 스레드가 같이 쓴다                                          |
| 30분          | 세션 기본 만료 시간 (Tomcat · Spring Boot 기본값)                                                      |
| 102 → 90 안팎 | 같은 세션에 100개를 동시에 더했을 때. 매번 다르고, 가끔 102도 나온다(이 맥 12번 중 1번). 잠그면 늘 102 |

### 지금은 건너뛰어도 되는 것

| 주제                                                                           | 이런 일이 생기면 펼친다                                                                                               | 어디서                                                                           |
| ------------------------------------------------------------------------------ | --------------------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------- |
| Filter와 Interceptor의 차이                                                    | 공통 처리를 어디에 둘지 고를 때                                                                                       | [Spring 기초 5절](../spring-fundamentals/concept.md#filter와-interceptor의-차이) |
| 서블릿 비동기 · WebFlux                                                        | 요청 하나가 스레드 하나를 오래 붙잡아 스레드가 모자랄 때                                                              | [스레드 모델](../thread-model/concept.md)                                        |
| 가상 스레드와 `ThreadLocal`                                                    | 가상 스레드를 켰는데 MDC · 요청 정보가 이상할 때                                                                      | [관측 비용 노트](../observability/concept.md)                                    |
| `ScopedValue`                                                                  | "범위 안에서만 바꾸는 값"을 `ThreadLocal` 없이 쓰고 싶을 때. Java 21에서는 미리보기 기능이고, Java 25에서 정식이 됐다 | [JEP 506](https://openjdk.org/jeps/506)                                          |
| Spring Session (Redis)                                                         | 서버를 여러 대로 늘리는데 세션을 써야 할 때                                                                           | Spring Session 문서                                                              |
| `synchronizeOnSession`                                                         | 같은 세션의 요청을 한 줄로 세워야 할 때 (Spring MVC 설정)                                                             | `RequestMappingHandlerAdapter`                                                   |
| Spring Security — 보안 필터 체인 · CSRF · `SecurityContextHolder`(ThreadLocal) | 의존성을 넣었더니 401 · 403이 나올 때, 다른 스레드에서 사용자가 비어 있을 때                                          | [Spring Security 필터 체인 노트](../security-chain/concept.md)                   |
| 세션 고정 공격 · 쿠키 속성(`Secure` · `SameSite`)                              | 로그인 · 보안 설정을 만질 때                                                                                          | Spring Security 문서                                                             |
| `web.xml` · WAR 배포                                                           | 내장 Tomcat이 아닌 외부 Tomcat에 올리는 옛 프로젝트를 만날 때                                                         | Tomcat 문서                                                                      |

다음: [Spring 기초 5절](../spring-fundamentals/concept.md#5-요청-처리-흐름--dispatcherservlet)에서 `DispatcherServlet` 뒤의 길(핸들러 매핑 → 컨트롤러 → JSON 변환)을 이어서 본다. 요청 하나가 실패할 때 예외가 어떻게 올라오는지는 [기초 08 · 예외](08-exceptions.md)에서 본다.

[기초 목차](README.md)
