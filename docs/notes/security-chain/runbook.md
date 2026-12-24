# Spring Security 필터 체인 — 실행 절차

[concept.md](concept.md)의 실험을 다시 돌리는 절차와 원본 출력이다. 출력은 실제로 돌려 얻은 값이다(토큰 · 비밀번호 · 시각은 실행마다 다르다).

## 준비

- JDK 17로 Gradle을 돌리고, 컴파일 · 실행은 toolchain 21로 한다(레포 공통).
- Docker · DB는 필요 없다.
- 실험 서버는 `127.0.0.1:8096`에 떴다가 시나리오가 끝나면 내려간다. 8096을 다른 프로그램이 쓰고 있으면 먼저 비운다.

```bash
lsof -nP -iTCP:8096 -sTCP:LISTEN
```

### 새로 받는 의존성

| 무엇                                                    | 버전                                         | 왜             | 어디에만                   |
| ------------------------------------------------------- | -------------------------------------------- | -------------- | -------------------------- |
| `org.springframework.boot:spring-boot-starter-security` | Spring Boot가 관리(3.5.15 → Security 6.5.11) | 이 노트의 실험 | 소스 세트 `sec`(`src/sec`) |

레포 앱(`DemoApplication`)에는 보안이 켜지지 않는다. 처음 돌리면 Gradle이 jar 다섯 개(`spring-security-core` · `-config` · `-web` · `-crypto`, 스타터)를 받는다.

### 파일

| 파일                        | 하는 일                                                                                             |
| --------------------------- | --------------------------------------------------------------------------------------------------- |
| `src/sec/…/sec/SecApp.java` | 실험 앱과 컨트롤러(`/hello` · `/admin` · `/public` · `/orders` · `/csrf` · `/cached` · `/me/async`) |
| `src/sec/…/sec/Chains.java` | 시나리오별 보안 설정(프로필 이름 = 시나리오), 실험용 필터 넷, 대조 횟수를 세는 `PasswordEncoder`    |
| `src/sec/…/sec/SecLab.java` | 시나리오를 골라 앱을 띄우고 HTTP 요청을 보내 결과를 찍는다                                          |

### 명령

```bash
./gradlew -q secLab -Pscenario=chain
```

| `-Pscenario` | 절  | 하는 일                                                                               | 걸린 시간(이 맥) |
| ------------ | --- | ------------------------------------------------------------------------------------- | ---------------- |
| `chain`      | 2   | 설정 없이 — 생성된 비밀번호, 필터 목록, 401 · 302, 보안 헤더                          | 약 10초          |
| `deny`       | 3   | 401과 403                                                                             | 약 7초           |
| `trace`      | 3-1 | 보안 로그 TRACE로 `user → /admin` 한 번                                               | 약 7초           |
| `csrf`       | 4   | CSRF 켬 · `/error` 열기 · 토큰과 쿠키 · CSRF 끔                                       | 약 10초          |
| `filter`     | 5   | 내 필터 넷이 몇 번, 어디서 도나                                                       | 약 7초           |
| `filter1`    | 5   | 직접 해 보기 — 필터 하나(`FilterExercise`)                                            | 약 7초           |
| `thread`     | 6   | 다른 스레드에서 본 사용자                                                             | 약 7초           |
| `inherit`    | 6-1 | `MODE_INHERITABLETHREADLOCAL` + 스레드 풀                                             | 약 7초           |
| `hash`       | 7   | bcrypt 비용별 시간 · 스레드별 처리량, Basic · 폼 로그인의 대조 횟수, 동시 요청 처리량 | 약 70초          |
| `serve`      | -   | 앱을 띄운 채로 둔다(curl로 직접). Ctrl+C로 끈다                                       | -                |

`-Pargs`로 넘기는 것:

