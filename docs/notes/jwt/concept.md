# JWT로 로그인할 때 — 다 보이는 토큰 · 서명 · 만료 · 로그아웃 · 탈취

> **실무 노트** — 로그인 뒤에 받는 JWT 한 줄이 **무엇을 지키고 무엇을 못 지키는지** 잰다. 부모는 [Security 필터 체인 노트](../security-chain/concept.md)다. 그 노트가 세션 쿠키 · CSRF · 401과 403을 다뤘고, 이 노트는 세션 대신 토큰을 들고 다닐 때 생기는 일만 본다. 1년 차 추천 경로에는 없다. JWT로 인증하는 API를 만들거나, 그런 코드를 리뷰하거나, "로그아웃했는데 왜 돼요?"라는 질문을 받았을 때 본다.

토큰을 받아 jwt.io 같은 곳에 붙여 보니 이름 · 권한 · 이메일이 다 읽힌다. 비밀 키도 안 넣었는데. 암호화가 안 된 걸까?
그럼 누가 가운데 조각의 `"USER"`를 `"ADMIN"`으로 고쳐 보내면 관리자가 될까?
만료 시각이 지난 토큰을 보냈는데 통과했다. 버그일까?
사용자가 로그아웃 버튼을 눌렀다. 그 토큰을 누가 복사해 두었다면, 로그아웃 뒤에도 쓸 수 있을까?
토큰은 브라우저 어디에 두어야 하나? `localStorage`와 쿠키 중 무엇이 더 안전할까?

