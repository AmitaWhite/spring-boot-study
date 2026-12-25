# JWT로 로그인할 때 — 런북

[concept.md](concept.md)의 실험을 돌리는 절차와, 2026-12-25 오전(10:31 ~ 10:43)에 이 맥에서 얻은 출력이다. 시나리오마다 명령을 2번 돌렸다. 아래는 1번째 출력이다. 2번째는 실행 시각 · 토큰 안의 시각 · 무작위 `jti`(와 그것이 든 줄), `sign`의 서버 로그 시각 · PID 말고는 글자까지 같았다(`diff`로 확인). 검토를 반영하며 `sign` (1)의 끝 두 줄과 `exp` (5)를 더해 10:42에 다시 돌렸다.

## 목차

- [준비](#준비)
- [명령과 옵션](#명령과-옵션)
- [① 토큰을 풀어 보기 — see](#-토큰을-풀어-보기--see)
- [② 서명 — sign](#-서명--sign)
- [③ 만료와 시계 — exp](#-만료와-시계--exp)
- [④ 로그아웃 뒤 — logout](#-로그아웃-뒤--logout)
- [⑤ 헤더와 쿠키 — where](#-헤더와-쿠키--where)
- [⑥ curl로 직접 — serve](#-curl로-직접--serve)
- [단서 — 확인한 것과 소스 · 추론](#단서--확인한-것과-소스--추론)

## 준비

- 새 의존성: `spring-boot-starter-oauth2-resource-server`(Spring Boot 3.5.15가 버전을 정한다)를 소스 세트 `jwt`(`src/jwt`)에만 넣었다. 2026-12-25에 처음 한 번 받은 jar는 여섯이다: `spring-boot-starter-oauth2-resource-server-3.5.15` · `spring-security-oauth2-resource-server-6.5.11` · `spring-security-oauth2-core-6.5.11` · `spring-security-oauth2-jose-6.5.11` · `nimbus-jose-jwt-9.37.4` · `jcip-annotations-1.0-1`. web · security 스타터는 다른 소스 세트가 받아 둔 것이다. 그 뒤 실행은 모두 Gradle `--offline`으로 했다.
- 레포 앱(`DemoApplication`)과 기본 `./gradlew test`에는 들어가지 않는다.
- 서버가 필요한 시나리오(`sign` · `logout` · `where`)는 `127.0.0.1:18320`에 실험 앱을 띄웠다가 끝나면 내린다. 맥의 8080은 건드리지 않는다. `see` · `exp`는 서버 없이 디코더를 직접 부른다.
- 비밀 키는 실험용으로 `JwtApp.SECRET`에 박아 두었다(34바이트). 실제 앱에서 이렇게 하지 않는다.
- 명령은 레포 루트(`build.gradle`이 있는 곳)에서 친다. Gradle은 JDK 17로 띄우고, 실험 코드는 툴체인 JDK 21로 빌드된다(레포 규칙). fish · zsh 모두에서 도는 `env` 형태다.

```bash
env JAVA_HOME=$HOME/.sdkman/candidates/java/17.0.18-amzn \
  ./gradlew -q jwtLab -Pscenario=see
```

`JAVA_HOME`은 이 맥의 sdkman 경로다. 자기 JDK 17 경로로 바꿔 쓴다. 아래에서는 짧게 `./gradlew -q jwtLab ...`으로 적는다.

## 명령과 옵션

```bash
./gradlew -q jwtLab -Pscenario=see      # 2절 토큰을 키 없이 풀기
./gradlew -q jwtLab -Pscenario=sign     # 3절 고친 토큰 · alg none · 짧은 키
./gradlew -q jwtLab -Pscenario=exp      # 4절 exp · nbf · iat 경계
./gradlew -q jwtLab -Pscenario=logout   # 5절 로그아웃 · 권한 · 막을 목록
./gradlew -q jwtLab -Pscenario=where    # 6절 헤더와 쿠키, CSRF
./gradlew -q jwtLab -Pscenario=serve -Pargs='--jwt.cookie=true'  # ⑥
```

| 실험 앱 주소             | 하는 일                                                                            |
| ------------------------ | ---------------------------------------------------------------------------------- |
| `POST /api/login?user=`  | 토큰 발급. `role`은 저장소(`JwtApp.ROLES`, 없으면 `USER`), 수명 15분, `jti`는 UUID |
| `GET /api/me`            | 로그인한 사람과 권한                                                               |
| `GET /api/admin`         | `ROLE_ADMIN`만                                                                     |
| `POST /api/logout`       | `jti`를 막을 목록에 넣는다. `jwt.deny=false`면 아무도 그 목록을 보지 않는다        |
| `POST /api/demote?user=` | 저장소에서 그 사람의 권한을 `USER`로 내린다                                        |
| `POST /api/transfer`     | 돈을 옮기는 척(CSRF 실험)                                                          |

권한은 토큰의 `role` 클레임을 `ROLE_` 접두어로 읽는다(`JwtGrantedAuthoritiesConverter`). 세션은 만들지 않는다(`STATELESS`). CSRF는 켜 두고 `/api/login`만 뺐다.

## ① 토큰을 풀어 보기 — see

발급 시각을 2026-12-25 00:00 UTC로 고정해 두어, 토큰 글자까지 매번 같다.

```text
# 실행 2026-12-25 10:31:23 · scenario=see
## (1) 발급한 토큰 (201자, 76자씩 끊어 찍음)
eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJraW0iLCJyb2xlIjoiVVNFUiIsImV4cCI6MTc5ODE1Nzc
wMCwiaWF0IjoxNzk4MTU2ODAwLCJqdGkiOiJhMWIyYzMiLCJlbWFpbCI6ImtpbUBleGFtcGxlLmN
vbSJ9.a6MCqdEthWxg3ZUYEQh_sqGf9J1TRc1rYDJ2GLc6Slk
## (2) 점(.)으로 나눈 세 조각의 길이: 20 · 136 · 43
## (3) 키 없이 Base64URL 로 풀면
header : {"alg":"HS256"}
payload: {"sub":"kim","role":"USER","exp":1798157700,"iat":1798156800
         ,"jti":"a1b2c3","email":"kim@example.com"}
서명   : 32바이트 (글자가 아니라 HMAC-SHA256 값)
```

## ② 서명 — sign

(1)은 디코더를 직접 부른다. 끝 두 줄은 `alg none`을 HS512만 받는 디코더에, HS384로 서명한 토큰(48바이트 키)을 HS256 디코더에 넣은 것이다. (2)는 같은 네 토큰을 서버에 보낸다. (3)은 키 길이마다 발급하고, 발급이 됐으면 그 토큰을, 안 됐으면 34바이트 키로 만든 원래 토큰을 같은 짧은 키로 검증한다.

(4)의 서버 로그는 스택 프레임 줄을 줄이고 76칸에서 끊었다. 나머지는 원본 그대로다.

```text
# 실행 2026-12-25 10:42:28 · scenario=sign
## (1) 디코더를 직접 부르면
원래 토큰 -> 통과 role=USER
고친 payload: {"sub":"kim","role":"ADMIN","exp":1798163848,"iat":1798162948,
    "jti":"03ee84ce-62bd-4a33-b6cd-8c3088b8d13b"}
role 고침 -> BadJwtException
  An error occurred while attempting to decode the Jwt: Signed JWT rejected:
     Invalid signature
alg none -> BadJwtException
  Unsupported algorithm of none
다른 키 -> BadJwtException
  An error occurred while attempting to decode the Jwt: Signed JWT rejected:
     Invalid signature
alg none (HS512 디코더) -> BadJwtException
  Unsupported algorithm of none
HS384 토큰 (HS256 디코더) -> BadJwtException
  An error occurred while attempting to decode the Jwt: Signed JWT rejected:
     Another algorithm expected, or no matching key(s) found
## (2) 서버에 보내면 (GET /api/me, Authorization: Bearer)
원래 토큰 -> 200 kim [ROLE_USER]
role 고침 -> 401
  WWW-Authenticate: Bearer error="invalid_token", error_description="An erro
    r occurred while attempting to decode the Jwt: Signed JWT rejected: Inva
    lid signature", error_uri="https://tools.ietf.org/html/rfc6750#section-3
    .1"
alg none -> 401
  WWW-Authenticate: Bearer error="invalid_token", error_description="Unsuppo
    rted algorithm of none", error_uri="https://tools.ietf.org/html/rfc6750#
    section-3.1"
다른 키 -> 401
  WWW-Authenticate: Bearer error="invalid_token", error_description="An erro
    r occurred while attempting to decode the Jwt: Signed JWT rejected: Inva
    lid signature", error_uri="https://tools.ietf.org/html/rfc6750#section-3
    .1"
## (3) 키가 짧으면 (HS256 은 256비트 = 32바이트 이상)
16바이트 키로 발급 -> JwtEncodingException: An error occurred while attempti
    ng to encode the Jwt: Failed to create a JWS Signer -> The secret length
     must be at least 256 bits
16바이트 키로 검증 -> JwtException: An error occurred while attempting to de
    code the Jwt: The secret length must be at least 256 bits
31바이트 키로 발급 -> JwtEncodingException: An error occurred while attempti
    ng to encode the Jwt: Failed to create a JWS Signer -> The secret length
     must be at least 256 bits
31바이트 키로 검증 -> JwtException: An error occurred while attempting to de
    code the Jwt: The secret length must be at least 256 bits
32바이트 키로 발급 -> 발급 성공
32바이트 키로 검증 -> 통과
## (4) 검증 키가 16바이트인 서버에 보내면 (jwt.short=true)
서버 시작 -> 예외 없이 떴다
2026-12-25T10:42:31.163+09:00 ERROR … [dispatcherServlet] : Servlet.service(
    ) for servlet [dispatcherServlet] in context with path [] threw exceptio
    n
org.springframework.security.authentication.AuthenticationServiceException:
    An error occurred while attempting to decode the Jwt: The secret length
    must be at least 256 bits
    (스택 프레임 69줄 줄임)
Caused by: org.springframework.security.oauth2.jwt.JwtException: An error oc
    curred while attempting to decode the Jwt: The secret length must be at
    least 256 bits
    (스택 프레임 4줄 줄임)
Caused by: com.nimbusds.jose.KeyLengthException: The secret length must be a
    t least 256 bits
    (스택 프레임 8줄 줄임)
원래 토큰 GET /api/me -> 401
  WWW-Authenticate: Bearer
```

## ③ 만료와 시계 — exp

(1) ~ (4)의 "지금"은 토큰마다 새로 잰다. (5)는 `exp`를 초 단위로 맞춘 시각 T로 두고, 검증기의 시계를 `Clock.fixed(T + s초)`로 고정했다(`setClock`). 예외 메시지의 `…Z`는 UTC다. `exp`를 옮길 때 `iat`도 같이 옮긴다(`iat = exp - 15분`). `exp`가 `iat`보다 앞이면 `NimbusJwtEncoder`가 `IllegalArgumentException: expiresAt must be after issuedAt`으로 발급을 거부했다(처음 짠 코드에서 실제로 만났다).

```text
# 실행 2026-12-25 10:42:32 · scenario=exp
## (1) exp = 지금 + d초 인 토큰을 기본 디코더로
exp +5s -> 통과 role=USER
exp -1s -> 통과 role=USER
exp -30s -> 통과 role=USER
exp -55s -> 통과 role=USER
exp -65s -> JwtValidationException
  An error occurred while attempting to decode the Jwt: Jwt expired at 2026-
    12-25T01:41:28Z
exp -90s -> JwtValidationException
  An error occurred while attempting to decode the Jwt: Jwt expired at 2026-
    12-25T01:41:03Z
exp -3600s -> JwtValidationException
  An error occurred while attempting to decode the Jwt: Jwt expired at 2026-
    12-25T00:42:33Z
## (2) nbf = 지금 + d초 (발급 서버의 시계가 d초 앞섰다)
nbf +30s -> 통과 role=USER
nbf +55s -> 통과 role=USER
nbf +65s -> JwtValidationException
  An error occurred while attempting to decode the Jwt: Jwt used before 2026
    -12-25T01:43:38Z
nbf +120s -> JwtValidationException
  An error occurred while attempting to decode the Jwt: Jwt used before 2026
    -12-25T01:44:33Z
## (3) iat = 지금 + 1시간 (nbf 없음) — iat 는 보나
iat +3600s -> 통과 role=USER
## (4) 허용 시간을 0 으로 (new JwtTimestampValidator(Duration.ZERO))
exp +2s -> 통과 role=USER
exp -1s -> JwtValidationException
  An error occurred while attempting to decode the Jwt: Jwt expired at 2026-
    12-25T01:42:32Z
## (5) 시계를 고정하고 경계를 1초씩 (exp = T, 검증 시계 = T + s초)
T+59s -> 통과 role=USER
T+60s -> 통과 role=USER
T+61s -> JwtValidationException
  An error occurred while attempting to decode the Jwt: Jwt expired at 2026-
    12-25T01:42:33Z
```

## ④ 로그아웃 뒤 — logout

(1) · (2)는 `jwt.deny=false`인 서버, (3)은 서버를 내리고 `jwt.deny=true`로 다시 띄운 뒤다.

```text
# 실행 2026-12-25 10:31:32 · scenario=logout
## (1) 로그아웃 API 뒤에 같은 토큰으로 (jwt.deny=false)
GET  /api/me      -> 200 kim [ROLE_USER]
POST /api/logout  -> 200 bye kim
GET  /api/me      -> 200 kim [ROLE_USER]
## (2) 권한을 내린 뒤 옛 토큰으로
lee 토큰 payload: {"sub":"lee","role":"ADMIN","exp":1798163194,"iat":1798162
    294,"jti":"c14bdbce-5ce9-47cd-98c4-fb60a271796a"}
GET  /api/admin   -> 200 admin page for lee
POST /api/demote  -> 200 lee -> USER
저장소의 lee 권한: USER
GET  /api/admin   -> 200 admin page for lee
새 토큰 /api/admin -> 403
  WWW-Authenticate: Bearer error="insufficient_scope", error_description="Th
    e request requires higher privileges than provided by the access token."
    , error_uri="https://tools.ietf.org/html/rfc6750#section-3.1"
## (3) 막을 목록(jti)을 켜면 (jwt.deny=true)
GET  /api/me      -> 200 kim [ROLE_USER]
POST /api/logout  -> 200 bye kim
GET  /api/me      -> 401
  WWW-Authenticate: Bearer error="invalid_token", error_description="An erro
    r occurred while attempting to decode the Jwt: logged out jti", error_ur
    i="https://tools.ietf.org/html/rfc6750#section-3.1"
새 토큰 /api/me   -> 200 kim [ROLE_USER]
막을 목록 크기: 1 (서버 메모리 — 서버가 둘이면 따로 논다)
```

## ⑤ 헤더와 쿠키 — where

쿠키는 `Cookie: AT=<토큰>` 헤더를 직접 붙여 보냈다(브라우저 아님). (2)의 resolver는 쿠키만 읽는다.

```text
# 실행 2026-12-25 10:31:36 · scenario=where
## (1) 기본 설정 — 토큰을 어디서 읽나
헤더 GET  /api/me       -> 200 kim [ROLE_USER]
쿠키 GET  /api/me       -> 401
  WWW-Authenticate: Bearer
헤더 POST /api/transfer -> 200 transferred by kim
## (2) 쿠키에서 읽도록 바꾸면 (jwt.cookie=true, bearerTokenResolver)
쿠키 GET  /api/me       -> 200 kim [ROLE_USER]
헤더 GET  /api/me       -> 401
  WWW-Authenticate: Bearer
쿠키 POST /api/transfer -> 200 transferred by kim
  (위 POST 는 CSRF 토큰 없이 보냈다)
```

## ⑥ curl로 직접 — serve

6절 체크리스트의 curl 한 줄을 실제로 보낸 것이다. 터미널 둘을 쓴다. 하나에서 쿠키 모드 서버를 띄운다. `serve`는 서버를 띄우고 `kim`의 토큰을 찍은 뒤 `--jwt.wait` 초(기본 60) 동안 기다렸다가 내린다.

```bash
./gradlew -q jwtLab -Pscenario=serve -Pargs='--jwt.cookie=true --jwt.wait=25'
```

```text
# 실행 2026-12-25 10:42:47 · scenario=serve
서버 http://127.0.0.1:18320 [--jwt.cookie=true] · 25초 뒤 내린다
TOKEN=eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJra…
```

(토큰은 40자에서 줄였다.) 다른 터미널에서 찍힌 토큰을 `TOKEN`에 넣고 보낸다. fish면 `set TOKEN 'ey…'`, zsh · bash면 `TOKEN='ey…'`.

```text
# 실행 2026-12-25 10:42:49 · curl
$ curl -s -i -X POST -b "AT=$TOKEN" http://127.0.0.1:18320/api/transfer
HTTP/1.1 200
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: text/plain;charset=UTF-8
Content-Length: 18
Date: Fri, 25 Dec 2026 01:42:49 GMT

transferred by kim
$ curl -s -i -X POST http://127.0.0.1:18320/api/transfer
HTTP/1.1 401
Set-Cookie: JSESSIONID=06472B6F3B5C634F952281EA1F93955A; Path=/; HttpOnly
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
WWW-Authenticate: Bearer
Content-Length: 0
Date: Fri, 25 Dec 2026 01:42:49 GMT
```

CSRF 토큰 없이 쿠키만 보낸 POST가 200이었다. 쿠키 없이 보내면 맨 `Bearer` 401이었다. 401 응답에 `JSESSIONID`가 붙은 까닭은 이 노트에서 따지지 않았다(`STATELESS`인데도 붙었다).

## 단서 — 확인한 것과 소스 · 추론

소스 jar는 받지 않았다. 아래 "바이트코드"는 받은 jar를 `javap -c -p -l`로 읽은 호출 순서와 줄 번호(LineNumberTable)다.

| 무엇                                                                 | 어떻게 알았나                                                                                                                                                                                                                                                                                                                                                                                                                                                                                         |
| -------------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| 기본 허용 시간 60초                                                  | **바이트코드.** spring-security-oauth2-jose 6.5.11 `JwtTimestampValidator` 정적 초기화(53행): `Duration.of(60, ChronoUnit.SECONDS)` → `DEFAULT_MAX_CLOCK_SKEW`. 실측 ③ (1) · (2): 55초 통과, 65초 거절                                                                                                                                                                                                                                                                                                |
| 만료 판정식                                                          | **바이트코드.** 같은 클래스 `validate`(73 ~ 78행): `getExpiresAt()` → `Instant.now(clock)` → `minus(clockSkew)` → `isAfter`. `nbf`는 81 ~ 85행에서 같은 모양(`plus`로 비교). 실측 ③ (4): 허용 0이면 -1초부터 거절. 비교가 엄격해 딱 60초는 통과 — 실측 ③ (5)                                                                                                                                                                                                                                          |
| 기본 검증기 목록                                                     | **바이트코드.** `JwtValidators.createDefault()`: `JwtTimestampValidator`와 `X509CertificateThumbprintValidator`를 `DelegatingOAuth2TokenValidator`로 묶는다. `iat` 검사는 없다 — 실측 ③ (3)                                                                                                                                                                                                                                                                                                           |
| `alg none` 거절                                                      | **바이트코드.** spring-security-oauth2-jose 6.5.11 `NimbusJwtDecoder.decode`(137 ~ 140행): `parse` → `instanceof PlainJWT`면 알고리즘 설정 · 서명 검증 전에 `BadJwtException("Unsupported algorithm of " + alg)`. 실측 ② (1): HS256 디코더 · HS512 디코더 모두 같은 메시지. `macAlgorithm`이 막는 것은 다른 알고리즘 서명(HS384 토큰 → `Another algorithm expected, or no matching key(s) found`). 헤더의 `alg`로 알고리즘을 고르는 직접 짠 코드는 **추론**(재지 않았다)                              |
| 짧은 키는 디코더를 만들 때가 아니라 첫 검증에서 실패한다             | 실측 ② (3): `JwtApp.decoder(k)`는 예외 없이 만들어졌고 `decode`에서 `JwtException`. 실측 ② (4): 그런 서버도 예외 없이 떴고, 요청마다 `AuthenticationServiceException` 스택이 ERROR로 찍히며 클라이언트는 `error` 없는 401을 받았다. 예외가 필터 밖으로 나가 `/error`로 다시 보내지고, 인증 없는 `/error`가 401이 됐다고 본다(**추론** — 맨 `Bearer` 헤더가 근거). `BearerTokenAuthenticationEntryPoint`는 예외가 `OAuth2AuthenticationException`일 때만 `error`를 넣는다(사실 검토자 바이트코드 확인) |
| Bearer 토큰 요청은 CSRF에서 빠진다                                   | **바이트코드.** spring-security-config 6.5.11 `OAuth2ResourceServerConfigurer.init`(269 ~ 277행) → `registerDefaultCsrfOverride`(350 ~ 354행): `CsrfConfigurer.ignoringRequestMatchers(this.requestMatcher)`                                                                                                                                                                                                                                                                                          |
| 그 판단에 내가 넣은 resolver를 쓴다                                  | **바이트코드.** 같은 클래스 `configure`(281 ~ 283행): `getBearerTokenResolver()` → `BearerTokenRequestMatcher.setBearerTokenResolver`. 실측 ⑤ (2): 쿠키 resolver에서 CSRF 토큰 없는 POST가 200                                                                                                                                                                                                                                                                                                        |
| 기본 resolver는 헤더만 본다                                          | 실측 ⑤ (1): 쿠키 요청이 401. `DefaultBearerTokenResolver`에는 쿼리 문자열 · 폼 본문에서 읽는 설정(`setAllowUriQueryParameter` · `setAllowFormEncodedBodyParameter`)이 따로 있다(`javap -p`, 기본값은 재지 않았다)                                                                                                                                                                                                                                                                                     |
| 다른 출처 페이지의 POST에 쿠키가 따라온다                            | **추론.** 브라우저로 재지 않았다. 쿠키의 `SameSite` 값과 브라우저 기본값에 따라 다르다                                                                                                                                                                                                                                                                                                                                                                                                                |
| `localStorage` · `HttpOnly`의 성질                                   | **문서.** MDN Web Storage API · `Set-Cookie`(HttpOnly), OWASP HTML5 Security Cheat Sheet(Local Storage), OWASP JSON Web Token Cheat Sheet for Java(Token Sidejacking · 저장 위치)                                                                                                                                                                                                                                                                                                                     |
| 막을 목록을 서버 둘이 공유해야 한다 · 저장소 장애가 인증 장애가 된다 | **추론.** 실험은 서버 하나의 메모리 집합이었다                                                                                                                                                                                                                                                                                                                                                                                                                                                        |