| 인자              | 뜻                                                                                                                                  |
| ----------------- | ----------------------------------------------------------------------------------------------------------------------------------- |
| `--sec.of=…`      | `trace` · `serve`가 쓸 설정. `trace`는 `deny`(기본) · `csrf` · `wrong`(비밀번호 틀림), `serve`는 `chain` · `deny` · `csrf` · `form` |
| `--sec.rounds=5`  | `hash`의 라운드 수                                                                                                                  |
| `--sec.port=8097` | 포트(여럿이 동시에 돌릴 때)                                                                                                         |
| `--sec.이름=값`   | 그 밖은 앱 설정으로 넘어간다. `--sec.error=dispatch`(4-1), `--sec.bcrypt=4`, `--sec.stateless=on`                                   |

여러 개는 따옴표로 묶는다: `-Pargs='--sec.of=csrf --sec.error=dispatch'`.

시간을 잴 때(`hash`)는 다른 무거운 일을 끄고 혼자 돌린다. 검토 중 다른 실험과 겹쳤을 때 처리량이 초당 67 ~ 73건으로 내려간 적이 있다.

TRACE 출력은 130줄쯤이고 절반이 예외 스택이다. 필요한 줄만 거른다.

```bash
./gradlew -q secLab -Pscenario=trace | grep -E \
  '^(Securing|Invoking|Set |Did not|Sending|Invalid|Respond|Secured|Failed)'
```

## 직접 두드려 보기 — serve

```bash
./gradlew -q secLab -Pscenario=serve -Pargs=--sec.of=chain
```

떠 있는 동안 다른 터미널에서:

```bash
curl -s -o /dev/null -w '%{http_code} %{redirect_url}\n' \
  http://127.0.0.1:8096/hello
```

```bash
curl -s -o /dev/null -w '%{http_code} %{redirect_url}\n' \
  -H 'Accept: text/html' http://127.0.0.1:8096/hello
```

```bash
curl -s -u user:pw http://127.0.0.1:8096/hello
```

```text
401
302 http://127.0.0.1:8096/login
hello user
```

302는 폼 로그인이 켜진 `chain` · `form`에서만 나온다. `deny`(Basic만)는 `Accept: text/html`이어도 401이다. `deny`로 띄우면 사용자 `admin/pw`도 있어 403을 만들 수 있다(`-u user:pw`로 `/admin`). 끝나면 Ctrl+C.

## ① chain — 의존성만 넣으면 (2절)

```bash
./gradlew -q secLab -Pscenario=chain
```

```text
---- 사용자 설정 없이 띄우면 (로그) ----

Using generated security password: 554092ed-f73a-44d7-9d35-a4697d0325d3

This generated password is for development use only. …

GET /hello (user:pw) → 401
  www-authenticate: Basic realm="Realm"
  set-cookie: JSESSIONID=…; Path=/; HttpOnly
  x-frame-options: DENY
  x-content-type-options: nosniff
  x-xss-protection: 0
  cache-control: no-cache, no-store, max-age=0, must-revalidate
  pragma: no-cache
  expires: 0

---- spring.security.user.name=user · password=pw ----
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

GET /hello (로그인 없이) → 401
  www-authenticate: Basic realm="Realm"
  set-cookie: JSESSIONID=…; Path=/; HttpOnly
  x-frame-options: DENY
  x-content-type-options: nosniff
  x-xss-protection: 0
  cache-control: no-cache, no-store, max-age=0, must-revalidate
  pragma: no-cache
  expires: 0

GET /hello (로그인 없이, 브라우저처럼 Accept: text/html) → 302
  location: http://127.0.0.1:8096/login
  set-cookie: JSESSIONID=…; Path=/; HttpOnly
  x-frame-options: DENY
  x-content-type-options: nosniff
  x-xss-protection: 0
  cache-control: no-cache, no-store, max-age=0, must-revalidate
  pragma: no-cache
  expires: 0

GET /public (로그인 없이) → 401
  www-authenticate: Basic realm="Realm"
  set-cookie: JSESSIONID=…; Path=/; HttpOnly
  x-frame-options: DENY
  x-content-type-options: nosniff
  x-xss-protection: 0
  cache-control: no-cache, no-store, max-age=0, must-revalidate
  pragma: no-cache
  expires: 0

GET /hello (user:pw) → 200
  x-frame-options: DENY
  x-content-type-options: nosniff
  x-xss-protection: 0
  cache-control: no-cache, no-store, max-age=0, must-revalidate
  pragma: no-cache
  expires: 0
  본문: hello user

GET /cached (user:pw) — 컨트롤러가 Cache-Control: max-age=60 → 200
  x-frame-options: DENY
  x-content-type-options: nosniff
  x-xss-protection: 0
  cache-control: max-age=60
  본문: cached for user

로그인 없이 GET /hello — Accept 헤더만 바꿔서
  Accept (없음)                   → 401
  Accept */*                    → 401
  Accept application/json       → 401
  Accept text/html              → 302 /login
  Accept text/plain             → 302 /login
  Accept application/pdf        → 302 /login
  Accept text/html,*/*;q=0.8    → 302 /login
  X-Requested-With: XMLHttpRequest → 401 (www-authenticate 없음)
```

