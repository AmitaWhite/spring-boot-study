# Spring Security 필터 체인 — 요청 하나가 컨트롤러에 닿기까지

> **실무 노트** — [Spring 기초 5절 "요청 처리 흐름"](../spring-fundamentals/concept.md#5-요청-처리-흐름--dispatcherservlet)과 [기초 07의 1 · 3절](../basics/07-web.md#3-요청이-서블릿에-닿기까지)(필터 · 요청이 서블릿에 닿기까지)을 실무 코드에 적용한다. 그 두 절을 먼저 읽는다.

의존성 한 줄을 넣었더니 모든 API가 401이다. 브라우저로 같은 주소를 열면 `/login`으로 간다. 같은 주소인데 왜 답이 다를까?
로그인한 사용자가 보낸 POST만 401이다. 비밀번호가 틀린 걸까?
내가 만든 필터가 한 요청에 두 번 돈다. 왜일까?
비동기로 돌린 코드에서 "지금 사용자"가 비어 있다. 설정 하나를 켰더니 이번엔 남의 이름이 나온다.
HTTP Basic(요청마다 아이디 · 비밀번호를 헤더에 실어 보내는 방식, [RFC 7617 2절](https://www.rfc-editor.org/rfc/rfc7617#section-2))으로 보호한 API가 초당 90건 언저리에서 막힌다. CPU는 어디에 쓰이고 있나?

다섯 장면 모두 Spring Security가 **서블릿 필터 하나**이고, 그 안에서 **필터 목록을 차례로** 돈다는 사실에서 나온다. 이 노트는 작은 실험 앱 하나를 시나리오별로 띄워 요청을 보내고, 응답 코드 · 헤더 · 보안 로그(TRACE)로 그 길을 따라간다.

예제는 끝까지 실험 앱 하나(`SecApp`)다. 컨트롤러는 지금 사용자 이름만 돌려주는 작은 주소들이다. `GET /hello`는 `hello 이름`, `GET /admin`은 `admin page for 이름`, `GET /public`은 `public (이름)`, `POST /orders`는 `order saved by 이름`을 돌려준다. 그 밖의 주소(`/admin/users` · `/cached` · `/csrf` · `/me/async`)는 처음 쓰는 절에서 밝힌다. 절마다 바뀌는 것은 **보안 설정**뿐이다. 각 절 첫 명령의 `-Pscenario`가 설정을 고르고(설정 클래스는 실험 코드 `Chains.java`에 시나리오 이름 = 프로필 이름으로 있다), 그 절이 쓰는 설정과 사용자는 그 자리에서 밝힌다. 요청은 실험 코드 `SecLab.java`가 Java HttpClient로 보내고 결과를 찍는다.

절차는 [runbook.md](runbook.md), 그림은 [visual.html](visual.html).

> 초안을 수준이 다른 검토자 셋(초보 독자 · 사실과 실험 · 실무)이 따로 읽었다. 검토에서 2-3(진입점과 `Accept`), 4-3(Basic도 CSRF 대상), 7절(천장은 물리 코어 4개의 bcrypt)이 고쳐졌고, 3-2(`/admin` 하나만 막으면) · 7-2(로그인할 때 한 번)와 직접 해 보기 둘(4-1 · 5절)이 생겼다. 받은 지적과 받지 않은 지적은 [review.md](review.md)에 있다.

> **먼저 읽으면 좋은 것**
>
> - [기초 07. 웹](../basics/07-web.md) **(가장 중요)** — 1절의 `Filter`, 3절 "요청이 서블릿에 닿기까지", 4절 세션 쿠키, 7절 `RequestContextHolder`(ThreadLocal). 이 노트는 그 위에 보안 필터를 얹는다
> - [Spring 기초](../spring-fundamentals/concept.md) — 빈 · `@Configuration` · 프로필
> - HTTP 상태 코드 401 · 403 · 302가 무엇인지 들어 본 정도면 충분하다

환경: JDK 21, Spring Boot 3.5.15, Spring Security 6.5.11(이 실험 때문에 새로 받았다, 실험 소스 세트 `src/sec`에만 넣었다), macOS · Intel i5-8259U(물리 코어 4개, 하이퍼스레딩으로 논리 8개 — [Intel 사양](https://www.intel.com/content/www/us/en/products/sku/135935/intel-core-i58259u-processor-6m-cache-up-to-3-80-ghz/specifications.html)). 실험 서버는 `127.0.0.1:8096`. 설정 문법은 Security 6.5 기준이다(검색하면 나오는 옛 문법은 [10절 핵심 정리](#10-핵심-정리)의 "지금은 건너뛰어도 되는 것" 표). 응답 코드 · 필터 순서는 시나리오마다 두 번 돌려 같았다(토큰 · 시각 · 세션 값만 다르다). 시간은 [7절 비밀번호 해시](#7-비밀번호-해시는-일부러-느리다)에 반복 횟수와 함께 적었다.

## 목차

1. [보안은 서블릿 필터 하나다](#1-보안은-서블릿-필터-하나다)
2. [의존성만 넣으면](#2-의존성만-넣으면)
3. [401과 403 — 누구냐, 들어가도 되냐](#3-401과-403--누구냐-들어가도-되냐)
4. [로그인했는데 POST가 401 — CSRF](#4-로그인했는데-post가-401--csrf)
5. [내 필터 — 몇 번, 어디서 도나](#5-내-필터--몇-번-어디서-도나)
6. ["지금 사용자"는 스레드에 산다](#6-지금-사용자는-스레드에-산다)
7. [비밀번호 해시는 일부러 느리다](#7-비밀번호-해시는-일부러-느리다)
8. [401 · 403이 나오면 — 보는 순서](#8-401--403이-나오면--보는-순서)
9. [체크리스트](#9-체크리스트)
10. [핵심 정리](#10-핵심-정리)

---

## 1. 보안은 서블릿 필터 하나다

[기초 07의 3절 "요청이 서블릿에 닿기까지"](../basics/07-web.md#3-요청이-서블릿에-닿기까지)에서 요청은 Tomcat → 필터들 → `DispatcherServlet` → 컨트롤러 순으로 지나갔다. Spring Security는 이 "필터들" 자리에 **필터 하나**를 끼운다. 그 필터가 안에 필터 목록을 들고 있다([Spring Security 6.5 레퍼런스 "Architecture"](https://docs.spring.io/spring-security/reference/6.5/servlet/architecture.html#servlet-delegatingfilterproxy)).

```text
Tomcat
 └ 서블릿 필터들 (Boot가 등록한 것들)
    ├ ...
    ├ springSecurityFilterChain   ← DelegatingFilterProxy
    │    └ FilterChainProxy        ← 요청 주소에 맞는 체인을 고른다
    │         └ SecurityFilterChain = [필터1, 필터2, … 필터N]
    ├ (내가 @Bean으로 만든 필터 — 5절)
    └ DispatcherServlet → 컨트롤러
```

| 이름                    | 하는 일                                                       |
| ----------------------- | ------------------------------------------------------------- |
| `DelegatingFilterProxy` | 서블릿 컨테이너에 등록된 진짜 필터. 일은 Spring 빈에게 넘긴다 |
| `FilterChainProxy`      | 그 빈. 체인이 여럿이면 요청 주소로 하나를 고른다              |
| `SecurityFilterChain`   | 필터 목록. 내가 `HttpSecurity`로 만드는 것이 이것이다         |

먼저 두 낱말. **인증**은 "누구인가"를 알아내는 일, **인가**는 "그 사람이 여기 들어가도 되나"를 정하는 일이다.

목록 안의 필터는 각자 하나씩만 한다. "인증 정보를 꺼낸다", "CSRF 토큰을 본다"(CSRF는 다른 사이트가 내 로그인 쿠키를 빌려 몰래 보내는 요청이다. [4절](#4-로그인했는데-post가-401--csrf)), "권한을 본다", "거절을 401이나 403으로 바꾼다". 어느 필터가 **몇 번째**에 있는지가 2 ~ 5절(의존성만 넣으면 · 401과 403 · CSRF · 내 필터)의 답을 정한다.

## 2. 의존성만 넣으면

```bash
# 루트 build.gradle · secLab → SecLab.java · chain()
./gradlew -q secLab -Pscenario=chain
```

보안 설정 클래스는 하나도 없다. `spring-boot-starter-security`만 넣고 띄웠다.

**실험 준비.** `chain`은 앱을 두 번 띄운다. 처음에는 사용자 설정 없이 띄워 2-1의 로그를 본다. 다음에는 `spring.security.user.name=user` · `password=pw`를 넣고 띄워, 필터 목록(2-2)을 찍은 뒤 요청을 차례로 보낸다. 로그인 없이 `GET /hello`, 같은 요청에 `Accept: text/html`, 로그인 없이 `GET /public`, `user:pw`로 `GET /hello` · `GET /cached`(컨트롤러가 `Cache-Control`을 직접 정하는 실험용 주소, 2-4), 마지막으로 `Accept`만 바꾼 `GET /hello` 여덟 번(2-3)이다. Java HttpClient는 302를 따라가지 않게 두었고(기본값), `Accept`는 코드가 붙일 때만 들어간다.

**출력 읽는 법.** `GET /hello (로그인 없이) → 401`처럼 한 줄이 요청 하나다. 괄호 안은 붙인 인증 정보이고(`user:pw`는 `Authorization: Basic` 헤더에 아이디 `user` · 비밀번호 `pw`), 화살표 뒤가 응답 코드다. 그 아래 들여 쓴 줄은 정해 둔 응답 헤더 아홉 개(`location` · `www-authenticate` · `set-cookie`와 2-4의 보안 헤더 여섯) 중 응답에 있는 것, `본문:`은 응답 본문의 앞 100자다. `JSESSIONID` 값은 `…`로 가렸다. 노트에는 그 자리에서 보는 줄만 옮겼다. 헤더까지 다 실린 출력은 runbook "① chain — 의존성만 넣으면"에 있다.

### 2-1. 로그에 비밀번호가 찍힌다

```text
Using generated security password: 35a43e0e-d2e2-4475-88e4-…

This generated password is for development use only. …
```

Spring Boot는 보안 설정이 없으면 사용자 `user` 하나를 만들고 비밀번호를 띄울 때마다 새로 지어 로그에 찍는다([Spring Boot 3.5 레퍼런스 "Spring Security"](https://docs.spring.io/spring-boot/3.5/reference/web/spring-security.html)). 이 비밀번호로 로그인하라는 뜻이 아니다. "설정이 아직 없다"는 경고다. 아래 실험은 `spring.security.user.name=user` · `password=pw`로 고정했다. 운영 로그에 이 줄이 보이면 보안 설정이 빠진 채로 떴다는 신호다.

### 2-2. 필터 16개

`FilterChainProxy` 빈을 꺼내 체인의 필터를 순서대로 찍었다.

```text
보안 필터 체인 — 필터 16개
   1 DisableEncodeUrlFilter
   2 WebAsyncManagerIntegrationFilter
   3 SecurityContextHolderFilter
   4 HeaderWriterFilter
   5 CsrfFilter
   6 LogoutFilter
   7 UsernamePasswordAuthenticationFilter
   8 DefaultResourcesFilter
   9 DefaultLoginPageGeneratingFilter
  10 DefaultLogoutPageGeneratingFilter
  11 BasicAuthenticationFilter
  12 RequestCacheAwareFilter
  13 SecurityContextHolderAwareRequestFilter
  14 AnonymousAuthenticationFilter
  15 ExceptionTranslationFilter
  16 AuthorizationFilter
```

다 외울 필요는 없다. 이 노트에서 쓰는 것은 여섯이다.

| 순서 | 필터                                   | 하는 일                                                                    |
| ---- | -------------------------------------- | -------------------------------------------------------------------------- |
| 3    | `SecurityContextHolderFilter`          | "지금 사용자"를 담을 칸(ThreadLocal)을 준비하고, 요청이 끝나면 비운다(6절) |
| 5    | `CsrfFilter`                           | POST 같은 바꾸는 요청에 CSRF 토큰이 맞는지 본다(4절)                       |
| 7    | `UsernamePasswordAuthenticationFilter` | 로그인 폼(`POST /login`)을 처리한다                                        |
| 11   | `BasicAuthenticationFilter`            | `Authorization: Basic …` 헤더로 인증한다(7절)                              |
| 15   | `ExceptionTranslationFilter`           | 뒤에서 난 "거절"을 응답으로 바꾼다. 401 · 302는 진입점(entry point)이, 403은 거절 처리기가 만든다(2-3, 3절)                    |
| 16   | `AuthorizationFilter`                  | 마지막 관문. 이 사용자가 이 주소에 들어가도 되나 본다                      |

**인증은 앞에서, 판정은 맨 끝에서** 한다. 앞쪽 필터들은 "누구인지"를 알아내 칸에 넣기만 하고, 들여보낼지는 마지막 `AuthorizationFilter`가 정한다([레퍼런스 "AuthorizationFilter Is Last By Default"](https://docs.spring.io/spring-security/reference/6.5/servlet/authorization/authorize-http-requests.html#_authorizationfilter_is_last_by_default)).

### 2-3. 같은 주소, 다른 답

> **예측.** 로그인 없이 `GET /hello`를 두 번 보낸다. 한 번은 그냥, 한 번은 브라우저처럼 `Accept: text/html` 헤더를 붙여서. 응답 코드가 같을까?

<details>
<summary>답 펼치기</summary>

```text
GET /hello (로그인 없이) → 401
  www-authenticate: Basic realm="Realm"

GET /hello (로그인 없이, 브라우저처럼 Accept: text/html) → 302
  location: http://127.0.0.1:8096/login

GET /public (로그인 없이) → 401

GET /hello (user:pw) → 200
  본문: hello user
```

같은 거절인데 응답이 다르다. 거절을 받은 `ExceptionTranslationFilter`는 **진입점(entry point)** 을 부를 뿐이고([레퍼런스 "Handling Security Exceptions"](https://docs.spring.io/spring-security/reference/6.5/servlet/architecture.html#servlet-exceptiontranslationfilter)), 기본 설정은 폼 로그인과 HTTP Basic의 진입점을 둘 다 등록해 둔다. 진입점이 `Accept` 헤더를 보고 고른다. 같은 요청에서 `Accept`만 바꿔 봤다.

```text
로그인 없이 GET /hello — Accept 헤더만 바꿔서
  Accept (없음)                → 401
  Accept */*                   → 401
  Accept application/json      → 401
  Accept text/html             → 302 /login
  Accept text/plain            → 302 /login
  Accept application/pdf       → 302 /login
  Accept text/html,*/*;q=0.8   → 302 /login
  X-Requested-With: XMLHttpRequest → 401 (www-authenticate 없음)
```

`Accept`가 없거나 `*/*`(curl · Java HttpClient), JSON, ajax 표시(`X-Requested-With`)면 Basic 401이고, HTML · 텍스트를 원하면 로그인 페이지(302)다. 어느 쪽에도 딱 맞지 않으면(`application/pdf`) 기본값인 302다. 그래서 "브라우저는 302, API 도구는 401"로 기억하면 대체로 맞다.

`/public`처럼 "누구나"여야 할 주소도 401이다. 기본값은 **모든 주소에 로그인**이다. 열 주소는 직접 열어야 한다(3절 [401과 403](#3-401과-403--누구냐-들어가도-되냐)에서 `/public`을 `permitAll()`로 연다).

</details>

### 2-4. 아무것도 안 했는데 붙은 헤더

200이든 401이든 응답마다 보안 헤더가 여섯 붙었다(HTTPS가 아니어서 HSTS는 빠졌다, [Spring Security 6.5 "Default Security Headers"](https://docs.spring.io/spring-security/reference/6.5/features/exploits/headers.html#headers-default)).

```text
x-frame-options: DENY
x-content-type-options: nosniff
x-xss-protection: 0
cache-control: no-cache, no-store, max-age=0, must-revalidate
pragma: no-cache
expires: 0
```

4번째 `HeaderWriterFilter`가 붙인다. `x-frame-options` · `x-content-type-options`는 다른 사이트가 이 페이지를 `<iframe>`에 넣거나, 브라우저가 파일 종류를 추측하지 못하게 한다. 실무에서 자주 걸리는 것은 아래 셋(`cache-control` · `pragma` · `expires`)이다. **모든 응답에 "캐시하지 마라"** 가 붙으므로, 보안을 넣은 뒤 "공개 API 응답이 브라우저 · CDN에 캐시되지 않는다"는 일이 생긴다. 컨트롤러가 `Cache-Control`을 직접 정하면 보안 쪽은 셋 다 붙이지 않는다([같은 문서 "Cache Control"](https://docs.spring.io/spring-security/reference/6.5/features/exploits/headers.html#headers-cache-control)).

```text
GET /cached (user:pw) — 컨트롤러가 Cache-Control: max-age=60 → 200
  x-frame-options: DENY
  x-content-type-options: nosniff
  x-xss-protection: 0
  cache-control: max-age=60
```

## 3. 401과 403 — 누구냐, 들어가도 되냐

```bash
# 루트 build.gradle · secLab → SecLab.java · deny()
./gradlew -q secLab -Pscenario=deny
```

이번에는 흔한 API 설정을 직접 썼다. `/public`은 누구나, `/admin`은 ADMIN만, 나머지는 로그인한 사람.

```java
// Chains.java · Api.api() · 일부 (sec.stateless 분기 뺌)
http.authorizeHttpRequests(a -> a
        .requestMatchers("/public").permitAll()
        .requestMatchers("/admin").hasRole("ADMIN")
        .anyRequest().authenticated())
    .httpBasic(Customizer.withDefaults())
    .csrf(c -> c.disable());   // CSRF는 4절에서 따로 본다
```

사용자는 둘이다. `user`(ROLE_USER), `admin`(ROLE_USER · ROLE_ADMIN), 비밀번호는 둘 다 `pw`. `hasRole("ADMIN")`은 권한 이름 `ROLE_ADMIN`을 찾는다(`ROLE_`을 앞에 붙여 비교한다, [레퍼런스 "Authorizing Requests"](https://docs.spring.io/spring-security/reference/6.5/servlet/authorization/authorize-http-requests.html#authorize-requests)).

**실험 준비.** `deny`는 위 설정(`Chains.java`의 `Api`)과 사용자 둘로 앱을 띄우고 요청 아홉 개를 차례로 보낸다. `/admin`을 로그인 없이 · `user`로 · `admin`으로 · `user`에 틀린 비밀번호로, `/public`을 로그인 없이, `/admin/users`(`/admin` 아래 주소를 하나 더 둔 실험용 주소)를 `user`로(3-2), `/public`을 틀린 비밀번호로, 주소에 `//` · `;`가 든 `/hello` 둘(4-1 끝에서 본다)이다. 그다음 세션을 쓰지 않게(`sec.stateless=on`) 다시 띄워 `/admin`을 로그인 없이 한 번 보낸다. 출력 모양은 2절과 같다. `admin`으로 보낸 `/admin`이 200이면 설정이 제대로 걸린 것이다.

401과 403은 이렇게 갈린다. 401은 "누구인지 모른다(인증 실패)", 403은 "누구인지는 아는데 여기는 안 된다(인가 실패)"([RFC 9110 15.5.2](https://www.rfc-editor.org/rfc/rfc9110.html#status.401) · [15.5.4절](https://www.rfc-editor.org/rfc/rfc9110.html#status.403)).

> **예측.** `user`가 비밀번호를 **틀리게** 보내 `/admin`을 부르면 401일까, 403일까?

<details>
<summary>답 펼치기</summary>

```text
GET /admin (로그인 없이) → 401
GET /admin (user — ROLE_USER) → 403
GET /admin (admin — ROLE_ADMIN) → 200
GET /admin (user, 비밀번호 틀림) → 401
GET /public (로그인 없이) → 200
  본문: public (anonymousUser)
```

비밀번호가 틀리면 **누구인지 모르는** 것이다. 그래서 401이다. 403은 "누구인지는 알지만 이 주소는 안 된다"일 때만 나온다.

비밀번호가 틀린 요청은 맨 끝 판정까지 가지도 않는다. Basic 인증 필터가 인증에 실패하는 즉시 401을 돌려보낸다. 그래서 누구나 들어오는 `/public`도 틀린 비밀번호를 붙이면 401이다.

```text
GET /public (user, 비밀번호 틀림) → 401
```

"인증은 앞에서, 판정은 끝에서"의 결과다. 만료된 토큰을 붙인 채 공개 API를 부르는 프런트엔드가 이걸 만난다.

</details>

| 응답 | 뜻                             | 다시 보내면                    |
| ---- | ------------------------------ | ------------------------------ |
| 401  | 인증 실패 — 누구인지 모른다    | 제대로 된 인증 정보로 다시     |
| 403  | 인가 실패 — 아는데 권한이 없다 | 같은 사람으로는 몇 번 해도 403 |

`/public`의 본문에 `anonymousUser`가 찍혔다. 로그인하지 않은 요청에도 14번째 `AnonymousAuthenticationFilter`가 **익명 사용자**를 칸에 넣는다. 그래서 "사용자가 없다(null)"가 아니라 "익명이다"로 판정한다. 403과 401을 가르는 것도 이것이다. 거절당한 사람이 익명이면 "로그인부터 하라"(401), 익명이 아니면 "권한이 없다"(403)([레퍼런스 "Anonymous Authentication"](https://docs.spring.io/spring-security/reference/6.5/servlet/authentication/anonymous.html#anonymous-auth-trust-resolver)).

401 응답에는 `set-cookie: JSESSIONID`가 붙어 있다(runbook "② deny — 401과 403"의 출력). 로그인 뒤 원래 주소로 돌려보내려고, 거절된 요청을 세션에 저장(`RequestCache`)하느라 세션을 만든 것이다([레퍼런스 "Saving Requests Between Authentication"](https://docs.spring.io/spring-security/reference/6.5/servlet/architecture.html#savedrequests)). 브라우저가 없는 API라면 쓸모없는 세션이 거절마다 쌓인다. 세션을 쓰지 않는 API는 `sessionManagement(m -> m.sessionCreationPolicy(STATELESS))`로 끈다([레퍼런스 "Stateless Authentication"](https://docs.spring.io/spring-security/reference/6.5/servlet/authentication/session-management.html#stateless-authentication)).

```text
GET /admin (로그인 없이, 세션 STATELESS) → 401
  www-authenticate: Basic realm="Realm"      ← set-cookie 없음
```

### 3-1. 어느 필터를 지났나 — TRACE 로그

```bash
# 루트 build.gradle · secLab → SecLab.java · trace()
./gradlew -q secLab -Pscenario=trace
```

보안 로그를 TRACE로 켜면(`logging.level.org.springframework.security=TRACE`) 요청마다 지나간 필터가 찍힌다([레퍼런스 "Logging"](https://docs.spring.io/spring-security/reference/6.5/servlet/architecture.html#servlet-logging)). `user`로 `/admin`을 불렀다(줄이고 고쳐 적었다).

**실험 준비.** `trace`는 3절 `deny` 설정 그대로 보안 로그만 TRACE로 켜고, `user`로 `GET /admin` 하나를 보낸다. 실험 앱은 로그를 메시지만 찍게 해 두어(`logging.pattern.console=%m%n`) 시각 · 스레드 이름이 없다.

**TRACE 줄 읽는 법.** `Securing GET /admin`은 요청이 보안 체인에 들어온 줄이다. `Invoking 이름 (6/11)`은 이 체인의 필터 11개 중 6번째를 부른 줄이다. `Set SecurityContextHolder to …`는 인증 결과를 "지금 사용자" 칸에 넣은 줄, `Sending … to …`는 마지막 판정에서 거절해 어디로 넘겼는지, `Secured GET /error`는 체인을 끝까지 통과한 줄이다. 줄이기 전의 출력은 runbook "② deny — 401과 403"의 "TRACE 로그 (3-1)"에 있다.

```text
Securing GET /admin
Invoking DisableEncodeUrlFilter (1/11)
Invoking WebAsyncManagerIntegrationFilter (2/11)
Invoking SecurityContextHolderFilter (3/11)
Invoking HeaderWriterFilter (4/11)
Invoking LogoutFilter (5/11)
Invoking BasicAuthenticationFilter (6/11)
Set SecurityContextHolder to UsernamePassword… [Username=user, …]
Invoking RequestCacheAwareFilter (7/11)
Invoking SecurityContextHolderAwareRequestFilter (8/11)
Invoking AnonymousAuthenticationFilter (9/11)
Invoking ExceptionTranslationFilter (10/11)
Invoking AuthorizationFilter (11/11)
Sending UsernamePassword… [Username=user, …] to access denied handler
 since access is denied
Securing GET /error
...
Did not set SecurityContextHolder since already authenticated …
Secured GET /error
```

- 필터가 16개에서 **11개**로 줄었다. 폼 로그인을 안 켰으니 로그인 페이지 필터들이 빠졌고, 이 설정은 CSRF도 껐다([4절 CSRF](#4-로그인했는데-post가-401--csrf)에서 따로 본다).
- 6번째에서 `user`로 인증하고, 11번째에서 거절했다. 거절당한 사람이 익명이 아니므로 "access denied handler" — 403이다. 익명이면 "authentication entry point"로 보낸다. 이것이 401(브라우저면 302 `/login`)을 만드는 쪽이다.
- 아래 `Securing GET /error`부터는 403 오류 페이지를 그리러 요청이 한 번 더 들어온 바퀴다(**오류 디스패치**, [4-1 403이 401로 바뀌는 길](#4-1-403이-401로-바뀌는-길)에서 자세히). 인증이 이미 끝나 있어(`already authenticated`) `/error`도 통과했다.
- 401 · 403이 이유를 모르게 나오면 **비밀번호보다 이 로그를 먼저 본다.** 비밀번호가 맞는데 POST만 401이 나오는 [4절](#4-로그인했는데-post가-401--csrf)이 그 예다.
- 실제 출력은 130줄쯤이고 절반이 예외 스택이다. 필요한 줄만 거르려면:

```bash
# 루트 build.gradle · secLab → SecLab.java · trace() 출력을 거른다
./gradlew -q secLab -Pscenario=trace | grep -E \
  '^(Securing|Invoking|Set |Did not|Sending|Invalid|Respond|Secured|Failed)'
```

### 3-2. `/admin` 하나만 막으면

> **예측.** 위 설정 그대로다. 나중에 `/admin/users`라는 주소를 더 만들었다. `user`(ROLE_USER)가 부르면?

<details>
<summary>답 펼치기</summary>

```text
GET /admin/users (user — ROLE_USER) → 200
  본문: admin users for user
```

`requestMatchers("/admin")`은 `/admin` **한 주소**만 맞는다. `/admin/users`는 그 줄에 안 맞고, 아래 `anyRequest().authenticated()`에 걸려 로그인만 하면 들어간다.

</details>

- 하위 주소까지 막으려면 `requestMatchers("/admin/**")`다([레퍼런스 "Matching Using Ant"](https://docs.spring.io/spring-security/reference/6.5/servlet/authorization/authorize-http-requests.html#match-by-ant)).
- 규칙은 **위에서부터 처음 맞는 줄**이 이긴다([레퍼런스 "Authorizing an Endpoint"](https://docs.spring.io/spring-security/reference/6.5/servlet/authorization/authorize-http-requests.html#authorizing-endpoints)). 넓은 규칙(`anyRequest()`)은 맨 아래에 둔다.

## 4. 로그인했는데 POST가 401 — CSRF

```bash
# 루트 build.gradle · secLab → SecLab.java · csrf()
./gradlew -q secLab -Pscenario=csrf
```

CSRF(사이트 간 요청 위조)는 **브라우저가 인증 정보를 알아서 붙이는 것**을 노린다([Spring Security 6.5 "CSRF"](https://docs.spring.io/spring-security/reference/6.5/features/exploits/csrf.html#csrf-explained)). 내가 로그인해 둔 사이트로 가는 요청을 다른 사이트의 페이지가 몰래 보내게 하면, 브라우저가 내 세션 쿠키를 붙여 준다. 토큰은 "그 요청을 우리 페이지가 만들었다"는 표시다. 다른 사이트는 토큰을 읽을 수 없다([같은 문서 "Synchronizer Token Pattern"](https://docs.spring.io/spring-security/reference/6.5/features/exploits/csrf.html#csrf-protection-stp)).

그래서 5번째 `CsrfFilter`는 POST처럼 무언가를 바꾸는 요청에 토큰이 없으면 거절한다. 이번 설정은 CSRF 보호를 **기본대로 켜 둔다.** 로그인한 사람만 들어온다.

```java
// Chains.java · Csrf.api() · 일부 (sec.error · sec.csrf 분기 뺌)
http.authorizeHttpRequests(a -> a.anyRequest().authenticated())
    .httpBasic(Customizer.withDefaults());
```

**실험 준비.** 사용자는 3절과 같은 둘이다. `csrf`는 앱을 여러 번 띄운다. 먼저 위 설정 그대로 `user:pw`로 `POST /orders`(토큰 없이)를 보내고, 이어서 4-2의 토큰 · 쿠키 요청 셋을 보낸다. 그다음 오류 페이지를 여는 설정 둘(`sec.error=open` · `sec.error=dispatch`, 4-1)로 `POST /orders`와 `GET /error`를, 폼 로그인 설정(4-1 끝)으로 로그인 · `GET` · `POST`를, 마지막에 CSRF를 끈 설정(`sec.csrf=off`, 4-2 끝)으로 `POST /orders`를 보낸다. `POST /orders`는 본문 없이 보내고, 통과하면 본문 `order saved by 이름`이 온다. 출력 모양은 2절과 같다.

> **예측.** `user:pw`를 붙여 `POST /orders`를 보낸다. CSRF 토큰은 안 붙였다. 응답은 몇일까?

<details>
<summary>답 펼치기</summary>

```text
POST /orders (user:pw, CSRF 켬) → 401
  www-authenticate: Basic realm="Realm"
```

비밀번호는 맞다. 같은 `user:pw`로 GET은 200이 나온다. 그런데 POST가 **401**이다. "비밀번호가 틀렸나?"를 먼저 의심하게 만드는 응답이다.

</details>

### 4-1. 403이 401로 바뀌는 길

TRACE 로그를 켜고 같은 요청을 보냈다.

```bash
# 루트 build.gradle · secLab → SecLab.java · trace() (sec.of=csrf)
./gradlew -q secLab -Pscenario=trace -Pargs=--sec.of=csrf
```

`--sec.of=csrf`는 3-1의 `trace`를 4절 설정으로 띄워 `user:pw`로 `POST /orders`(토큰 없이) 하나를 보낸다. 줄 읽는 법은 3-1과 같다. 이번 체인에는 `CsrfFilter`가 있어 필터가 12개다.

```text
Securing POST /orders
Invoking DisableEncodeUrlFilter (1/12)
...
Invoking CsrfFilter (5/12)
Invalid CSRF token found for http://127.0.0.1:8096/orders
Responding with 403 status code
Securing POST /error
Invoking DisableEncodeUrlFilter (1/12)
...
Invoking CsrfFilter (5/12)
Invoking LogoutFilter (6/12)
Invoking BasicAuthenticationFilter (7/12)
...
Invoking AuthorizationFilter (12/12)
Set SecurityContextHolder to AnonymousAuthenticationToken …
Sending AnonymousAuthenticationToken … to authentication entry point
 since access is denied
```

차례로 읽으면 이렇다.

1. 5번째 `CsrfFilter`가 토큰이 없다며 **403으로 거절**한다. 인증 필터(7번째)는 아직 돌지 않았다.
2. 403을 보여 줄 오류 페이지로 서블릿 컨테이너가 요청을 **한 번 더** 보낸다(`/error`, 오류 디스패치, [Jakarta Servlet 6.0 명세 "Error Handling"](https://jakarta.ee/specifications/servlet/6.0/jakarta-servlet-spec-6.0.html#error-handling)).
3. `/error`도 보안 체인을 지난다([레퍼런스 "All Dispatches Are Authorized"](https://docs.spring.io/spring-security/reference/6.5/servlet/authorization/authorize-http-requests.html#_all_dispatches_are_authorized)). 설정이 "모든 주소에 로그인"이니 `/error`도 로그인이 필요하다.
4. 그런데 이 두 번째 바퀴에서는 Basic 인증 필터가 일하지 않는다. 로그에 `Invoking BasicAuthenticationFilter`가 찍혀도, 필터 안에서 "오류 디스패치면 건너뛴다"를 보고 바로 다음으로 넘긴다(`OncePerRequestFilter`의 기본 — [Spring Framework 6.2 javadoc `shouldNotFilterErrorDispatch()`](https://docs.spring.io/spring-framework/docs/6.2.x/javadoc-api/org/springframework/web/filter/OncePerRequestFilter.html#shouldNotFilterErrorDispatch()), [5절 내 필터](#5-내-필터--몇-번-어디서-도나)에서 다시 본다). `CsrfFilter`가 두 번째 바퀴에서 또 거절하지 않은 것도 같은 이유다. 첫 바퀴에서도 인증 전에 막혔으니 **익명**이다.
5. 익명이 거절당했으니 "로그인부터 하라" — **401**. 처음의 403은 덮였다.

확인: 오류 디스패치는 누구나 통과하게 열고(`sec.error=dispatch`) 같은 요청을 보냈다.

```java
// Chains.java · Csrf.api() · 일부 (sec.error=dispatch일 때)
a.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
```

```text
POST /orders (user:pw, CSRF 켬, 오류 디스패치만 누구나) → 403
  본문: {"timestamp":"…","status":403,"error":"Forbidden",…
```

진짜 이유인 403이 보인다. 3절 401과 403에서 본 `user → /admin` 403이 401로 안 바뀐 것은 그때는 인증이 **먼저** 끝나 있었기 때문이다(인증 결과가 요청 속성에 남아 오류 디스패치에서도 보인다, 3-1 TRACE 로그의 `already authenticated` — [레퍼런스 "RequestAttributeSecurityContextRepository"](https://docs.spring.io/spring-security/reference/6.5/servlet/authentication/persistence.html#requestattributesecuritycontextrepository), Basic 필터의 기본값은 [6.5.11 소스 `BasicAuthenticationFilter` 111줄](https://github.com/spring-projects/spring-security/blob/6.5.11/web/src/main/java/org/springframework/security/web/authentication/www/BasicAuthenticationFilter.java#L111)).

> **직접 해 보기.** 실험 코드 `Chains.java`의 `Csrf` 클래스는 설정 `sec.error=dispatch`일 때 위 줄을 넣는다. TRACE를 다시 보면 마지막 줄이 `Secured POST /error`, 응답이 403으로 바뀐다.
>
> ```bash
> # 루트 build.gradle · secLab → SecLab.java · trace() (sec.of=csrf)
> ./gradlew -q secLab -Pscenario=trace \
>   -Pargs='--sec.of=csrf --sec.error=dispatch'
> ```

`/error` **주소**를 통째로 여는 방법(`requestMatchers("/error").permitAll()`, `sec.error=open`)도 403을 보여 주지만, 그러면 아무나 `/error`를 직접 부를 수 있다. 직접 부르면 500이 나가서, 스캐너가 두드릴 때마다 5xx 지표가 오른다. 오류 디스패치만 여는 쪽은 직접 호출을 계속 막는다.

```text
GET /error (로그인 없이, /error 는 누구나) → 500
  본문: {"timestamp":"…","status":999,"error":"None"}
GET /error (로그인 없이, 오류 디스패치만 누구나) → 401
```

**CSRF만의 일이 아니다.** 인증 필터보다 앞에서 거절되는 것은 모두 이렇게 덮인다. URL에 `//`나 `;`가 있으면 보안의 방화벽(`StrictHttpFirewall`)이 체인에 들어가기도 전에 거절하는데([Spring Security 6.5 javadoc `StrictHttpFirewall`](https://docs.spring.io/spring-security/site/docs/6.5.x/api/org/springframework/security/web/firewall/StrictHttpFirewall.html), 막는 목록은 [6.5.11 소스 97 ~ 104줄](https://github.com/spring-projects/spring-security/blob/6.5.11/web/src/main/java/org/springframework/security/web/firewall/StrictHttpFirewall.java#L97-L104)), 이것도 401로 보인다. 주소를 이어 붙이다 `/api` 앞에 `/`가 하나 더 붙는 일은 흔하다. 아래 두 줄은 3절 `deny` 실행에서 나온 것이다(`Api` 설정, CSRF 끔).

```text
GET //hello (user:pw) — 슬래시 두 개 → 401
GET /hello;x=1 (user:pw) — 세미콜론 → 401
```

**세션 쿠키로 로그인한 사용자라면 403이 그대로 보인다.** 오류 디스패치 바퀴에서도 세션으로 인증되기 때문이다. 폼 로그인 + CSRF 켬, `/error`는 막힌 채로 돌렸다. 설정은 `Chains.java`의 `Form`(`formLogin()` + 모든 주소에 로그인, CSRF는 기본대로 켬)이다. 실험 코드는 로그인 화면(`GET /login`)에서 `_csrf` 값을 읽어 `user` · `pw`와 함께 `POST /login`으로 보내고, 그 뒤 요청은 받은 세션 쿠키로 보낸다.

```text
POST /login (user/pw + 로그인 화면의 _csrf) → 302
GET /hello (세션 쿠키) → 200
POST /orders (세션 쿠키, CSRF 토큰 없이) → 403
```

그러니 증상은 둘이다. 헤더로 인증하는 API(Basic · 토큰)면 "POST만 401", 쿠키로 로그인하는 화면이면 "POST만 403". 둘 다 CSRF다([8절 보는 순서](#8-401--403이-나오면--보는-순서)에도 두 갈래로 있다).

### 4-2. 토큰과 세션 쿠키

CSRF 토큰은 **세션**에 저장된다([레퍼런스 "Using the HttpSessionCsrfTokenRepository"](https://docs.spring.io/spring-security/reference/6.5/servlet/exploits/csrf.html#csrf-token-repository-httpsession)). 토큰을 받은 세션의 쿠키(JSESSIONID)와 토큰을 함께 보내야 맞는다.

`GET /csrf`는 지금 세션의 CSRF 토큰을 `헤더이름=값`으로 돌려주는 실험용 주소다. 실험 코드는 쿠키를 저장하는 클라이언트로 이 주소를 부르고, 받은 헤더 이름 · 값을 그대로 붙여 `POST /orders`를 보낸다.

```text
GET /csrf (user:pw, 쿠키 저장) → 200
  set-cookie: JSESSIONID=…; Path=/; HttpOnly
  본문: X-CSRF-TOKEN=Tq_5aR3PGxVaSU3DeyfwEtN73p07j83xgz…

POST /orders (user:pw + 쿠키 + X-CSRF-TOKEN) → 200
  본문: order saved by user

POST /orders (user:pw + X-CSRF-TOKEN, 쿠키 없이) → 401

POST /orders (user:pw, CSRF 끔) → 200
```

쿠키 없이 토큰만 보내면, 서버는 새 세션에서 토큰을 찾으니 없다. 그래서 다시 거절(그리고 4-1에서 본 오류 디스패치를 거쳐 401)이다.

### 4-3. CSRF는 언제 필요한가

앞에서 본 대로 CSRF 토큰은 이 공격을 막는 표시다.

| 인증 정보                               | 브라우저가 알아서 붙이나       | CSRF 보호                                    |
| --------------------------------------- | ------------------------------ | -------------------------------------------- |
| 세션 쿠키 (폼 로그인), 쿠키에 담은 토큰 | 붙인다                         | 켠다(기본)                                   |
| HTTP Basic (브라우저 로그인 창)         | **붙인다** — 한 번 넣으면 기억 | 켠다                                         |
| 코드가 헤더에 넣는 `Bearer` 토큰        | 안 붙인다                      | 브라우저가 아닌 클라이언트만 쓰면 끌 수 있다 |

Basic은 헤더라서 안전해 보이지만, 브라우저는 401과 함께 온 `WWW-Authenticate: Basic`을 보면 로그인 창을 띄우고, 한 번 넣은 비밀번호를 같은 사이트로 가는 요청에 알아서 붙인다([RFC 7617 2.2절](https://www.rfc-editor.org/rfc/rfc7617#section-2.2)). [Spring Security 문서](https://docs.spring.io/spring-security/reference/6.5/features/exploits/csrf.html#csrf-when-stateless)도 Basic을 쓰는 앱이 CSRF에 취약하다고 적는다. [문서의 기준](https://docs.spring.io/spring-security/reference/6.5/features/exploits/csrf.html#csrf-when)은 "일반 사용자의 브라우저가 처리할 수 있는 요청이면 CSRF 보호"다.

"POST가 막혀서 `csrf(c -> c.disable())`"은 흔한 해결책이지만, 브라우저로 쓰는 화면이 있으면 보호를 끄는 것이다. 끄기 전에 "브라우저가 알아서 붙이는 인증 정보(쿠키 · Basic)가 하나라도 있나?"를 묻는다.

## 5. 내 필터 — 몇 번, 어디서 도나

```bash
# 루트 build.gradle · secLab → SecLab.java · filter()
./gradlew -q secLab -Pscenario=filter
```

요청 로그를 남기는 필터를 만들어 보안 체인에 넣는 일은 흔하다. 먼저 알아 둘 사실 하나. **`Filter` 타입을 `@Bean`으로 만들면 Spring Boot가 그 빈을 서블릿 컨테이너에도 자동으로 등록한다**([Spring Boot 3.5 레퍼런스](https://docs.spring.io/spring-boot/3.5/reference/web/servlet.html#web.servlet.embedded-container.servlets-filters-listeners.beans), 두 번 도는 문제는 [Spring Security 레퍼런스 "Declaring Your Filter as a Bean"](https://docs.spring.io/spring-security/reference/6.5/servlet/architecture.html#_declaring_your_filter_as_a_bean)). 1절 [보안은 서블릿 필터 하나다](#1-보안은-서블릿-필터-하나다) 그림의 "(내가 @Bean으로 만든 필터)" 자리, 즉 보안 체인 **뒤**다.

필터 클래스 셋도 짧게 짚는다.

| 클래스                   | 뜻                                                                                                 |
| ------------------------ | -------------------------------------------------------------------------------------------------- |
| `GenericFilterBean`      | Spring이 주는 평범한 필터 바탕 클래스. 불리면 불리는 만큼 돈다                                     |
| `OncePerRequestFilter`   | 한 요청에 한 번만 돈다. 같은 요청에서 두 번째로 불리면 건너뛰고, 오류 디스패치도 기본으로 건너뛴다 |
| `FilterRegistrationBean` | 필터를 서블릿 컨테이너에 등록하는 방법을 정하는 빈. `setEnabled(false)`면 등록하지 않는다          |

네 가지 모양을 한 앱에 넣었다. 필터는 불릴 때마다 자기 이름과 **그때 보인 사용자**를 적는다.

| 필터        | 클래스                 | `@Bean`?                                        | 보안 체인에 넣음                                |
| ----------- | ---------------------- | ----------------------------------------------- | ----------------------------------------------- |
| `plain`     | `GenericFilterBean`    | 예                                              | `addFilterBefore(…, BasicAuthenticationFilter)` |
| `once`      | `OncePerRequestFilter` | 예                                              | `addFilterBefore(…, BasicAuthenticationFilter)` |
| `chainOnly` | `GenericFilterBean`    | 예 + `FilterRegistrationBean.setEnabled(false)` | `addFilterAfter(…, BasicAuthenticationFilter)`  |
| `outside`   | `GenericFilterBean`    | 예                                              | 안 넣음                                         |

**실험 준비.** `filter`는 이 네 필터를 넣은 설정(`Chains.java`의 `Filters`, 사용자는 3절과 같은 둘)으로 띄워 `GET /hello`를 두 번 보낸다. 한 번은 `user:pw`로, 한 번은 로그인 없이(5-1)다. 그다음 `outside`를 보안 체인 앞에 둔 설정(`sec.outside=first`)으로 다시 띄워 로그인 없이 한 번 보낸다(5-1 끝). 보안 체인 안에서 `plain` · `once`는 `BasicAuthenticationFilter` 바로 앞(인증 전), `chainOnly`는 바로 뒤(인증 후)에 있다.

**출력 읽는 법.** `필터가 불린 순서(그때 보인 사용자)` 줄은 요청 하나 동안 필터가 불린 차례다. `plain(user)`는 `plain`이 불린 순간 "지금 사용자" 칸에 `user`가 있었다는 뜻이고, `(없음)`은 칸이 비어 있었다는 뜻이다(실험 앱의 `SecApp.who()`가 인증 정보가 null이면 `(없음)`을 돌려준다).

> **예측.** `user:pw`로 `GET /hello`를 한 번 보낸다. 네 필터가 각각 몇 번 불릴까? `outside`에서 사용자가 보일까?

<details>
<summary>답 펼치기</summary>

```text
GET /hello (user:pw) → 200
  필터가 불린 순서(그때 보인 사용자):
  plain((없음)) once((없음)) chainOnly(user) outside(user) plain(user)
```

| 필터        | 불린 횟수 | 왜                                                                               |
| ----------- | --------- | -------------------------------------------------------------------------------- |
| `plain`     | **2**     | 보안 체인 안에서 한 번, Boot가 서블릿 필터로도 등록해서 체인 **뒤**에서 또 한 번 |
| `once`      | 1         | 똑같이 두 곳에 있지만, 두 번째로 불렸을 때 건너뛰었다                            |
| `chainOnly` | 1         | 서블릿 필터 등록을 껐다                                                          |
| `outside`   | 1         | 보안 체인이 끝난 **뒤**에 돈다. 인증이 끝났으니 사용자가 보인다                  |

체인 뒤의 두 서블릿 필터는 `outside`가 먼저, `plain`이 나중에 돌았다. `outside`는 `FilterRegistrationBean`으로 순서를 `Ordered.LOWEST_PRECEDENCE`(가장 뒤)로 줬고, 그냥 `@Bean`인 `plain`도 순서를 안 줬으니 같은 값이다. 순서 값이 같은 필터끼리의 차례는 이 실행에서 본 것일 뿐이니 기대지 않는다. 차례가 중요하면 둘 다 `setOrder`로 값을 다르게 준다.

</details>

`plain`처럼 두 곳에서 돌면 요청 로그가 두 줄 찍힌다. 고르는 법은 둘이다.

- **한 곳에만 등록한다**(먼저 고를 것). 보안 체인에 넣을 필터는 빈으로 만들지 않거나(`new`로 넣는다), 빈이면 `FilterRegistrationBean`으로 서블릿 등록을 끈다(`chainOnly`).
- `OncePerRequestFilter`를 상속한다(`once`). 두 번 등록된 것을 가려 줄 뿐이고, 도는 자리는 처음 불린 곳(여기서는 인증 전이라 사용자가 없다)이다.

> **직접 해 보기.** `Chains.java`의 `FilterExercise`는 `plain` 하나만 `@Bean` + `addFilterBefore`로 넣었다. 먼저 돌려 두 번 도는 것을 보고, 주석의 ①(`@Bean`을 지우고 체인에는 `new PlainFilter()`) 또는 ②(`OnceFilter`로 바꾸기)로 고친 뒤 다시 돌린다.
>
> ```bash
> # 루트 build.gradle · secLab → SecLab.java · filter1()
> ./gradlew -q secLab -Pscenario=filter1
> ```
>
> `filter1`은 `FilterExercise` 설정 하나로 띄워 위와 같은 요청 둘(`user:pw` · 로그인 없이)을 보낸다. 고치기 전 `plain((없음)) plain(user)`, ①로 고치면 `plain((없음))` 하나. ①은 고칠 곳이 두 군데다(`@Bean` 메서드, `api(…)`의 매개변수 `PlainFilter plain`). 로그인 없이 보낸 줄은 고친 뒤에도 두 번일 수 있다 — 아래 [5-1 로그인 없이 보내면](#5-1-로그인-없이-보내면)에서 보는 오류 디스패치 바퀴다. 그 바퀴까지 한 번이려면 ②(`OncePerRequestFilter`)다.

### 5-1. 로그인 없이 보내면

```text
GET /hello (로그인 없이) → 401
  필터가 불린 순서(그때 보인 사용자):
  plain((없음)) once((없음)) chainOnly((없음))
  plain((없음)) chainOnly((없음))
```

- 체인에서 거절당해 서블릿 쪽 `plain` · `outside`에는 **닿지 않았다.** 보안 체인 뒤에 둔 필터는 거절된 요청을 못 본다.
- 뒤의 `plain` · `chainOnly`는 4-1 403이 401로 바뀌는 길에서 본 **오류 디스패치**(`/error`) 바퀴다. 보안 체인은 오류 디스패치에도 돈다(Boot 속성 [`spring.security.filter.dispatcher-types`](https://docs.spring.io/spring-boot/3.5/appendix/application-properties/index.html#application-properties.security.spring.security.filter.dispatcher-types)의 기본값에 `error`가 있다). `once`는 그 바퀴를 건너뛰었다. 서블릿 쪽 `plain` · `outside`가 그 바퀴에 없는 것은 Boot가 평범한 필터를 보통 요청(REQUEST)에만 등록하기 때문이다([Boot 레퍼런스: 기본 `FilterRegistrationBean`에는 ERROR가 없다](https://docs.spring.io/spring-boot/3.5/reference/web/servlet.html#web.servlet.spring-mvc.error-handling.error-pages-without-spring-mvc)).

"거절된 요청도 로그에 남기고 싶다"면 보안 체인 **앞**에 둔다. `FilterRegistrationBean`의 순서를 보안 필터(-100, Boot 속성 [`spring.security.filter.order`](https://docs.spring.io/spring-boot/3.5/appendix/application-properties/index.html#application-properties.security.spring.security.filter.order)의 기본값)보다 앞으로 당기면 된다(`setOrder(Ordered.HIGHEST_PRECEDENCE)`, 실험의 `sec.outside=first`).

```text
outside 를 보안 체인 앞에(sec.outside=first) · GET /hello (로그인 없이) → 401
  필터가 불린 순서: outside((없음)) plain((없음)) once((없음)) …
```

## 6. "지금 사용자"는 스레드에 산다

```bash
# 루트 build.gradle · secLab → SecLab.java · thread()
./gradlew -q secLab -Pscenario=thread
```

컨트롤러 어디서든 `SecurityContextHolder.getContext().getAuthentication()`으로 지금 사용자를 꺼낼 수 있다. 인자로 넘기지 않았는데 어떻게 알까? [기초 07의 7절](../basics/07-web.md#7-requestcontextholder--인자-없이-요청을-꺼내는-법) `RequestContextHolder`와 같다. **ThreadLocal**(스레드마다 따로 있는 칸)에 넣어 두었다([레퍼런스 "SecurityContextHolder"](https://docs.spring.io/spring-security/reference/6.5/servlet/authentication/architecture.html#servlet-authentication-securitycontextholder)). 3번째 `SecurityContextHolderFilter`가 칸을 준비하고, 요청이 끝나면 비운다([6.5.11 소스 84줄의 `finally`](https://github.com/spring-projects/spring-security/blob/6.5.11/web/src/main/java/org/springframework/security/web/context/SecurityContextHolderFilter.java#L84-L87)).

그러면 요청 스레드가 아닌 스레드에서 꺼내면?

**실험 준비.** `thread`는 3절 `deny`와 같은 설정(`Api`)으로 띄우고 실험용 주소 `GET /me/async?mode=…`를 부른다. 이 주소는 요청 스레드에서 한 번, 다른 스레드에서 한 번 "지금 사용자"를 꺼내 `요청 <스레드>=<사용자> · 다른 스레드 <스레드>=<사용자>`로 돌려준다. `mode`가 다른 스레드를 고른다.

- `common` — `CompletableFuture.supplyAsync`. 스레드 이름 `worker-1`은 공용 풀 이름에서 앞의 `ForkJoinPool.commonPool-`를 뗀 것이다.
- `pool` — 스레드 하나짜리 직접 만든 풀. 스레드 `work-1`은 처음 일이 들어올 때 만들어진다.
- `wrapped` — 같은 모양의 풀을 `DelegatingSecurityContextExecutorService`로 감싼 것. 스레드는 `work-wrapped`다.

요청 스레드 `exec-N`은 Tomcat이 요청을 받은 스레드다(실제 이름 `http-nio-127.0.0.1-8096-exec-N`을 줄여 적었다). 요청은 `common`(user) · `pool`(admin) · `wrapped`(admin) · `wrapped`(user) 순서이고, 요청 스레드 쪽에는 매번 보낸 사용자가 보여야 한다. 답의 출력은 응답 본문만 옮겼고, 줄 끝의 ① ~ ③은 노트가 붙인 표시다.

> **예측.** 컨트롤러가 일을 다른 스레드에 맡기고, 그 스레드에서 "지금 사용자"를 꺼낸다. ① `CompletableFuture.supplyAsync` ② 직접 만든 스레드 풀 ③ `DelegatingSecurityContextExecutorService`로 감싼 풀. 각각 누가 보일까?

<details>
<summary>답 펼치기</summary>

```text
요청 exec-1=user  · 다른 스레드 worker-1=(없음)       ① supplyAsync
요청 exec-2=admin · 다른 스레드 work-1=(없음)         ② 직접 만든 풀
요청 exec-3=admin · 다른 스레드 work-wrapped=admin    ③ 감싼 풀
요청 exec-4=user  · 다른 스레드 work-wrapped=user     ③ 감싼 풀
```

①(supplyAsync) · ②(직접 만든 풀)는 칸이 **비어 있다.** ThreadLocal은 스레드마다 따로라서, 요청 스레드의 칸이 다른 스레드로 넘어가지 않는다. ③(감싼 풀)은 일을 맡길 때 지금 칸의 내용을 함께 싸서 넘기고([레퍼런스 "Concurrency Support"](https://docs.spring.io/spring-security/reference/6.5/servlet/integrations/concurrency.html#_delegatingsecuritycontextexecutor)), 일이 끝나면 그 스레드의 칸을 원래대로 되돌린다([6.5.11 소스 `DelegatingSecurityContextRunnable.run()`](https://github.com/spring-projects/spring-security/blob/6.5.11/core/src/main/java/org/springframework/security/concurrent/DelegatingSecurityContextRunnable.java#L90-L106)).

</details>

### 6-1. 물려받기 모드 — 남의 이름이 보인다

"다른 스레드에서도 보이게" 하려고 검색하면 `MODE_INHERITABLETHREADLOCAL` 설정이 나온다. 자식 스레드가 **만들어질 때** 부모 스레드의 칸을 복사해 받는 모드다([레퍼런스](https://docs.spring.io/spring-security/reference/6.5/servlet/authentication/architecture.html#servlet-authentication-securitycontextholder), 바탕은 [JDK 21 `InheritableThreadLocal`](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/InheritableThreadLocal.html)).

```bash
# 루트 build.gradle · secLab → SecLab.java · inherit()
./gradlew -q secLab -Pscenario=inherit
```

`inherit`는 6절 `thread`와 같은 앱이다. 다른 것은 하나, 앱이 뜨기 전에 `spring.security.strategy=MODE_INHERITABLETHREADLOCAL`을 시스템 속성으로 넣는다. 출력 첫 줄 `전략:`이 실제로 쓰인 방식이다. 요청은 `pool`에 admin → user, `common`에 admin → user 순서다(그 사이에 로그인 없이 보낸 한 번은 401이라 뺐다). 출력 모양은 6절과 같다.

```text
전략: InheritableThreadLocalSecurityContextHolderStrategy

GET /me/async?mode=pool (admin) — 풀 스레드가 이때 만들어진다 → 200
  본문: 요청 exec-1=admin · 다른 스레드 work-1=admin

GET /me/async?mode=pool (user) → 200
  본문: 요청 exec-2=user · 다른 스레드 work-1=admin
```

첫 요청은 된 것처럼 보인다. 그런데 **두 번째 요청(user)의 일에서 admin이 보인다.** 스레드 풀은 스레드를 처음 한 번 만들고 계속 쓴다. `work-1`은 admin 요청 중에 만들어지면서 admin을 물려받았고, 그 뒤로는 누구의 일을 하든 admin이다. 권한 판정에 이 값을 쓰면 **user가 admin으로 일한다.**

직접 만든 풀만이 아니다. 가장 흔히 쓰는 `CompletableFuture.supplyAsync`의 공용 풀도 똑같다([JDK 21 `CompletableFuture`](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/concurrent/CompletableFuture.html): 실행기를 안 주면 `ForkJoinPool.commonPool()`). 공용 풀은 JVM 전체가 함께 쓰므로([JDK 21 `ForkJoinPool`](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/concurrent/ForkJoinPool.html)의 static `commonPool()`), 이 모드를 켜면 앱 전체의 비동기 코드가 영향을 받는다.

```text
GET /me/async?mode=common (admin) — 공용 풀(supplyAsync) → 200
  본문: 요청 exec-4=admin · 다른 스레드 worker-1=admin
GET /me/async?mode=common (user) → 200
  본문: 요청 exec-5=user · 다른 스레드 worker-1=admin
```

| 방법                                       | 다른 스레드에서  | 스레드 풀에서                             |
| ------------------------------------------ | ---------------- | ----------------------------------------- |
| 기본 (ThreadLocal)                         | 안 보인다        | 안 보인다 — 안전하지만 비어 있다          |
| `MODE_INHERITABLETHREADLOCAL`              | 만들 때 복사     | **처음 만든 요청의 사용자가 계속 남는다** |
| `DelegatingSecurityContextExecutorService` | 맡길 때마다 넘김 | 맡길 때마다 넘기고 끝나면 되돌린다        |
| 사용자를 인자로 넘기기                     | 코드에 보인다    | 가장 확실하다                             |

## 7. 비밀번호 해시는 일부러 느리다

```bash
# 루트 build.gradle · secLab → SecLab.java · hash()
./gradlew -q secLab -Pscenario=hash
```

비밀번호는 `BCryptPasswordEncoder`로 해시해 저장한다. bcrypt는 **비용(cost)** 이라는 숫자만큼 일부러 느리게 계산한다. DB가 털려도 비밀번호를 하나하나 맞혀 보는 데 오래 걸리게 하려는 것이다([Spring Security 6.5 "Password Storage"](https://docs.spring.io/spring-security/reference/6.5/features/authentication/password-storage.html#authentication-password-storage-history)). 비용이 1 오르면 두 배 느려진다([Spring Security 6.5 javadoc `BCrypt`](https://docs.spring.io/spring-security/site/docs/6.5.x/api/org/springframework/security/crypto/bcrypt/BCrypt.html): 기본 10, 범위 4 ~ 31).

**실험 준비.** `hash` 한 번이 7절의 숫자를 차례로 다 잰다(약 70초). 시간을 재므로 다른 무거운 일을 끄고 혼자 돌린다(runbook "명령").

- HTTP 없이 비용 4 · 8 · 10 · 12의 `matches`(비밀번호 한 번 대조) 시간(아래 표)
- HTTP 없이 비용 10 `matches`만 스레드 1 · 2 · 4 · 8 · 16개로 5초씩(7-1의 천장)
- 폼 로그인 설정(`Form`, 비용 10)으로 로그인 한 번, 그 뒤 세션 쿠키로 `GET /hello` 50번(7-2)
- 3절 `Api` 설정(HTTP Basic)을 비용 10, 다음에 4로 띄워, 예열 20번 뒤 `user:pw`로 `GET /hello` 50번씩 세 라운드, 비용 10에서만 없는 사용자 · 틀린 비밀번호로 20번씩, 동시 16 · 400번 세 라운드(7-1)

대조 횟수는 실험용 `PasswordEncoder`(`Chains.java`의 `CountingEncoder`)가 `matches`가 불릴 때마다 센다. 라운드 수는 `--sec.rounds`로 바꾼다. 노트의 숫자는 여러 번 돌린 범위이고(횟수는 그 자리에 적었다), 한 번 돌린 원래 출력은 runbook "⑥ hash — bcrypt 비용"에 있다.

이 맥에서 `matches`(비밀번호 한 번 대조)를 비용마다 예열 5번 뒤 20번 재 중앙값을 냈다. 다섯 번 돌린 범위다.

| 비용        | 한 번 대조         |
| ----------- | ------------------ |
| 4           | 1.20 ~ 1.25 ms     |
| 8           | 16.4 ~ 16.7 ms     |
| 10 (기본값) | **65.2 ~ 66.7 ms** |
| 12          | 261 ~ 263 ms       |

비용이 2 오를 때마다 약 4배다. 기본값 10이면 한 번에 약 66ms를 CPU로 쓴다.

### 7-1. HTTP Basic은 요청마다 대조한다

> **예측.** 3절 401과 403의 설정(`Api`, HTTP Basic)으로 `user:pw`를 붙여 `GET /hello`를 50번 보낸다. 비밀번호 대조는 몇 번 일어날까?

<details>
<summary>답 펼치기</summary>

`PasswordEncoder`를 감싸 대조 횟수를 셌다. 세 라운드씩, 다섯 번 돌린 범위다.

```text
비용 10: 50번 평균 68 ~ 70 ms (대조 50번)
비용  4: 50번 평균 1.9 ~ 2.7 ms (대조 50번)
```

**50번**이다. HTTP Basic은 요청마다 `Authorization` 헤더의 비밀번호를 다시 대조한다. 인증 결과를 세션에 두지 않기 때문이다(Spring Security 6의 기본, [레퍼런스 "Stateless Authentication"](https://docs.spring.io/spring-security/reference/6.5/servlet/authentication/session-management.html#stateless-authentication)). 그래서 성공한 200 응답에는 `set-cookie`가 없다(runbook "① chain — 의존성만 넣으면"의 `GET /hello (user:pw) → 200`). 요청 하나의 시간 68ms 중 66ms가 bcrypt다.

</details>

여러 요청이 한꺼번에 오면 CPU가 먼저 찬다. 동시에 16개씩 400번을 보냈다.

```text
비용 10: 동시 16 · 400번 → 초당 87 ~ 92건
비용  4: 동시 16 · 400번 → 초당 2,708 ~ 3,349건
```

천장은 어디일까. HTTP 없이 bcrypt(비용 10) 대조만 스레드 수를 바꿔 5초씩 돌렸다(두 번 돌린 범위).

```text
스레드  1: 초당 15.4번      (한 번 65 ms)
스레드  2: 초당 30.4 ~ 30.8번
스레드  4: 초당 59.8 ~ 60.0번
스레드  8: 초당 92.8 ~ 95.8번 (한 번 84 ~ 86 ms)
스레드 16: 초당 93.2 ~ 96.8번
```

이 맥은 물리 코어 4개다(하이퍼스레딩으로 논리 8개). 4개까지는 스레드만큼 늘고, 8개에서 한 번이 66ms → 85ms로 느려지며 초당 93 ~ 96번에서 멈췄다. HTTP까지 한 결과 90건 언저리는 **거의 그대로 bcrypt의 천장**이다. 컨트롤러는 `"hello " + 이름`을 돌려줄 뿐인데, 이 API의 처리량을 정한 것은 비밀번호 해시였다.

틀린 비밀번호, **없는 사용자**도 대조를 한 번씩 한다. 없는 사용자라고 바로 돌려보내면 응답 시간으로 "이 사용자가 있다"가 새기 때문에, 일부러 가짜 대조를 한다([6.5.11 소스 `DaoAuthenticationProvider`의 `mitigateAgainstTimingAttack`](https://github.com/spring-projects/spring-security/blob/6.5.11/core/src/main/java/org/springframework/security/authentication/dao/DaoAuthenticationProvider.java#L164-L169)).

```text
비용 10: nobody:pw × 20 → 401, 대조 20번
비용 10: user:wrong × 20 → 401, 대조 20번
```

아무 Basic 헤더나 보내도 서버 CPU를 66ms씩 쓰게 할 수 있다는 뜻이다. 초당 90건이면 서버가 찬다.

### 7-2. 로그인할 때 한 번

같은 비용 10으로 폼 로그인을 켜고, 로그인한 뒤 세션 쿠키로 50번을 보냈다(두 번 돌린 범위).

```text
POST /login → 302 (대조 1번)
그 뒤 세션 쿠키로 GET /hello 50번 → 200, 평균 2.09 ~ 2.15 ms (대조 0번)
```

비밀번호는 로그인할 때 한 번만 대조하고, 그 뒤는 세션으로 확인한다. 요청 하나가 68ms에서 2ms가 됐다.

- 고치는 법은 비용을 낮추는 것이 아니다. 비용을 낮추면 털렸을 때 맞혀 보기가 그만큼 빨라진다.
- 사람이 쓰는 API는 **로그인할 때 한 번** 대조하고, 그 뒤 요청은 세션이나 토큰으로 확인한다.
- 로그인 · Basic 주소에는 시도 횟수 제한을 둔다. 없는 사용자도 bcrypt를 한 번 돌린다.
- 서버끼리 부르는 API의 자격(긴 무작위 키)은 bcrypt로 느리게 할 이유가 없다. 사람이 고른 짧은 비밀번호를 지키려고 느리게 하는 것이기 때문이다. 이런 자격은 다른 방식(토큰 · OAuth2 client credentials · mTLS)을 쓴다(지금은 건너뛰어도 된다).

- "로그인 API만 느리다 · CPU가 높다"면 [배치가 느릴 때 노트](../profiling/concept.md)의 질문 "CPU를 쓰나, 기다리나"로 본다. 이 경우는 CPU를 쓴다.

## 8. 401 · 403이 나오면 — 보는 순서

```text
응답이 401 · 403 · 302
 │
 ├ 브라우저에서 302 /login, curl에서 401? ─ 같은 거절이다(2-3)
 │
 ├ 403
 │   ├ GET은 되고 POST · PUT · DELETE만? ─ CSRF 토큰(4절, 쿠키 로그인)
 │   └ 그 밖 ─ 권한(hasRole) 설정과 사용자 권한을 본다(3절)
 │
 └ 401 ─ 인증 정보를 보냈는데도?
     ├ 비밀번호 · 토큰이 틀렸나 ─ 공개 주소도 401이다(3절)
     ├ GET은 되고 POST만? ─ CSRF 403이 /error에서 401로 덮였다(4-1)
     ├ URL에 // 나 ; 가 있나? ─ 방화벽 거절이 401로 덮였다(4-1)
     └ TRACE 로그 ─ 어느 필터(몇 번째)에서 거절했나 본다(3-1)
```

## 9. 체크리스트

**9-0. 할 수 있다** — 이 노트를 끝내면 손으로 할 수 있는 것.

- [ ] 앱을 띄우고 보안 필터 목록을 순서대로 찍어, 인증 필터와 `AuthorizationFilter`가 몇 번째인지 말한다(2-2). 띄워 둔 채(`-Pscenario=serve`, runbook "직접 두드려 보기 — serve") curl로 `Accept: text/html`을 붙이고 떼어 302와 401이 갈리는 것을 보인다(2-3).
- [ ] **노트를 닫고**, curl로 401과 403이 나오는 요청을 하나씩 만들고, 비밀번호가 틀리면 어느 쪽인지 말한다(3절).
- [ ] TRACE 로그를 켜고 `grep`으로 걸러, 거절한 필터와 그 순서를 찾는다(3-1, 4-1). 그 로그로 CSRF로 거절된 POST가 401로 보이는 것을 재현하고, 오류 디스패치를 열어(`--sec.error=dispatch`) 403으로 되돌린다(4-1 직접 해 보기).
- [ ] `FilterExercise`의 필터가 두 번 도는 것을 보이고, 한 번만 돌게 고친다(5절 직접 해 보기). 다른 스레드에서 사용자가 비는 것과, 물려받기 모드에서 남의 이름이 보이는 것도 재현한다(6절).
- [ ] `hash`를 돌려 Basic 요청 50번에 대조가 50번, 폼 로그인 뒤 50번에 0번인 것을 보이고 그 차이를 설명한다(7절).

**9-1. PR 리뷰 질문** — 보안 설정을 바꾸는 PR을 쓰거나 리뷰할 때.

- [ ] 주소 패턴이 하위 주소까지 덮나(`/admin` vs `/admin/**`)? 규칙은 위에서부터 처음 맞는 줄이 이긴다.
- [ ] `/error`가 막혀 있어서 진짜 오류(403 · 500)가 401로 보이지 않나? 연다면 `/error` 주소가 아니라 오류 디스패치(`dispatcherTypeMatchers(ERROR)`)만 여나?
- [ ] CSRF를 끄는 이유가 "브라우저가 알아서 붙이는 인증 정보(쿠키 · Basic · 쿠키에 담은 토큰)가 하나도 없다"인가? 그냥 "POST가 막혀서"가 아닌가?
- [ ] 브라우저 없는 API인데 401마다 세션(`JSESSIONID`)이 생기지 않나(`STATELESS`)?
- [ ] 보안 체인에 넣은 필터가 `@Bean`이면 서블릿 등록을 껐거나 `OncePerRequestFilter`인가?
- [ ] 요청 로그 · 감사 로그 필터가 보안 체인의 앞인가 뒤인가? 뒤면 거절된 요청은 안 보인다.
- [ ] 비동기 · 스레드 풀 코드에서 `SecurityContextHolder`를 읽지 않나? 읽는다면 감싼 실행기를 쓰나, 사용자를 인자로 넘기나?
- [ ] `MODE_INHERITABLETHREADLOCAL`을 켜지 않았나(`spring.security.strategy` · `setStrategyName`을 검색)?
- [ ] 요청마다 비밀번호를 대조하는 인증(HTTP Basic)을 많은 요청에 쓰고 있지 않나? 로그인 · Basic 주소에 시도 횟수 제한이 있나?
- [ ] 규칙을 바꾼 PR에 401 · 403 · 200을 확인하는 테스트가 있나?

## 10. 핵심 정리

**꼭 가져갈 것**

1. Spring Security는 서블릿 필터 **하나**이고, 안에서 필터 목록을 차례로 돈다. 인증은 앞에서, 판정은 맨 끝(`AuthorizationFilter`)에서 한다. 그래서 틀린 비밀번호는 공개 주소에서도 401이다.
2. 401은 "누구인지 모른다", 403은 "아는데 안 된다". 같은 거절도 브라우저(`Accept: text/html`)면 302 `/login`이다.
3. 인증보다 앞에서 거절되면(CSRF · URL 방화벽), 오류 디스패치에서 익명이 되어 403이 **401로 덮인다.** 오류 디스패치만 열면 진짜 이유가 보인다. 이유 모를 401은 TRACE 로그로 몇 번째 필터인지 본다.
4. CSRF는 브라우저가 알아서 붙이는 인증 정보(쿠키 · Basic)를 노린다. "POST만 401 · 403"이면 CSRF부터 본다.
5. `Filter`를 `@Bean`으로 만들고 체인에도 넣으면 두 번 돈다. 체인 뒤의 필터는 거절된 요청을 못 본다.
6. "지금 사용자"는 ThreadLocal에 산다. 다른 스레드에선 비고, 물려받기 모드는 스레드 풀 · 공용 풀에서 **남의 사용자**를 남긴다.
7. bcrypt는 일부러 느리다(기본 비용 10 ≈ 66ms). HTTP Basic은 요청마다 대조해서 처리량의 천장(이 맥 초당 약 90건)이 된다. 로그인할 때 한 번만 대조하면 요청 하나가 2ms다.

**지금은 건너뛰어도 되는 것**

| 주제                                                                                                               | 언제 볼까                                                                                                                       |
| ------------------------------------------------------------------------------------------------------------------ | ------------------------------------------------------------------------------------------------------------------------------- |
| 폼 로그인 화면 꾸미기 · 로그인 성공/실패 핸들러                                                                    | 화면이 있는 서비스에서 로그인을 직접 만들 때                                                                                    |
| JWT · OAuth2 리소스 서버(`oauth2ResourceServer`)                                                                   | 토큰으로 인증하는 API를 만들 때. 7-1의 "요청마다 대조"가 없다                                                                   |
| 세션 고정 공격 · 쿠키 속성(`Secure` · `SameSite`)                                                                  | 쿠키 로그인을 운영에 낼 때. `SameSite`는 4-3의 CSRF와 이어진다                                                                  |
| CORS(`cors()`)                                                                                                     | 다른 도메인의 프런트엔드가 API를 부를 때                                                                                        |
| 메서드 보안(`@PreAuthorize`)                                                                                       | 주소가 아니라 서비스 메서드 단위로 권한을 걸 때                                                                                 |
| 체인 여러 개(`securityMatcher`)                                                                                    | `/api/**`와 화면 주소의 인증 방식을 다르게 할 때                                                                                |
| `@WithMockUser` · `MockMvc` 보안 테스트                                                                            | 보안 설정에 테스트를 붙일 때                                                                                                    |
| `@Async`와 보안 문맥                                                                                               | 6절을 `@Async`에서 만날 때. 같은 문제, 같은 해결(감싼 실행기)                                                                   |
| 검색하면 나오는 옛 문법(`WebSecurityConfigurerAdapter` · `antMatchers` · `authorizeRequests` · `csrf().disable()`) | 블로그 코드를 옮길 때. 지금 문법(`SecurityFilterChain` 빈 · `requestMatchers` · `authorizeHttpRequests` · 람다)으로 바꿔 읽는다 |
| SPA + 쿠키 CSRF(`CookieCsrfTokenRepository`)                                                                       | 프런트엔드가 쿠키 로그인으로 API를 부를 때                                                                                      |
| 프록시 뒤의 302 주소 · HSTS(`server.forward-headers-strategy`)                                                     | 로드 밸런서 뒤에서 `/login`으로 보내는 주소가 내부 주소로 나갈 때                                                               |
| Actuator 노출과 보안(`EndpointRequest`)                                                                            | `/actuator/**`를 열 때                                                                                                          |
| `web.ignoring()`과 `permitAll`                                                                                     | 정적 파일을 보안에서 아예 뺄지 고를 때                                                                                          |

**더 해 볼 거리**

- 5절의 `plain` 필터에서 요청 본문을 읽어 보고, 두 번째로 돌 때 본문이 비는지 확인한다.
- 6-1 물려받기 모드에서 풀 스레드를 2개로 늘리고 admin · user를 번갈아 보내, 어느 요청에서 누구가 보이는지 표로 만든다.
- 7절의 동시 요청을 16에서 4 · 8 · 32로 바꿔 초당 건수가 언제 멈추는지 본다(물리 4 · 논리 8).

**이전 / 다음** (줄기 순서)

- 이전(부모로 돌아가기): [Spring 기초 5절](../spring-fundamentals/concept.md#5-요청-처리-흐름--dispatcherservlet) — 요청이 DispatcherServlet에 닿기 전 필터를 지나는 길. 이 노트가 갈라져 나온 곳
- 다음: [JWT로 로그인할 때](../jwt/concept.md) — 세션 쿠키 대신 토큰으로 로그인하면 무엇이 달라지나. 그다음 [예외가 HTTP 응답이 될 때](../error-response/concept.md) — 같은 부모의 다음 실무 노트. 필터를 지난 뒤 컨트롤러에서 난 예외가 어떤 상태 · 본문이 되나. 요청 처리 줄기의 다음 기본 노트는 [스레드 모델](../thread-model/concept.md)
- 추천 경로로 이어 가면: [트랜잭션 · 동시성](../transactions/concept.md) — Spring 기초 다음 노트