모두 **"서버는 토큰만 보고 믿는다"** 는 한 가지 성질에서 나온다. 이 노트는 Spring Security의 리소스 서버(토큰을 받아 검증하는 쪽, [RFC 6749 1.1절](https://www.rfc-editor.org/rfc/rfc6749#section-1.1)) 설정으로 토큰을 직접 만들고, 고치고, 묵혀서 보내 본다.

실무와의 거리: 셋은 JWT를 쓰는 API에서 1년 차가 바로 만난다. 토큰에 무엇을 넣으면 안 되는지(2절), 만료가 정확히 언제 걸리는지(4절), 로그아웃 · 권한 회수가 언제 반영되는지(5절). 6절의 "어디에 두나"는 프런트엔드와 정할 때 물을 것을 준다.

절차와 원본 출력은 [runbook.md](runbook.md), 실험 코드는 [`src/jwt`](../../../src/jwt/java/com/example/demo/notes/jwt/README.md).

예제는 하나다. 실험 앱 `JwtApp`(레포 앱과 따로 `127.0.0.1:18320`에 뜨는 리소스 서버)이 사용자 `kim`(권한 `USER`)에게 HS256 토큰을 발급하고, 그 토큰을 풀어 보고, 고치고 · 묵혀서 디코더와 `GET /api/me`(로그인한 사람과 권한을 돌려주는 주소)에 넣는다. 5절에서 관리자 `lee`가, 6절에서 토큰을 담는 쿠키 `AT`와 `POST /api/transfer`가 더해진다. 2절 · 4절은 서버를 띄우지 않는다.

> **먼저 읽으면 좋은 것**
>
> - [Security 필터 체인 노트 3절](../security-chain/concept.md#3-401과-403--누구냐-들어가도-되냐) **(가장 중요)** — 401(누구냐)과 403(들어가도 되냐). 이 노트의 거절은 모두 그 둘 중 하나다
> - [같은 노트 4-3절](../security-chain/concept.md#4-3-csrf는-언제-필요한가) — 브라우저가 알아서 붙이는 인증 정보와 CSRF. [6절 토큰을 어디에 두나](#6-토큰을-어디에-두나)가 그 표의 "쿠키에 담은 토큰" 칸을 잰다
> - [같은 노트 6절](../security-chain/concept.md#6-지금-사용자는-스레드에-산다) — "지금 사용자"를 담는 곳. 토큰을 검증한 결과도 같은 곳에 들어간다

환경: MacBook Pro 2018(Intel i5-8259U, 4코어 8스레드, RAM 8GB) · macOS 15.8.3 · Spring Boot 3.5.15 · Spring Security 6.5.11 · nimbus-jose-jwt 9.37.4(Spring Security가 JWT를 만들고 검증할 때 쓰는 라이브러리) · JDK 21(Corretto 21.0.10). 실험 서버는 `127.0.0.1:18320`에 띄웠다. 2026-12-25에 쟀다. 시나리오마다 명령을 **2번** 돌렸고, 실행 시각 · 토큰 안의 시각 · 무작위 토큰 번호(`jti`) 말고는 출력이 글자까지 같았다(`sign`은 서버 로그 줄의 시각 · PID도 달랐다). "답 펼치기"의 출력은 runbook의 원본에서 줄여 옮겼고, 줄인 곳은 `…`이나 괄호로 표시했다.

## 목차

1. [먼저 적어 보기](#1-먼저-적어-보기)
2. [토큰 안은 누가 읽나](#2-토큰-안은-누가-읽나)
3. [서명이 지키는 것](#3-서명이-지키는-것)
4. [만료 시각이 지나면 — 시계](#4-만료-시각이-지나면--시계)
5. [로그아웃하면 토큰은](#5-로그아웃하면-토큰은)
6. [토큰을 어디에 두나](#6-토큰을-어디에-두나)
7. [할 수 있다 · PR에서 물어볼 것](#7-할-수-있다--pr에서-물어볼-것)
8. [핵심 정리 · 지금은 건너뛰어도 되는 것](#8-핵심-정리--지금은-건너뛰어도-되는-것)

---

## 1. 먼저 적어 보기

읽기 전에 아래 질문에 답을 적는다. 단어 하나여도 된다. 답은 각 절의 결과에 있고, [8절 핵심 정리](#8-핵심-정리--지금은-건너뛰어도-되는-것)에서 한 번에 맞춰 본다.

1. 비밀 키로 서명한 JWT의 가운데 조각을 키 없이 풀 수 있을까? (2절)
2. 가운데 조각의 `"role":"USER"`를 `"ADMIN"`으로 고쳐 보내면 서버는 몇 번 상태 코드를 줄까? 서명 칸을 비우고 `alg`를 `none`으로 바꾸면? (3절)
3. HS256 비밀 키로 16바이트짜리 문자열을 쓰면 어떻게 될까? (3-1절)
4. 만료 시각이 30초 지난 토큰은 통과할까? 90초 지난 토큰은? (4절)
5. 로그아웃 API를 부른 뒤 같은 토큰으로 `GET /api/me`를 보내면? 관리자 권한을 회수한 뒤 옛 토큰으로 관리자 API를 부르면? (5절)
6. 토큰을 쿠키에 담아 보내도록 바꾸면, Spring Security의 CSRF 보호는 그 POST를 막을까? (6절)

---

## 2. 토큰 안은 누가 읽나

낱말 넷을 먼저 정한다.

- **JWT(JSON Web Token)**: 점(`.`) 둘로 나뉜 문자열 한 줄이다. `헤더.페이로드.서명`. 표준은 [RFC 7519](https://www.rfc-editor.org/rfc/rfc7519#section-3)다.
- **클레임(claim)**: 페이로드에 든 "이 토큰이 주장하는 것" 하나하나다. `sub`(누구), `exp`(만료 시각), `iat`(발급 시각), `jti`(토큰 고유 번호)는 표준 이름이고([RFC 7519 4.1절](https://www.rfc-editor.org/rfc/rfc7519#section-4.1)), `role` 같은 것은 앱이 정한다. 시각은 1970-01-01 UTC부터 흐른 **초**로 적는다.
- **Base64URL**: 바이트를 URL에 넣어도 안전한 글자로 바꾸는 인코딩이다([RFC 7515 2절](https://www.rfc-editor.org/rfc/rfc7515#section-2) "Base64url Encoding"). **인코딩은 암호화가 아니다.** 키 없이 누구나 되돌린다.
- **HS256**: 비밀 키 하나로 HMAC-SHA256 서명을 만드는 알고리즘이다([RFC 7518 3.2절](https://www.rfc-editor.org/rfc/rfc7518#section-3.2)). 같은 키로 만들고 같은 키로 검증한다. 서명은 "이 내용을 키를 가진 쪽이 만들었다"는 표시이지, 내용을 가리지 않는다.

**실험 준비.** 실험은 34바이트 비밀 키로 HS256 토큰을 하나 만든다. 클레임에는 `sub=kim`, `role=USER`, 그리고 일부러 `email`을 넣었다. 출력이 매번 같도록 발급 시각은 2026-12-25 00:00 UTC로 고정했다(수명 15분, `jti`도 `a1b2c3`로 고정). 그다음 세 조각을 **키 없이** Base64URL로만 풀어 본다. 서버는 띄우지 않는다.

**출력 읽는 법.** 첫 줄 `# 실행 <시각> · scenario=see`는 실행 시각과 시나리오다. `## (1)`처럼 `##`로 시작하는 줄은 프로그램이 찍는 단계 제목이고, 번호는 runbook 출력의 (1) · (2)와 같다. 긴 줄은 끊어 찍는다. 토큰은 76자씩, `payload:`는 60자에서 끊어 다음 줄을 들여 쓴다. 노트는 그 자리에서 볼 단계만 옮기고, 줄인 곳은 `…`이나 괄호로 적는다.

> **예측.** 세 조각 중 사람이 읽을 수 있는 글자로 풀리는 것은 몇 개일까? 이메일은 보일까?

```bash
# 루트 build.gradle · jwtLab → JwtLab.java · see()
./gradlew -q jwtLab -Pscenario=see
```

<details>
<summary>답 펼치기</summary>

```text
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

헤더와 페이로드 둘이 그대로 읽혔다. 이메일도 보인다. 서명만 글자가 아닌 32바이트 값이었다. 토큰 전체는 201자였다(runbook ① 토큰을 풀어 보기 — see).

</details>

**토큰은 봉투가 아니라 엽서다.** 누가 썼는지는 서명으로 증명하지만, 내용은 오가는 길의 누구나 읽는다([OWASP JSON Web Token Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/JSON_Web_Token_Cheat_Sheet.html#signed-jwts-are-not-confidential)). 브라우저 개발자 도구, 프록시 로그, 에러 리포트에 붙은 요청 헤더, 사용자가 복사해 붙인 jwt.io. 그러니 페이로드에는 **읽혀도 괜찮은 것만** 넣는다.

| 넣어도 되는 것                     | 넣지 않는 것                                               |
| ---------------------------------- | ---------------------------------------------------------- |
| 사용자 번호(`sub`), 권한 이름      | 비밀번호 · 비밀번호 해시                                   |
| 만료 · 발급 시각, 토큰 번호(`jti`) | 주민번호 · 전화번호 · 주소 같은 개인정보                   |
| 화면에 이미 보이는 닉네임 정도     | 내부 시스템 주소, DB 키 구조를 드러내는 값, 다른 서비스 키 |

내용까지 가려야 한다면 서명 대신 암호화하는 형식(JWE, [RFC 7516](https://www.rfc-editor.org/rfc/rfc7516))이 따로 있다. 이 노트는 재지 않았다. 대부분은 "가릴 것을 넣지 않는다"로 푼다.

> **해 볼 것.** 브라우저에서 쓰고 있는 아무 서비스의 개발자 도구 → 네트워크 탭에서 `Authorization: Bearer ey…` 헤더를 찾는다. 없으면(세션 쿠키를 쓰는 서비스가 많다) 위 답 펼치기 (1)의 토큰을 쓴다(runbook ① 토큰을 풀어 보기 — see에도 있다). 76자마다 줄이 끊겨 있으니 이어 붙인다. 가운데 조각을 `echo '<조각>' | base64 -d`로 푼다. 조각 길이가 4의 배수가 아니면 macOS의 `base64 -d`는 **경고 없이** 끝 몇 글자를 버린다(초보 검토자가 확인). 출력이 `}`로 끝나지 않으면 뒤에 `=`를 한두 개 붙여 다시 푼다. 무엇이 들어 있는지 본다.

---

## 3. 서명이 지키는 것

내용이 다 보이면 고칠 수도 있다. 서명이 막는 것은 바로 이것이다. 서버는 받은 헤더와 페이로드로 서명을 **다시 계산**해 붙어 온 서명과 비교한다. 한 글자라도 바뀌면 값이 달라진다.

실험은 정상 토큰(`role=USER`) 하나에서 세 가지 가짜를 만든다.

- **role 고침**: 페이로드의 `"USER"`를 `"ADMIN"`으로 바꿔 다시 Base64URL로 싸고, 서명은 원래 것을 그대로 붙인다
- **alg none**: 헤더를 `{"alg":"none"}`으로 바꾸고 서명 칸을 비운다. [RFC 7518 3.6절](https://www.rfc-editor.org/rfc/rfc7518#section-3.6)의 "서명 없는 JWS"다. 예전 라이브러리 일부가 이것을 받아 줘서 유명해진 공격이다([RFC 8725 2.1절](https://www.rfc-editor.org/rfc/rfc8725#section-2.1))
- **다른 키**: 공격자가 자기 키로 `role=ADMIN` 토큰을 정식으로 서명한다

원래 토큰과 세 가짜, 넷을 디코더(`NimbusJwtDecoder`)에 직접 넣어 예외를 보고, 서버의 `GET /api/me`에 `Authorization: Bearer`로 보내 상태 코드를 본다.

**실험 준비.** 원래 토큰은 실험 앱이 발급하는 모양 그대로다(`kim` · `USER`, 발급 시각은 실행 시각, 수명 15분, `jti`는 무작위). 다른 키는 실험 키와 다른 문자열 키다. 출력의 (1)이 디코더 직접 호출, (2)가 실험 앱을 띄워 보낸 요청이다. 원래 토큰이 `200 kim [ROLE_USER]`이면 서버가 제대로 뜬 것이다.

**출력 읽는 법.** `->` 왼쪽은 보낸 토큰, 오른쪽은 상태 코드와 응답 본문이다(`GET /api/me`는 `이름 [권한]`을 돌려준다). 들여 쓴 `WWW-Authenticate:` 줄은 응답 헤더다. 76칸을 넘으면 단어 중간에서도 끊어 네 칸 들여 찍는다. 끝의 `…`는 노트가 줄인 `error_uri`다.

> **예측.** 세 가짜는 각각 몇 번 상태 코드일까? 셋의 거절 이유는 같을까?

```bash
# 루트 build.gradle · jwtLab → JwtLab.java · sign()
./gradlew -q jwtLab -Pscenario=sign
```

<details>
<summary>답 펼치기</summary>

```text
## (2) 서버에 보내면 (GET /api/me, Authorization: Bearer)
원래 토큰 -> 200 kim [ROLE_USER]
role 고침 -> 401
  WWW-Authenticate: Bearer error="invalid_token", error_description="An erro
    r occurred while attempting to decode the Jwt: Signed JWT rejected: Inva
    lid signature", …
alg none -> 401
  WWW-Authenticate: Bearer error="invalid_token", error_description="Unsuppo
    rted algorithm of none", …
다른 키 -> 401
  (role 고침과 같은 Invalid signature)
```

셋 다 401이었다. 디코더를 직접 부르면 셋 다 `BadJwtException`이고, 메시지가 둘로 갈렸다. 고친 토큰과 다른 키는 `Signed JWT rejected: Invalid signature`, `alg none`은 `Unsupported algorithm of none`이다(runbook ② 서명 — sign의 (1), 요약해 옮김).

</details>

읽을 것 셋.

- **403이 아니라 401이다.** 가짜 토큰은 "권한이 모자란 사람"이 아니라 "누군지 증명 못 한 사람"이다([부모 3절 401과 403](../security-chain/concept.md#3-401과-403--누구냐-들어가도-되냐)). 응답의 `WWW-Authenticate` 헤더에 이유가 실려 온다(`invalid_token`이면 401, 권한 부족 `insufficient_scope`면 403 — [RFC 6750 3.1절](https://www.rfc-editor.org/rfc/rfc6750#section-3.1)). 클라이언트가 왜 거절됐는지 볼 곳이 여기다.
- **이유가 응답에 그대로 나간다.** `Invalid signature`라는 글자를 공격자도 본다. 기본 동작이고, 이 노트는 바꾸지 않았다. 숨기려면 진입점(`AuthenticationEntryPoint`, 리소스 서버의 기본은 `BearerTokenAuthenticationEntryPoint` — [Spring Security 6.5 "OAuth 2.0 Resource Server"](https://docs.spring.io/spring-security/reference/6.5/servlet/oauth2/resource-server/index.html))을 바꾼다.
- **`alg none`은 Spring의 디코더가 설정과 상관없이 거절한다.** `NimbusJwtDecoder.decode`가 서명 없는 토큰(`PlainJWT`)을 보면 알고리즘 설정을 보기도 전에 `Unsupported algorithm of none`을 던진다(6.5.11 바이트코드 137 ~ 140행). HS512만 받는 디코더에 넣어도 같은 메시지였다. `macAlgorithm(HS256)` 한 줄이 막는 것은 **다른 알고리즘으로 서명한 토큰**이다. HS384로 서명한 토큰은 `Another algorithm expected, or no matching key(s) found`로 거절됐다(runbook ② 서명 — sign의 (1) 끝 두 줄, 아래에 옮겼다). 헤더의 `alg`를 믿고 알고리즘을 고르는 코드를 직접 짜면 두 보호가 다 없다(추론 — 직접 짠 검증기는 재지 않았다). 토큰 검증은 라이브러리에 맡기고, 받을 알고리즘을 정해 둔다([RFC 8725 3.1절](https://www.rfc-editor.org/rfc/rfc8725#section-3.1)).

`alg none`을 HS512만 받는 디코더에, HS384로 서명한 토큰(48바이트 키)을 HS256 디코더에 넣은 두 줄이다(runbook ② 서명 — sign의 (1) 끝).

```text
alg none (HS512 디코더) -> BadJwtException
  Unsupported algorithm of none
HS384 토큰 (HS256 디코더) -> BadJwtException
  An error occurred while attempting to decode the Jwt: Signed JWT rejected:
     Another algorithm expected, or no matching key(s) found
```

### 3-1. 키가 짧으면

서명이 지켜 주는 건 **키를 모르는 사람**에게서다. 키를 알면 3절 서명 실험의 "다른 키" 토큰을 정식으로 만들 수 있다. 그래서 키는 길고 비밀이어야 한다. 그러면 짧은 키는 어떻게 될까. 16 · 31 · 32바이트 키로 발급과 검증을 해 본다.

> **예측.** 16바이트 키로 발급하면 (가) 된다 (나) 경고만 찍고 된다 (다) 예외. 검증하는 쪽(디코더)은 언제 실패할까 — 디코더를 만들 때, 토큰을 받을 때?

명령은 3절 서명 실험과 같다. `./gradlew -q jwtLab -Pscenario=sign` 출력의 (3)이다.

**실험 준비.** 키는 `a`부터 알파벳을 차례로 채운 16 · 31 · 32바이트다. 키마다 그 키로 발급해 보고, 발급이 됐으면 그 토큰을, 안 됐으면 3절 서명 실험의 원래 토큰을 같은 짧은 키의 디코더로 검증한다. 이어서 (4)는 실험 앱의 검증 키만 앞 16바이트로 자른 설정(`jwt.short=true`)으로 띄워 원래 토큰을 `GET /api/me`로 보낸다.

<details>
<summary>답 펼치기</summary>

```text
## (3) 키가 짧으면 (HS256 은 256비트 = 32바이트 이상)
16바이트 키로 발급 -> JwtEncodingException: An error occurred while attempti
    ng to encode the Jwt: Failed to create a JWS Signer -> The secret length
     must be at least 256 bits
16바이트 키로 검증 -> JwtException: An error occurred while attempting to de
    code the Jwt: The secret length must be at least 256 bits
31바이트 …      (16바이트와 같다)
32바이트 키로 발급 -> 발급 성공
32바이트 키로 검증 -> 통과
```

31바이트까지 발급도 검증도 예외였고, 32바이트부터 됐다. HS256은 키가 256비트(32바이트) 이상이어야 한다는 규칙이 있다([RFC 7518 3.2절](https://www.rfc-editor.org/rfc/rfc7518#section-3.2)). 디코더는 **만들 때는 조용했고**, 첫 토큰을 받을 때 실패했다(runbook ② 서명 — sign의 (3)).

</details>

디코더가 만들 때 실패하지 않으니, 짧은 키로 설정한 서버는 **뜨기는 뜬다.** 검증 키만 16바이트로 줄인 서버를 띄워 정상 토큰을 보내 보면 이렇다(runbook ② 서명 — sign의 (4), 서버 로그는 줄여 옮겼다).

```text
## (4) 검증 키가 16바이트인 서버에 보내면 (jwt.short=true)
서버 시작 -> 예외 없이 떴다
… ERROR … AuthenticationServiceException: An error occurred while attempting
    to decode the Jwt: The secret length must be at least 256 bits
원래 토큰 GET /api/me -> 401
  WWW-Authenticate: Bearer
```

클라이언트에게는 **토큰을 안 보낸 것과 똑같은 401**이다. 틀린 토큰이면 `error="invalid_token"`이 붙었는데(3절 서명 실험), 여기는 `error` 없는 맨 `Bearer`다. 서버가 토큰을 아예 못 찾았을 때와 같은 모양이다(뒤의 [6절 토큰을 어디에 두나](#6-토큰을-어디에-두나)에서 헤더만 읽는 서버에 쿠키로 보낸 요청이 이 모양이다). 서버 로그에는 요청마다 ERROR 스택이 찍힌다. 배포 뒤 확인을 "서버가 떴다"로 끝내면 놓치고, "로그인이 안 돼요" 문의가 와도 클라이언트 쪽 응답만 보면 원인이 안 보인다. 로그의 `The secret length must be at least 256 bits`가 단서다.

32바이트를 넘긴다고 안전한 건 아니다. `"jwt-lab-secret-0123456789abcdefghij"` 같은 사람이 지은 문장은 길이만 길다(사람이 외울 만한 암호를 HS256 키로 바로 쓰지 말라 — [RFC 8725 3.5절](https://www.rfc-editor.org/rfc/rfc8725#section-3.5)). 무작위 바이트로 만들고(`openssl rand -base64 32` — 32바이트를 Base64로 적은 44자가 나온다. 읽는 코드가 이 글자를 그대로 쓰는지, Base64를 풀어 32바이트로 쓰는지 맞춘다), 코드 · 레포가 아니라 환경 변수나 비밀 저장소에서 읽는다. 이 실험의 키는 일부러 코드에 박았다. 비밀 키를 코드 · 설정 파일에 두는 문제는 [기초 11 4절 비밀값이 새는 길](../basics/11-security.md#4-비밀값이-새는-길--tostring--예외-메시지--깃)이 다룬다(깃 히스토리에 남는 것까지 실측).

---

## 4. 만료 시각이 지나면 — 시계

서명이 맞아도 `exp`가 지났으면 거절해야 한다. 거절하는 곳은 `JwtTimestampValidator`다. 기본 디코더는 검증기 둘(`JwtTimestampValidator`, 그리고 mTLS 인증서에 묶인 토큰용 지문 검증기 — 이 노트와 상관없다)을 붙인다(`JwtValidators.createDefault`, 바이트코드로 확인).

실험은 `exp`가 "지금 + d초"인 토큰을 만들어 기본 디코더에 넣는다. d는 +5, -1, -30, -55, -65, -90, -3600이다.

**실험 준비.** 서버는 띄우지 않는다. 토큰은 `kim` · `USER`이고, `exp`를 옮길 때 `iat`도 같이 옮긴다(`iat = exp - 15분`, `exp`가 `iat`보다 앞이면 발급이 거부된다). "지금"은 토큰마다 새로 잰다. 출력의 `통과 role=USER`는 디코더가 받아 준 것이고, 예외 이름 아래 들여 쓴 줄은 예외 메시지다. 메시지의 시각은 실행할 때마다 다르다.

> **예측.** 어디부터 거절될까? -1초(방금 만료)는?

```bash
# 루트 build.gradle · jwtLab → JwtLab.java · exp()
./gradlew -q jwtLab -Pscenario=exp
```

<details>
<summary>답 펼치기</summary>

```text
## (1) exp = 지금 + d초 인 토큰을 기본 디코더로
exp +5s -> 통과 role=USER
exp -1s -> 통과 role=USER
exp -30s -> 통과 role=USER
exp -55s -> 통과 role=USER
exp -65s -> JwtValidationException
  An error occurred while attempting to decode the Jwt: Jwt expired at 2026-
    12-25T01:29:17Z
exp -90s -> JwtValidationException  (같은 모양)
exp -3600s -> JwtValidationException  (같은 모양)
```

55초 지난 토큰까지 통과했고, 65초부터 거절됐다(runbook ③ 만료와 시계 — exp의 (1), 2번 같음).

</details>

경계가 60초 근처인 이유는 소스에 있다. `JwtTimestampValidator`의 기본 허용 시간(clock skew)이 60초다([Spring Security 6.5 "Customizing Timestamp Validation"](https://docs.spring.io/spring-security/reference/6.5/servlet/oauth2/resource-server/jwt.html#oauth2resourceserver-jwt-validation-clockskew)).

- 6.5.11 `JwtTimestampValidator` 53행: `DEFAULT_MAX_CLOCK_SKEW = Duration.of(60, ChronoUnit.SECONDS)`
- 같은 클래스 `validate`(73 ~ 78행): `Instant.now(clock).minus(clockSkew).isAfter(expiresAt)`이면 만료. 곧 "지금 - 60초"가 `exp`보다 뒤일 때만 거절한다

비교가 엄격하니 **딱 60초 지난 토큰은 통과**한다. 시계를 고정하고 1초씩 재면 `T+59s` · `T+60s` 통과, `T+61s` 거절이었다(runbook ③ 만료와 시계 — exp의 (5)). 실제 시계로 재면 `exp`가 초 단위로 잘려 저장되므로 경계 바로 안쪽(-59초)은 드물게 1초 차로 갈릴 수 있다(추론). 소스 jar는 받지 않았다. 위 두 줄은 `javap -c -l`(바이트코드와 줄 번호)로 읽었다. 허용 시간을 0으로 만든 검증기(`new JwtTimestampValidator(Duration.ZERO)`)를 넣으면 `exp -1s`부터 거절됐다(runbook ③ 만료와 시계 — exp의 (4)).

출력의 `Jwt expired at …Z`는 UTC다(한국 시각보다 9시간 이르다). 그러니 **access token 수명 5분은 실제로는 최대 6분**이다. 1분을 봐주는 이유는 발급 서버와 검증 서버의 시계 차이다([다음 4-1절](#4-1-서버-둘의-시계가-어긋나면)).

### 4-1. 서버 둘의 시계가 어긋나면

토큰을 만드는 서버(로그인 서버)와 검증하는 서버(API 서버)가 다르면, 두 서버의 시계는 조금씩 다르다. 로그인 서버 시계가 30초 빠르면, 발급하자마자 API 서버가 보기에 "아직 시작 전"인 토큰이 된다. `nbf`(not before, 이 시각 전에는 쓰지 마라) 클레임이 그 검사다. RFC는 시계 차이를 위해 "보통 몇 분 이하"의 여유를 둘 수 있다고 적는다([RFC 7519 4.1.5절](https://www.rfc-editor.org/rfc/rfc7519#section-4.1.5)).

실험은 `nbf`를 "지금 + d초"로 둔다. 로그인 서버의 시계가 d초 앞선 상황이다.

**실험 준비.** 명령은 4절 만료 실험과 같다. `-Pscenario=exp` 출력의 (2) · (3)이다. (2)는 `nbf`와 함께 `iat` · `exp`도 d초 옮긴 토큰을, (3)은 `nbf` 없이 `iat`를 1시간 뒤로 둔(`exp`는 그 15분 뒤) 토큰을 같은 기본 디코더에 넣는다.

> **예측.** `nbf +30s` · `+65s`는? 그리고 `iat`(발급 시각)가 1시간 뒤인 토큰은 — 기본 검증기가 `iat`도 볼까?

<details>
<summary>답 펼치기</summary>

```text
## (2) nbf = 지금 + d초 (발급 서버의 시계가 d초 앞섰다)
nbf +30s -> 통과 role=USER
nbf +55s -> 통과 role=USER
nbf +65s -> JwtValidationException
  An error occurred while attempting to decode the Jwt: Jwt used before 2026
    -12-25T01:31:27Z
nbf +120s -> JwtValidationException  (같은 모양)
## (3) iat = 지금 + 1시간 (nbf 없음) — iat 는 보나
iat +3600s -> 통과 role=USER
```

`nbf`도 같은 60초를 봐줬다. `iat`는 1시간 뒤여도 통과했다. 기본 검증기는 시각 중 `exp` · `nbf`만 봤다(runbook ③ 만료와 시계 — exp의 (2) · (3)).

</details>

정리하면 이렇다.

| 시계가 어긋나는 방향                     | 무슨 일                                                               | 기본 60초 안이면 |
| ---------------------------------------- | --------------------------------------------------------------------- | ---------------- |
| 발급 서버가 빠르다 (`nbf`가 미래)        | 막 받은 토큰이 "아직 시작 전"으로 거절된다                            | 통과             |
| 발급 서버가 느리다 (`exp`가 이미 가까움) | 토큰이 예정보다 일찍 만료된 것처럼 보인다                             | 통과             |
| 검증 서버가 느리다                       | 만료된 토큰을 더 오래 받는다 (위 6분과 같은 방향, 더 길어진다 — 추론) | 해당 없음        |

서버 시계는 보통 NTP(시간 동기화)로 1초 안쪽으로 맞춘다([RFC 5905 1절](https://www.rfc-editor.org/rfc/rfc5905#section-1) — 수십 밀리초 정도). 60초는 그보다 넉넉한 여유다. 허용 시간을 0으로 줄이면 시계가 1초만 어긋나도 갓 받은 토큰이 실패할 수 있다(추론 — 두 서버 실험은 하지 않았다). 줄일 이유가 없으면 기본값을 둔다. 대신 **수명을 정할 때 +1분을 계산에 넣는다.**

---

## 5. 로그아웃하면 토큰은

세션 로그인이면 로그아웃은 서버의 세션을 지우는 것이다. 다음 요청의 쿠키는 가리킬 세션이 없으니 실패한다. JWT는 다르다. 서버는 **토큰만 보고** 믿는다(이것을 "상태 없음(stateless)"이라 부른다). 그러면 "로그아웃"은 서버에서 무엇을 지우는 걸까?

실험 앱의 `POST /api/logout`은 아무것도 지우지 않는다. 흔한 구현이 그렇다 — 클라이언트가 토큰을 버리는 것으로 끝낸다([OWASP JSON Web Token Cheat Sheet for Java, 2026-06 판](https://github.com/OWASP/CheatSheetSeries/blob/fd8d87b8cde1a15148512ced24348c7e525a1b47/cheatsheets/JSON_Web_Token_for_Java_Cheat_Sheet.md#no-built-in-token-revocation-by-the-user)의 "No Built-In Token Revocation by the User"). 누군가 그 토큰을 복사해 두었다고 하고, 로그아웃 뒤에 같은 토큰을 다시 보낸다. 이어서 관리자 `lee`의 권한을 저장소에서 `USER`로 내린 뒤, 옛 토큰으로 관리자 API를 부른다.

**실험 준비.** 실험 앱을 `jwt.deny=false`로 띄운다. 토큰은 `POST /api/login?user=이름`으로 받는다. 권한은 저장소(실험 앱 메모리의 `JwtApp.ROLES`)에서 읽고, 저장소에 없는 `kim`은 `USER`다. (1)은 `kim`의 토큰으로 `GET /api/me` → `POST /api/logout` → 같은 토큰으로 `GET /api/me`. (2)는 저장소에 `lee`를 `ADMIN`으로 넣고 받은 토큰으로 `GET /api/admin`(`ROLE_ADMIN`만 들어가는 주소) → `POST /api/demote?user=lee`(저장소의 권한만 `USER`로 바꾼다) → 옛 토큰으로 `GET /api/admin`, 마지막에 새로 받은 토큰으로 `GET /api/admin`이다. 첫 `GET /api/me`가 200이면 서버가 제대로 뜬 것이다.

> **예측.** 로그아웃 뒤 `GET /api/me`는 몇 번일까? 권한을 내린 뒤 옛 토큰의 `GET /api/admin`은?

```bash
# 루트 build.gradle · jwtLab → JwtLab.java · logout()
./gradlew -q jwtLab -Pscenario=logout
```

<details>
<summary>답 펼치기</summary>

```text
## (1) 로그아웃 API 뒤에 같은 토큰으로 (jwt.deny=false)
GET  /api/me      -> 200 kim [ROLE_USER]
POST /api/logout  -> 200 bye kim
GET  /api/me      -> 200 kim [ROLE_USER]
## (2) 권한을 내린 뒤 옛 토큰으로
GET  /api/admin   -> 200 admin page for lee
POST /api/demote  -> 200 lee -> USER
저장소의 lee 권한: USER
GET  /api/admin   -> 200 admin page for lee
새 토큰 /api/admin -> 403
  WWW-Authenticate: Bearer error="insufficient_scope", …
```

로그아웃 뒤에도 200이었다. 권한을 내린 뒤에도 옛 토큰은 관리자 페이지를 열었다. 새로 발급한 토큰만 403이었다(runbook ④ 로그아웃 뒤 — logout).

</details>

토큰 안의 `"role":"ADMIN"`은 **발급할 때 찍어 둔 사진**이다. 저장소가 바뀌어도 사진은 안 바뀐다. 서버가 저장소를 다시 보지 않는 것, 그게 JWT를 쓰는 이유(검증하는 서버가 여럿이어도 세션 저장소를 공유하지 않아도 된다)이자 이 절의 문제다. 토큰은 `exp`(+ 허용 1분)까지 산다.

### 5-1. 대책 — 짧은 수명, 막을 목록

대책은 둘이고, 둘 다 공짜가 아니다.

| 대책                                                                    | 무엇을 막나                                                                                                                                                                                                  | 대가                                                                                         |
| ----------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ | -------------------------------------------------------------------------------------------- |
| **짧은 access token + refresh token** (예: access 5 ~ 15분)             | 훔친 토큰 · 회수한 권한이 살아 있는 시간을 줄인다                                                                                                                                                            | 그래도 수명(+1분, 4절)만큼은 산다. refresh token을 저장 · 회전 · 폐기하는 서버 상태가 생긴다 |
| **막을 목록(denylist)** — 로그아웃한 토큰의 `jti`를 저장, 요청마다 확인 | 로그아웃한 **그 토큰 하나**를 바로 막는다. 권한 회수 · 계정 정지 · "모든 기기에서 로그아웃"은 사용자별 기준 시각(이 시각 전에 발급된 토큰 거절, `sub` + `iat` 비교)이나 토큰 버전 값으로 막는다(재지 않았다) | 요청마다 저장소를 본다. 서버가 여럿이면 목록을 공유해야 한다(Redis 등). "상태 없음"이 깨진다 |

refresh token은 수명이 긴 두 번째 토큰이다. access token이 만료되면 이것으로 새 access token을 받는다([RFC 6749 1.5절](https://www.rfc-editor.org/rfc/rfc6749#section-1.5)). 권한을 내리면 다음 재발급부터 반영된다. 단, 재발급 API가 **저장소에서 사용자와 권한을 다시 읽어야** 반영된다. 옛 토큰의 클레임을 복사해 새 토큰을 찍으면 끝내 안 바뀐다. 그리고 로그아웃은 적어도 **refresh token을 서버에서 폐기**해야 한다. 그러지 않으면 훔친 refresh token으로 그 수명(보통 며칠 ~ 몇 주) 동안 계속 새 access token을 받는다. 이 노트는 refresh 흐름은 재지 않았다.

막을 목록만 간단히 재 본다. 실험 앱은 `jwt.deny=true`이면 디코더에 검증기 하나를 더 붙인다. 토큰의 `jti`가 서버 메모리의 집합에 있으면 실패를 돌려준다. 로그아웃 API는 그 집합에 `jti`를 넣는다.

**실험 준비.** 명령은 5절 로그아웃 실험과 같다. 출력의 (3)이다. 5절의 서버를 내리고 `jwt.deny=true`로 다시 띄워, `kim`으로 5절 (1)과 같은 세 요청을 보낸 뒤 새로 받은 토큰으로 `GET /api/me`를 한 번 더 보낸다. 끝에 막을 목록(`JwtApp.DENY`)의 크기를 찍는다.

> **예측.** 로그아웃 뒤 같은 토큰은 몇 번일까? 거절 이유는 응답 어디에 보일까?

<details>
<summary>답 펼치기</summary>

```text
## (3) 막을 목록(jti)을 켜면 (jwt.deny=true)
GET  /api/me      -> 200 kim [ROLE_USER]
POST /api/logout  -> 200 bye kim
GET  /api/me      -> 401
  WWW-Authenticate: Bearer error="invalid_token", error_description="An erro
    r occurred while attempting to decode the Jwt: logged out jti", …
새 토큰 /api/me   -> 200 kim [ROLE_USER]
막을 목록 크기: 1 (서버 메모리 — 서버가 둘이면 따로 논다)
```

로그아웃한 토큰은 401, 새로 받은 토큰은 200이었다. 검증기가 넣은 메시지 `logged out jti`가 `WWW-Authenticate`에 그대로 실렸다(runbook ④ 로그아웃 뒤 — logout의 (3)).

</details>

검증기 하나로 끝나는 것처럼 보이지만, 실험은 서버 하나의 메모리였다. 실제로는 이렇게 된다(모두 추론, 재지 않았다).

- 서버가 둘이면 A에서 로그아웃한 토큰이 B에서는 통과한다. 공유 저장소가 필요하다.
- 요청마다 저장소를 한 번 본다. 그 저장소가 느리거나 죽으면 모든 인증이 같이 느려지거나 멈춘다.
- 목록은 **`exp` + 허용 시간(기본 60초)이 지난** `jti`부터 지워도 된다([OWASP "JWT denylist"](https://cheatsheetseries.owasp.org/cheatsheets/JSON_Web_Token_Cheat_Sheet.html#jwt-denylist)도 `jti`를 `exp`와 함께 넣는다). 그 전에는 4절 만료 실험에서 봤듯 허용 시간 안이라 아직 통과한다. `exp`에 바로 지우면 로그아웃한 토큰이 1분 동안 되살아난다. 공유 저장소로 Redis를 쓰면 키의 TTL([`EXPIRE`](https://redis.io/docs/latest/commands/expire/))을 `exp - 지금 + 60초`로 둔다. 그래서 목록 크기는 "수명 + 1분 안에 로그아웃한 토큰 수"로 묶인다. 수명이 짧을수록 목록도 작다.

그러면 "세션 서버를 두지 않으려고 JWT를 골랐는데, 결국 서버가 저장소를 본다." 즉시 로그아웃이 꼭 필요한 서비스라면 세션이 더 단순할 수 있다. JWT를 고르기 전에 "로그아웃 · 권한 회수가 몇 분 늦어도 되나?"를 먼저 묻는다. 서버 하나 · 브라우저 프런트 하나라면 세션 쿠키가 기본값이다. [6절 토큰을 어디에 두나](#6-토큰을-어디에-두나)에서 보듯 JWT를 `HttpOnly` 쿠키에 담으면 세션과 같은 CSRF 문제를 안으면서 로그아웃은 더 어려워진다.

---

## 6. 토큰을 어디에 두나

토큰을 가진 사람이 곧 그 사용자다. 5절 로그아웃 실험에서 봤듯 서버는 훔친 토큰을 구별하지 못한다. 그래서 브라우저 앱이면 "토큰을 어디에 두나"가 곧 "어떻게 훔쳐 가나"다. 흔한 자리는 둘이다.

- **`localStorage`**: 자바스크립트로 넣고 꺼내는 저장소다. 코드가 꺼내 `Authorization: Bearer` 헤더에 직접 붙인다
- **`HttpOnly` 쿠키**: 서버가 `Set-Cookie`로 심는다. `HttpOnly`가 붙으면 자바스크립트로 못 읽는다. 그 사이트로 가는 요청이면 (다른 사이트 페이지가 보낸 것이라도) 브라우저가 **알아서** 붙인다(`SameSite`에 따라 다르다)

| 자리                  | 훔쳐 가는 길                                                                | 막는 것                                 | 다시 필요해지는 것                                                                                       |
| --------------------- | --------------------------------------------------------------------------- | --------------------------------------- | -------------------------------------------------------------------------------------------------------- |
| `localStorage` + 헤더 | XSS(남의 스크립트가 내 페이지에서 돈다) 한 번이면 토큰을 읽어 밖으로 보낸다 | 브라우저가 알아서 안 붙이니 CSRF는 없다 | XSS 방어가 전부다. 훔친 토큰은 `exp`까지 산다                                                            |
| `HttpOnly` 쿠키       | XSS로 토큰 **값**은 못 읽는다. 대신 그 페이지 안에서 요청을 보낼 수는 있다  | 스크립트가 값을 빼 가는 것              | CSRF 보호([부모 4-3](../security-chain/concept.md#4-3-csrf는-언제-필요한가)), `SameSite` · `Secure` 속성 |

근거(브라우저 실험은 하지 않았다): MDN의 [`localStorage` 문서](https://developer.mozilla.org/en-US/docs/Web/API/Window/localStorage)와 [`Set-Cookie` 문서](https://developer.mozilla.org/en-US/docs/Web/HTTP/Reference/Headers/Set-Cookie#httponly)는 `localStorage`가 같은 출처의 스크립트로 읽히고, `HttpOnly` 쿠키는 `document.cookie`로 읽을 수 없다고 적는다. OWASP의 [HTML5 Security Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/HTML5_Security_Cheat_Sheet.html#local-storage)는 세션 식별자를 `localStorage`에 두지 말라고 권하고, JSON Web Token Cheat Sheet for Java([2026-06 판](https://github.com/OWASP/CheatSheetSeries/blob/fd8d87b8cde1a15148512ced24348c7e525a1b47/cheatsheets/JSON_Web_Token_for_Java_Cheat_Sheet.md#token-storage-on-client-side))는 토큰 탈취(sidejacking)와 저장 위치를 따로 다뤘다. 이 문서는 그 뒤 이름에서 Java를 빼고 다시 쓰여, 지금 판에는 두 절이 없다. 어느 쪽도 "이것만 하면 안전"이라고 하지 않는다. XSS가 있으면 둘 다 진다 — 쿠키는 값을 덜 잃을 뿐이다.

서버 쪽에서 잴 수 있는 것은 하나 있다. 토큰을 쿠키로 옮기면 Spring Security가 그 요청을 어떻게 다루는가. 실험 앱은 기본 설정(헤더에서 읽기)과, `bearerTokenResolver`(요청의 어디서 토큰을 찾아 꺼낼지 정하는 부품)를 바꿔 쿠키 `AT`에서 토큰을 읽는 설정(`jwt.cookie=true`) 두 가지로 뜬다. 두 설정 모두 CSRF 보호는 **켜 둔** 채다(로그인 주소만 뺐다).

**실험 준비.** `POST /api/transfer`는 돈을 옮기는 척만 하는 실험용 주소다. 쿠키는 `Cookie: AT=<토큰>` 헤더를 직접 붙여 보냈다(브라우저 아님). (1)은 기본 설정으로 띄워 `kim`의 토큰을 헤더로 `GET /api/me`, 쿠키로 `GET /api/me`, 헤더로 `POST /api/transfer`. (2)는 `jwt.cookie=true`로 다시 띄워 쿠키로 `GET /api/me`, 헤더로 `GET /api/me`, 쿠키로 `POST /api/transfer`다. POST는 모두 CSRF 토큰 없이 보낸다. (1)의 헤더 `GET /api/me`가 200이면 서버가 제대로 뜬 것이다.

> **예측.** 쿠키에서 읽도록 바꾼 서버에 **CSRF 토큰 없이** 쿠키만 달고 `POST /api/transfer`를 보내면 몇 번일까? [부모 노트 4절 로그인했는데 POST가 401 — CSRF](../security-chain/concept.md#4-로그인했는데-post가-401--csrf)에서 CSRF 토큰 없는 POST는 거절됐다.

```bash
# 루트 build.gradle · jwtLab → JwtLab.java · where()
./gradlew -q jwtLab -Pscenario=where
```

<details>
<summary>답 펼치기</summary>

```text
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

기본 설정은 헤더만 읽어 쿠키 요청이 401이었다(`error`가 없는 맨 `Bearer` — 토큰을 아예 못 찾았다는 뜻). 쿠키로 바꾸자 CSRF 토큰 없는 POST가 **200**이었다(runbook ⑤ 헤더와 쿠키 — where).

</details>

CSRF를 켰는데 왜 통과했나. 소스에 답이 있다(6.5.11, 바이트코드로 확인).

- `OAuth2ResourceServerConfigurer.init` → `registerDefaultCsrfOverride`(350 ~ 354행): CSRF 설정에 `ignoringRequestMatchers(this.requestMatcher)`를 더한다. 곧 "Bearer 토큰이 있는 요청은 CSRF 검사에서 뺀다"
- 같은 클래스 `configure`(281 ~ 283행): 그 `requestMatcher`(`BearerTokenRequestMatcher`)에 **내가 넣은 `bearerTokenResolver`를 그대로** 넣는다

헤더 토큰이면 이 면제가 맞다. 브라우저는 헤더를 알아서 붙이지 않으니 다른 사이트가 위조할 수 없다(부모 4-3 CSRF는 언제 필요한가 표의 셋째 줄 "코드가 헤더에 넣는 `Bearer` 토큰"). 그런데 resolver를 쿠키용으로 바꾸면 **"쿠키가 있는 요청"이 CSRF 면제가 된다.** 쿠키는 브라우저가 알아서 붙이는 인증 정보다. 부모 4-3 표의 첫 줄 "쿠키에 담은 토큰 → 켠다"가 설정 한 줄로 조용히 꺼진 셈이다. 다른 사이트의 폼이 내 사이트로 POST를 보내면 쿠키가 따라와 200이 될 수 있다(추론 — 다른 출처 페이지에서 보내는 브라우저 실험은 하지 않았다). `SameSite`가 갈림길이다. 문서에 따르면 Chrome은 `SameSite`가 없는 쿠키를 `Lax`로 다뤄([Chromium "SameSite Updates"](https://www.chromium.org/updates/same-site/)) 다른 사이트의 폼 POST에 붙이지 않는 경우가 많다. 프런트와 API의 사이트가 달라 `SameSite=None`을 쓰면 그대로 열린다. `Lax` · `Strict`여도 같은 사이트(형제 서브도메인)에서 오는 요청은 막지 못한다(모두 추론, 브라우저로 재지 않았다). 그러니 `SameSite`만 믿지 않는다.

그러니 토큰을 쿠키로 옮기는 PR이면 **CSRF 토큰 없는 POST를 하나 보내 거절되는지** 직접 확인한다. curl 한 줄이면 된다. 실험 서버를 쿠키 모드로 띄워 둔 채 보낸 결과다(runbook ⑥ curl로 직접 — serve).

**실험 준비.** 쿠키 모드 서버는 `serve` 시나리오가 띄운다(`-Pscenario=serve -Pargs='--jwt.cookie=true'`). 서버는 `kim`의 토큰을 `TOKEN=ey…`로 찍고 `--jwt.wait` 초(기본 60) 동안 기다렸다가 내린다. 그 사이 다른 터미널에서 찍힌 토큰을 `TOKEN`에 넣고 보낸다.

```text
$ curl -s -i -X POST -b "AT=$TOKEN" http://127.0.0.1:18320/api/transfer
HTTP/1.1 200
…
transferred by kim
```

200이면 위 쿠키 모드 실험(`where`의 (2))과 같다. CSRF 검사가 빠졌다. 거절되면 CSRF가 살아 있는 것인데, 상태 코드는 403이 아니라 401일 수 있다([부모 4-1 403이 401로 바뀌는 길](../security-chain/concept.md#4-1-403이-401로-바뀌는-길)). 이 노트는 막는 설정을 재지 않았다. `SameSite=Strict`/`Lax` 쿠키, `requireCsrfProtectionMatcher` 같은 방법은 그 PR에서 같은 POST로 확인할 것으로 남긴다.

---

## 7. 할 수 있다 · PR에서 물어볼 것

이 노트를 끝내면 손으로 할 수 있는 것. 명령과 출력은 [runbook.md](runbook.md)에 있다.

- [ ] **노트를 닫고** JWT 하나를 받아 가운데 조각을 `base64 -d`로 풀고, 그 안에 넣으면 안 되는 것이 있는지 2절의 "넣어도 되는 것 · 넣지 않는 것" 표로 판정한다.
- [ ] 3절의 세 가짜(role 고침 · alg none · 다른 키)가 **왜** 401인지 한 줄씩 말한다. "서명을 다시 계산한다", "서명 없는 토큰은 디코더가 받지 않는다", "키를 모른다". `macAlgorithm`이 막는 것이 무엇인지도 말한다(HS384 토큰).
- [ ] `src/jwt/java/com/example/demo/notes/jwt/JwtLab.java`의 `exp()` (5)에서 `{59, 60, 61}`을 `{0, 1, 120}`으로 바꿔 돌리기 전에 결과를 적고, 돌려서 맞춰 본다. 4절 만료에서 본 `JwtTimestampValidator` 소스 두 줄과 "엄격 비교"로 경계를 설명한다. 끝나면 `git restore`로 되돌린다.
- [ ] "로그아웃 뒤에도 토큰이 돼요"라는 질문에 5절 로그아웃 실험 출력과 5-1 대책 표로 답한다. 짧은 수명과 막을 목록의 대가를 하나씩 말한다.
- [ ] `JwtApp`의 막을 목록에서 `jti`를 **언제부터** 지워도 되는지 4절의 기본 허용 시간 60초와 이어서 말한다. Redis TTL로 옮기면 몇 초로 두는지도.
- [ ] 토큰을 쿠키로 옮기는 설정을 보면, CSRF 토큰 없는 POST가 거절되는지 6절 끝의 curl 한 줄로 확인할 수 있다(runbook ⑥ curl로 직접 — serve에서 직접 띄워 본다).

PR에서 이런 코드를 보면 물어볼 것.

| 코드                                                             | 물어볼 것                                                                                                                                                                                               |
| ---------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| 클레임에 `email` · `phone` · `password` 같은 값                  | 이 값이 jwt.io에 붙여져도 괜찮나? 서버가 `sub`로 조회하면 안 되나?(2절)                                                                                                                                 |
| `secret: my-jwt-secret` 같은 사람이 지은 문장 · 레포에 든 키     | 무작위 32바이트 이상인가? 어디서 주입하나? 31바이트까지는 서버가 뜬 뒤 요청마다 401 + ERROR다(3-1). 키를 바꿀 때 나간 토큰은 어떻게 되나?                                                               |
| 헤더의 `alg`를 읽어 검증 방법을 고르는 직접 짠 코드              | 받을 알고리즘을 고정했나? `alg: none` · 다른 알고리즘 토큰은 거절되나?(3절)                                                                                                                             |
| access token 수명 `exp = now + 5분`                              | 실제로는 최대 6분이다(Spring 리소스 서버 기본 허용 60초. 직접 짠 검증 코드면 그 라이브러리의 허용 시간을 확인 — 라이브러리마다 기본값이 다르다, 확인 안 함). 회수 · 로그아웃이 그만큼 늦어도 되나?(4절) |
| `JwtTimestampValidator(Duration.ZERO)` · 허용 시간을 줄이는 설정 | 발급 서버와 검증 서버의 시계는 맞나? 갓 받은 토큰이 실패하지 않나?(4-1)                                                                                                                                 |
| 로그아웃 API가 아무것도 저장하지 않음                            | 훔친 토큰은 `exp` + 1분까지 산다. refresh token은 서버에서 폐기하나? 그래도 되는 서비스인가?(5 · 5-1)                                                                                                   |
| 권한 변경 · 계정 정지 API                                        | 이미 나간 토큰의 권한은 언제 바뀌나? 재발급이 저장소를 다시 읽나? 즉시 막아야 하면 사용자별 기준 시각이 있나?(5 · 5-1)                                                                                  |
| 막을 목록을 서버 메모리(`Set`, `ConcurrentHashMap`)에            | 서버가 둘이면? 재시작하면 목록이 사라진다. 언제 지우나? `exp`에 바로 지우면 1분 동안 되살아난다(TTL = 남은 `exp` + 60초, 5-1)                                                                           |
| `bearerTokenResolver`를 쿠키에서 읽도록 바꿈                     | CSRF 토큰 없는 POST가 거절되나? 리소스 서버 설정이 그 요청을 CSRF에서 뺀다(6절). 쿠키의 `HttpOnly` · `Secure` · `SameSite`는?                                                                           |
| `csrf.disable()` + 토큰을 쿠키에서 읽는 직접 만든 필터           | 쿠키는 브라우저가 알아서 붙인다. CSRF를 끈 근거가 "헤더 토큰"이었다면 쿠키로 옮기는 순간 그 근거가 사라진다(6절)                                                                                        |
| 토큰을 `localStorage`에 저장하는 프런트 코드                     | XSS 방어(출력 이스케이프 — 프레임워크 자동 이스케이프, `innerHTML` 피하기, CSP)는 어디서 하나? 수명은 짧은가?(6절)                                                                                      |

---

## 8. 핵심 정리 · 지금은 건너뛰어도 되는 것

<details>
<summary>핵심 정리 (복습용, 머리 질문 · 1절 답 맞춰 보기)</summary>

머리 질문의 답:

- 이름 · 이메일이 다 읽힌다 → 암호화가 아니라 Base64URL 인코딩이다. 서명은 내용을 가리지 않는다(2절).
- `"USER"`를 `"ADMIN"`으로 고치면 → 서명 불일치로 401(3절).
- 만료가 지났는데 통과 → 기본 허용 시간 60초 안이다(4절).
- 로그아웃 뒤 복사해 둔 토큰 → 그대로 200. 토큰은 `exp`(+1분)까지 산다. 막을 목록을 넣어야 401(5절).
- `localStorage`와 쿠키 → 훔쳐 가는 길이 다르다. 쿠키로 옮기면 CSRF가 다시 문제다(6절).

1절 여섯:

1. 키 없이 Base64URL로 헤더와 페이로드가 풀렸다. 서명만 32바이트 값이었다.
2. role을 고친 토큰, `alg: none`, 다른 키 토큰 모두 401이었다. role을 고친 토큰과 다른 키 토큰은 `Invalid signature`, `alg none`은 `Unsupported algorithm of none`이 `WWW-Authenticate`에 실렸다. `alg none`은 알고리즘 설정과 상관없이 디코더가 거절했다.
3. 16 · 31바이트 키는 발급도 검증도 예외였다. 디코더는 만들 때가 아니라 첫 토큰을 받을 때 실패했다. 그런 서버도 떴고, 클라이언트는 맨 `Bearer` 401을, 서버 로그는 ERROR 스택을 받았다. 32바이트부터 됐다.
4. 30초 · 55초 지난 토큰은 통과, 65초 · 90초 지난 토큰은 거절이었다. 기본 허용 시간이 60초이고, 딱 60초 지난 토큰까지 통과했다. `nbf`도 같고, `iat`는 보지 않았다.
5. 로그아웃 뒤에도 200, 권한을 내린 뒤 옛 토큰도 관리자 API 200이었다. 새 토큰만 403이었다.
6. 막지 않았다. 쿠키에서 읽는 resolver를 넣자 CSRF 토큰 없는 POST가 200이었다. 리소스 서버 설정이 "토큰이 있는 요청"을 CSRF에서 빼는데, 그 판단에 같은 resolver를 쓴다.

</details>

**지금은 건너뛰어도 되는 것**

| 지금은 건너뛰어도 되는 것                                                                                                   | 언제 볼까 (계기)                                                                                                                                                                                                                                                                                                                                                            |
| --------------------------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| RS256 · ES256 같은 공개 키 서명과 JWKS(공개 키 목록 주소, [RFC 7517 5절](https://www.rfc-editor.org/rfc/rfc7517#section-5)) | 토큰을 만드는 서버(인증 서버)와 검증하는 서버가 다른 팀 · 다른 서비스일 때. 검증 쪽은 비밀 키 없이 공개 키만 갖는다. HS256은 검증하는 서버가 모두 비밀 키를 가지므로 **검증하는 모든 서버가 토큰을 발급할 수도 있다**([OWASP "Public-key Signatures vs. MAC"](https://cheatsheetseries.owasp.org/cheatsheets/JSON_Web_Token_Cheat_Sheet.html#public-key-signatures-vs-mac)) |
| refresh token 회전과 재사용 탐지                                                                                            | 5-1의 짧은 수명을 실제로 도입할 때. 재발급할 때마다 refresh token도 새로 주고 옛것은 폐기한다(회전). 이미 쓴 refresh token이 다시 오면 탈취로 보고 그 토큰이 이어져 온 로그인(grant)의 refresh token을 모두 폐기한다(재사용 탐지, [RFC 9700 4.14.2절](https://www.rfc-editor.org/rfc/rfc9700#section-4.14.2)). 이 노트는 재지 않았다                                        |
| JWE(내용까지 암호화한 토큰)                                                                                                 | 토큰에 가려야 할 값을 꼭 넣어야 할 때. 대부분은 넣지 않는 쪽이 낫다                                                                                                                                                                                                                                                                                                         |
| `iss` · `aud` 검증(`JwtValidators.createDefaultWithIssuer` 등)                                                              | 토큰을 만드는 곳이 여럿이거나, 한 인증 서버의 토큰을 여러 서비스가 받을 때([RFC 8725 3.8 · 3.9절](https://www.rfc-editor.org/rfc/rfc8725#section-3.8))                                                                                                                                                                                                                      |
| OAuth2 로그인(소셜 로그인)과 리소스 서버의 차이                                                                             | "구글로 로그인"을 붙일 때. 이 노트는 토큰을 받는 쪽만 봤다                                                                                                                                                                                                                                                                                                                  |
| 401 응답의 `WWW-Authenticate`에서 이유를 숨기기                                                                             | 보안 점검에서 오류 메시지 노출을 지적받을 때(3절)                                                                                                                                                                                                                                                                                                                           |
| 키 교체와 `kid` 헤더                                                                                                        | 키가 새거나 정기 교체할 때. 키가 하나뿐이면 바꾸는 순간 나간 토큰이 모두 401(전원 재로그인)이다. 겹쳐 받으려면 `kid`([RFC 7515 4.1.4절](https://www.rfc-editor.org/rfc/rfc7515#section-4.1.4))로 옛 키 · 새 키를 함께 받는 기간을 둔다                                                                                                                                      |

**이 노트가 확인하지 못한 것**

- **브라우저.** 6절의 XSS · `HttpOnly` · `SameSite`와 다른 출처 POST는 문서를 근거로 적었다. 브라우저에서 재지 않았다.
- **서버 둘.** 4-1의 시계 차이는 토큰의 `nbf` · `exp`를 옮겨 흉내 냈다. 시계가 다른 두 서버로 재지 않았다. 5-1의 공유 막을 목록도 그렇다.
- **소스 jar.** 소스 근거는 바이트코드(`javap`)의 호출과 줄 번호로 읽었다. 소스 jar는 받지 않았다.

**더 보기**

- [runbook.md](runbook.md) — 명령 · 원본 출력 · 단서(확인한 것과 소스 · 추론)
- [review.md](review.md) — 검토자 셋의 지적과 팀장 재확인
- [visual.html](visual.html) — 장마다 그림 하나
- 실험 코드: [`src/jwt/java/com/example/demo/notes/jwt/`](../../../src/jwt/java/com/example/demo/notes/jwt/README.md)

**이전 / 다음**

- 이전(부모로 돌아가기): [Security 필터 체인](../security-chain/concept.md) — 세션 쿠키 · CSRF · 401과 403. 이 노트가 갈라져 나온 곳
- 다음: [예외가 HTTP 응답이 될 때](../error-response/concept.md) — 필터를 지난 뒤 컨트롤러에서 난 예외가 어떤 상태 · 본문이 되나
- 추천 경로로 이어 가면: [트랜잭션 · 동시성](../transactions/concept.md)