## ② deny — 401과 403 (3절)

```bash
./gradlew -q secLab -Pscenario=deny
```

보안 헤더 여섯 줄(`x-frame-options` · `x-content-type-options` · `x-xss-protection` · `cache-control` · `pragma` · `expires`)은 ①과 같아서 여기부터 뺐다.

```text
GET /admin (로그인 없이) → 401
  www-authenticate: Basic realm="Realm"
  set-cookie: JSESSIONID=…; Path=/; HttpOnly

GET /admin (user — ROLE_USER) → 403
  본문: {"timestamp":"…","status":403,"error":"Forbidden",…

GET /admin (admin — ROLE_ADMIN) → 200
  본문: admin page for admin

GET /admin (user, 비밀번호 틀림) → 401
  www-authenticate: Basic realm="Realm"
  set-cookie: JSESSIONID=…; Path=/; HttpOnly

GET /public (로그인 없이) → 200
  본문: public (anonymousUser)

GET /admin/users (user — ROLE_USER) → 200
  본문: admin users for user

GET /public (user, 비밀번호 틀림) → 401
  www-authenticate: Basic realm="Realm"
  set-cookie: JSESSIONID=…; Path=/; HttpOnly

GET //hello (user:pw) — 슬래시 두 개 → 401
  www-authenticate: Basic realm="Realm"
  set-cookie: JSESSIONID=…; Path=/; HttpOnly

GET /hello;x=1 (user:pw) — 세미콜론 → 401
  www-authenticate: Basic realm="Realm"
  set-cookie: JSESSIONID=…; Path=/; HttpOnly

GET /admin (로그인 없이, 세션 STATELESS) → 401
  www-authenticate: Basic realm="Realm"
```

### TRACE 로그 (3-1)

```bash
./gradlew -q secLab -Pscenario=trace
```

`Invoking` · `Set` · `Sending` · `Securing` 줄만 골랐다. 대괄호 안의 긴 사용자 정보는 `[…]`로 줄였다.

```text
---- GET /admin (user) ----
Securing GET /admin
Invoking DisableEncodeUrlFilter (1/11)
Invoking WebAsyncManagerIntegrationFilter (2/11)
Invoking SecurityContextHolderFilter (3/11)
Invoking HeaderWriterFilter (4/11)
Invoking LogoutFilter (5/11)
Invoking BasicAuthenticationFilter (6/11)
Set SecurityContextHolder to UsernamePassword…Token […]
Invoking RequestCacheAwareFilter (7/11)
Invoking SecurityContextHolderAwareRequestFilter (8/11)
Invoking AnonymousAuthenticationFilter (9/11)
Invoking ExceptionTranslationFilter (10/11)
Invoking AuthorizationFilter (11/11)
Did not set SecurityContextHolder
  since already authenticated UsernamePassword…Token […]
Sending UsernamePassword…Token […] to access denied handler
  since access is denied
Responding with 403 status code
Securing GET /error
Invoking DisableEncodeUrlFilter (1/11)
Invoking WebAsyncManagerIntegrationFilter (2/11)
Invoking SecurityContextHolderFilter (3/11)
Invoking HeaderWriterFilter (4/11)
Invoking LogoutFilter (5/11)
Invoking BasicAuthenticationFilter (6/11)
Invoking RequestCacheAwareFilter (7/11)
Invoking SecurityContextHolderAwareRequestFilter (8/11)
Invoking AnonymousAuthenticationFilter (9/11)
Invoking ExceptionTranslationFilter (10/11)
Invoking AuthorizationFilter (11/11)
Did not set SecurityContextHolder
  since already authenticated UsernamePassword…Token […]
Secured GET /error
GET /admin (user) → 403
```

## ③ csrf — 로그인했는데 POST가 401 (4절)

```bash
./gradlew -q secLab -Pscenario=csrf
```

```text
POST /orders (user:pw, CSRF 켬) → 401
  www-authenticate: Basic realm="Realm"
  set-cookie: JSESSIONID=…; Path=/; HttpOnly

GET /csrf (user:pw, 쿠키 저장) → 200
  set-cookie: JSESSIONID=…; Path=/; HttpOnly
  본문: X-CSRF-TOKEN=FjnBbB94u-k8UAlLVzS1…

POST /orders (user:pw + 쿠키 + X-CSRF-TOKEN) → 200
  본문: order saved by user

POST /orders (user:pw + X-CSRF-TOKEN, 쿠키 없이) → 401
  www-authenticate: Basic realm="Realm"
  set-cookie: JSESSIONID=…; Path=/; HttpOnly

POST /orders (user:pw, CSRF 켬, /error 는 누구나) → 403
  set-cookie: JSESSIONID=…; Path=/; HttpOnly
  본문: {"timestamp":"…","status":403,"error":"Forbidden",…

POST /orders (user:pw, CSRF 켬, 오류 디스패치만 누구나) → 403
  set-cookie: JSESSIONID=…; Path=/; HttpOnly
  본문: {"timestamp":"…","status":403,"error":"Forbidden",…

GET /error (로그인 없이, 오류 디스패치만 누구나) → 401
  www-authenticate: Basic realm="Realm"
  set-cookie: JSESSIONID=…; Path=/; HttpOnly
  본문: {"timestamp":"…","status":401,"error":"Unauthorize…

GET /error (로그인 없이, /error 는 누구나) → 500
  본문: {"timestamp":"…","status":999,"error":"None"}

폼 로그인(세션 쿠키) + CSRF 켬, /error 는 막힌 채로
POST /login (user/pw + 로그인 화면의 _csrf) → 302
  location: http://127.0.0.1:8096/
  set-cookie: JSESSIONID=…; Path=/; HttpOnly

GET /hello (세션 쿠키) → 200
  본문: hello user

POST /orders (세션 쿠키, CSRF 토큰 없이) → 403
  본문: {"timestamp":"…","status":403,"error":"Forbidden",…

POST /orders (user:pw, CSRF 끔) → 200
  본문: order saved by user
```

### TRACE 로그 — 비밀번호 틀림 (3절)

```bash
./gradlew -q secLab -Pscenario=trace -Pargs=--sec.of=wrong
```

```text
---- GET /admin (user, 비밀번호 틀림) ----
Securing GET /admin
Invoking DisableEncodeUrlFilter (1/11)
Invoking WebAsyncManagerIntegrationFilter (2/11)
Invoking SecurityContextHolderFilter (3/11)
Invoking HeaderWriterFilter (4/11)
Invoking LogoutFilter (5/11)
Invoking BasicAuthenticationFilter (6/11)
Failed to authenticate since password does not match stored value
Securing GET /error
Invoking DisableEncodeUrlFilter (1/11)
Invoking WebAsyncManagerIntegrationFilter (2/11)
Invoking SecurityContextHolderFilter (3/11)
Invoking HeaderWriterFilter (4/11)
Invoking LogoutFilter (5/11)
Invoking BasicAuthenticationFilter (6/11)
Invoking RequestCacheAwareFilter (7/11)
Invoking SecurityContextHolderAwareRequestFilter (8/11)
Invoking AnonymousAuthenticationFilter (9/11)
Invoking ExceptionTranslationFilter (10/11)
Invoking AuthorizationFilter (11/11)
Set SecurityContextHolder to Anonymous…Token […]
Sending Anonymous…Token […] to authentication entry point
  since access is denied
GET /admin (user, 비밀번호 틀림) → 401
```

### TRACE 로그 (4-1)

```bash
./gradlew -q secLab -Pscenario=trace -Pargs=--sec.of=csrf
```

```text
---- POST /orders (user:pw, CSRF 토큰 없이) ----
Securing POST /orders
Invoking DisableEncodeUrlFilter (1/12)
Invoking WebAsyncManagerIntegrationFilter (2/12)
Invoking SecurityContextHolderFilter (3/12)
Invoking HeaderWriterFilter (4/12)
Invoking CsrfFilter (5/12)
Invalid CSRF token found for http://127.0.0.1:8096/orders
Responding with 403 status code
Securing POST /error
Invoking DisableEncodeUrlFilter (1/12)
Invoking WebAsyncManagerIntegrationFilter (2/12)
Invoking SecurityContextHolderFilter (3/12)
Invoking HeaderWriterFilter (4/12)
Invoking CsrfFilter (5/12)
Invoking LogoutFilter (6/12)
Invoking BasicAuthenticationFilter (7/12)
Invoking RequestCacheAwareFilter (8/12)
Invoking SecurityContextHolderAwareRequestFilter (9/12)
Invoking AnonymousAuthenticationFilter (10/12)
Invoking ExceptionTranslationFilter (11/12)
Invoking AuthorizationFilter (12/12)
Set SecurityContextHolder to Anonymous…Token […]
Sending Anonymous…Token […] to authentication entry point
  since access is denied
POST /orders (user:pw) → 401
```

## ④ filter — 내 필터 (5절)

```bash
./gradlew -q secLab -Pscenario=filter
```

```text
GET /hello (user:pw) → 200
  필터가 불린 순서(그때 보인 사용자):
    plain((없음)) once((없음)) chainOnly(user) outside(user) plain(user)

GET /hello (로그인 없이) → 401
  필터가 불린 순서(그때 보인 사용자):
    plain((없음)) once((없음))
    chainOnly((없음)) plain((없음)) chainOnly((없음))

outside 를 보안 체인 앞에(sec.outside=first) · GET /hello (로그인 없이) → 401
  필터가 불린 순서:
    outside((없음)) plain((없음)) once((없음))
    chainOnly((없음)) plain((없음)) chainOnly((없음))
```

### 직접 해 보기 — filter1 (고치기 전)

```bash
./gradlew -q secLab -Pscenario=filter1
```

```text
GET /hello (user:pw) → 200
  필터가 불린 순서(그때 보인 사용자):
    plain((없음)) plain(user)

GET /hello (로그인 없이) → 401
  필터가 불린 순서(그때 보인 사용자):
    plain((없음)) plain((없음))
```

## ⑤ thread · inherit — 지금 사용자와 스레드 (6절)

```bash
./gradlew -q secLab -Pscenario=thread
```

```text
GET /me/async?mode=common (user) — CompletableFuture.supplyAsync → 200
  본문: 요청 exec-1=user
        · 다른 스레드 worker-1=(없음)

GET /me/async?mode=pool (admin) — 직접 만든 풀 → 200
  본문: 요청 exec-2=admin
        · 다른 스레드 work-1=(없음)

GET /me/async?mode=wrapped (admin) — 감싼 실행기 → 200
  본문: 요청 exec-3=admin
        · 다른 스레드 work-wrapped=admin

GET /me/async?mode=wrapped (user) → 200
  본문: 요청 exec-4=user
        · 다른 스레드 work-wrapped=user
```

```bash
./gradlew -q secLab -Pscenario=inherit
```

```text
전략: InheritableThreadLocalSecurityContextHolderStrategy

GET /me/async?mode=pool (admin) — 풀 스레드가 이때 만들어진다 → 200
  본문: 요청 exec-1=admin
        · 다른 스레드 work-1=admin

GET /me/async?mode=pool (user) → 200
  본문: 요청 exec-2=user
        · 다른 스레드 work-1=admin

GET /me/async?mode=pool (로그인 없이 → 401이어야) → 401
  www-authenticate: Basic realm="Realm"
  set-cookie: JSESSIONID=…; Path=/; HttpOnly

GET /me/async?mode=common (admin) — 공용 풀(supplyAsync) → 200
  본문: 요청 exec-4=admin
        · 다른 스레드 worker-1=admin

GET /me/async?mode=common (user) → 200
  본문: 요청 exec-5=user
        · 다른 스레드 worker-1=admin
```

## ⑥ hash — bcrypt 비용 (7절)

```bash
./gradlew -q secLab -Pscenario=hash
```

다섯 번 돌렸다(스레드별 · 폼 로그인 · 없는 사용자 줄은 지금 코드로 두 번). 아래는 지금 코드의 첫 번째이고, 범위는 concept 7절에 있다.

```text
bcrypt 한 번 대조(matches)에 걸린 시간 — 비용마다 예열 5번 뒤 20번의 중앙값
  비용  4:    1.23 ms   (해시 앞부분 $2a$04$)
  비용  8:   16.48 ms   (해시 앞부분 $2a$08$)
  비용 10:   65.22 ms   (해시 앞부분 $2a$10$)
  비용 12:  261.01 ms   (해시 앞부분 $2a$12$)

HTTP 없이 bcrypt(비용 10) matches 만 — 스레드 수별 5초 동안
  스레드  1: 초당  15.4번 (한 번 64.9 ms)
  스레드  2: 초당  30.8번 (한 번 64.9 ms)
  스레드  4: 초당  59.8번 (한 번 66.9 ms)
  스레드  8: 초당  92.8번 (한 번 86.2 ms)
  스레드 16: 초당  93.2번 (한 번 171.7 ms)

폼 로그인(비용 10): POST /login → 302 (대조 1번)
  그 뒤 세션 쿠키로 GET /hello 50번 → 200, 평균 2.15 ms (대조 0번)

비용 10 · 라운드 1: Basic 50번 평균  68.60 ms (대조 50번)
비용 10 · 라운드 2: Basic 50번 평균  68.07 ms (대조 50번)
비용 10 · 라운드 3: Basic 50번 평균  67.92 ms (대조 50번)
비용 10: nobody:pw × 20 → 401, 대조 20번
비용 10: user:wrong × 20 → 401, 대조 20번
비용 10 · 라운드 1: 동시 16 · 400번 4.56초 → 초당 88건
비용 10 · 라운드 2: 동시 16 · 400번 4.53초 → 초당 88건
비용 10 · 라운드 3: 동시 16 · 400번 4.49초 → 초당 89건
비용  4 · 라운드 1: Basic 50번 평균   1.90 ms (대조 50번)
비용  4 · 라운드 2: Basic 50번 평균   1.92 ms (대조 50번)
비용  4 · 라운드 3: Basic 50번 평균   1.87 ms (대조 50번)
비용  4 · 라운드 1: 동시 16 · 400번 0.12초 → 초당 3214건
비용  4 · 라운드 2: 동시 16 · 400번 0.12초 → 초당 3255건
비용  4 · 라운드 3: 동시 16 · 400번 0.14초 → 초당 2809건
```

## 정리

- 서버는 시나리오가 끝나면 내려간다. 남아 있으면 `lsof -nP -iTCP:8096 -sTCP:LISTEN`으로 pid를 확인해 그 프로세스만 끈다.
- 만든 파일은 없다(로그는 화면에만).
