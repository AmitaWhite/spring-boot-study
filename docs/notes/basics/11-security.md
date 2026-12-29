# 11. 보안 — 무엇을 지키고, 공격은 어디로 들어오나

"보안 사고"라는 말은 자주 듣지만, 막상 내 코드에서 무엇을 하면 보안을 지킨 것인지는 잘 안 보인다. 로그인을 붙였으니 된 걸까, HTTPS를 켰으니 된 걸까.
이 장은 먼저 **보안이 무엇을 지키는 일인지, "지켰다"고 말하려면 무엇이 갖춰져야 하는지**를 세운다(1절). 그다음 1년 차 코드에서 가장 자주 뚫리는 세 곳 — 입력이 코드가 되는 곳, 비밀번호를 저장하는 곳, 비밀값이 새는 곳 — 을 직접 뚫어 보고 막는다(2 ~ 4절). 마지막으로 내가 짜지 않은 코드(의존성)와 설정에서 생기는 구멍을 본다(5절). 요즘 뉴스에 나오는 보안 사고는 이쪽이 많다.

> 이 문서가 받쳐 주는 노트: [Security 필터 체인](../security-chain/concept.md) (인증 · 인가 · 401/403 · bcrypt), [MyBatis](../mybatis/concept.md#2-와---서버는-무엇을-받나) (`#{}`와 `${}`), [예외가 HTTP 응답이 될 때](../error-response/concept.md), [관측 비용](../observability/concept.md) (로그).
>
> 먼저 보면 좋은 것: [05. 데이터베이스](05-database.md)(SQL을 한 번 쳐 본 정도면 된다), [08. 예외](08-exceptions.md) 1절(예외는 흐름을 끊고 위로 올라간다), [04. 네트워크](04-network.md) 6절(HTTP 요청의 모양).
>
> 읽는 데 40분쯤 걸린다(2절의 "직접 해 보기"까지 하면 +15분). **예측 질문이 나오면 답을 펼치기 전에 먼저 적는다.**

## 목차

1. [보안이란 무엇인가 — 무엇을, 누구로부터, 어디까지](#1-보안이란-무엇인가--무엇을-누구로부터-어디까지)
2. [입력이 코드가 될 때 — SQL 주입과 로그 주입](#2-입력이-코드가-될-때--sql-주입과-로그-주입)
3. [비밀번호는 암호화가 아니라 해시 — 솔트와 느린 해시](#3-비밀번호는-암호화가-아니라-해시--솔트와-느린-해시)
4. [비밀값이 새는 길 — toString · 예외 메시지 · 깃](#4-비밀값이-새는-길--tostring--예외-메시지--깃)
5. [남이 만든 코드와 설정의 구멍 — 의존성 · 설정](#5-남이-만든-코드와-설정의-구멍--의존성--설정)
6. [다 했다면](#6-다-했다면)

1절은 실험이 없다. 2 ~ 4절의 실험은 `src/main/java/com/example/demo/notes/basics/SecurityDemo.java` 하나이고, 인자가 절 번호다. 서버도 Docker도 띄우지 않는다. DB는 프로세스 안에서만 사는 H2 메모리 DB라 끝나면 사라진다. 레포 루트(클론한 폴더, `build.gradle`이 있는 곳)에서 돌린다. 예제는 절마다 다르다. 2절은 사용자 세 명이 든 `users` 테이블, 3절은 두 사람이 같이 쓰는 비밀번호 `apple`, 4절은 가입 요청 record `User` 하나다.

```bash
# SecurityDemo.java · main() — 태스크 정의는 build.gradle · runMain
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.SecurityDemo -Pargs=2
```

> 측정: MacBook Pro 2018 · macOS 15 · JDK 21(21.0.10, Amazon Corretto) · H2 2.3.232. 2026-12-25. 절마다 세 번 돌렸다. 2 · 4절은 세 번 출력이 같았고, 3절은 솔트 · 암호문(매번 무작위)과 시간만 달랐다. 시간은 세 번의 범위를 적었다. 4절의 깃 실험은 임시 폴더에 만든 빈 저장소에서, 5절의 `dependencyInsight`는 이 레포에서 돌렸다(Gradle 8, Spring Boot 3.5.15). 초안을 검토자 셋(초보 독자, 사실 · 실험, 실무)이 읽고 지적한 것을 반영했다.

---

## 1. 보안이란 무엇인가 — 무엇을, 누구로부터, 어디까지

1절의 지도: 1-1은 **무엇을** 지키나, 1-2는 "지켰다"의 **판정 기준**(조건 1 ~ 6), 1-3은 요청 하나가 지나는 **길**(관문 ① ~ ⑦), 1-4는 만드는 **시간 순서**(단계 넷), 1-5는 원칙 둘이다. 동그라미 번호는 관문에만 쓰고, 조건은 "조건 4"처럼 숫자로 부른다.

### 1-1. 지킬 것 셋, 그리고 그것을 받치는 셋

보안은 정보와 서비스에 대해 **세 가지가 깨지지 않게** 하는 일이다. 앞 글자를 따서 CIA라고 부른다(출처: NIST [FIPS 199](https://csrc.nist.gov/pubs/fips/199/final)의 세 보안 목표).

| 지킬 것                     | 한 줄                             | 깨지면 — 1년 차가 듣는 사고                                 |
| --------------------------- | --------------------------------- | ----------------------------------------------------------- |
| **기밀성**(Confidentiality) | 볼 자격이 없는 사람은 못 본다     | 회원 정보 유출, 로그에 찍힌 비밀번호, 남의 주문 내역이 보임 |
| **무결성**(Integrity)       | 고칠 자격이 없는 사람은 못 고친다 | 결제 금액을 바꿔 보내 1원에 결제, 남의 글 수정 · 삭제       |
| **가용성**(Availability)    | 쓸 사람은 쓸 때 쓸 수 있다        | 요청 폭주로 서비스 마비, 디스크가 차서 멈춤                 |

이 셋을 지키려면 시스템이 상대를 알아야 한다. 그래서 세 가지가 붙는다.

| 받치는 것           | 묻는 질문             | Spring에서 보이는 곳                                                                                                                   |
| ------------------- | --------------------- | -------------------------------------------------------------------------------------------------------------------------------------- |
| **인증**            | 너는 누구냐           | 로그인, `Authorization` 헤더. 실패하면 401                                                                                             |
| **인가**            | 그 일을 해도 되냐     | 두 겹이다. 입구에서 "이 기능을 써도 되나"(역할, `hasRole`, 실패하면 403)와, 데이터를 꺼낸 뒤 "이 데이터의 주인인가"(소유, 서비스 코드) |
| **추적**(감사 로그) | 누가 언제 무엇을 했나 | "관리자 kim이 10:02에 회원 3번을 삭제" 같은 기록. 사고 뒤 원인을 찾고, "내가 안 했다"고 잡아뗄 수 없게 한다(부인 방지)                 |

인증과 인가가 Spring에서 어떻게 도는지는 [Security 필터 체인 노트](../security-chain/concept.md) 3절(401과 403)에 실험으로 있다.

**예측**: 아래 다섯 사고는 CIA 중 무엇이 깨진 것일까? 받치는 셋(인증 · 인가 · 추적) 중 무엇이 모자랐는지도 골라 본다. **셋으로 설명이 안 되면** 무엇이 더 필요했는지 적는다.

- (가) 회원 테이블이 통째로 밖에 올라왔다. 비밀번호 칸은 SHA-256 값이었다.
- (나) 주문 API에 `"price": 1`을 직접 넣어 보냈더니 그대로 결제됐다.
- (다) 로그인 API에 1초에 수천 번 요청이 와서 서버가 응답하지 못했다.
- (라) 로그인한 사용자가 주소의 `/orders/1001`을 `/orders/1002`로 바꿨더니 남의 주문이 보였다.
- (마) 운영 DB에서 회원 수백 명이 지워졌는데, 누가 지웠는지 알 수 없다.

<details>
<summary>답 펼치기</summary>

- (가) **기밀성**. 받치는 셋으로는 설명이 안 된다. 모자란 것은 저장 보호다. SHA-256만으로는 부족하다([3절 솔트와 느린 해시](#3-비밀번호는-암호화가-아니라-해시--솔트와-느린-해시)).
- (나) **무결성**. 이것도 셋 밖이다. 서버가 가격을 DB에서 다시 정하지 않고 클라이언트가 보낸 값을 믿었다.
- (다) **가용성**. 셋 밖이다. 시도 횟수 제한이 없었다. 비밀번호 해시가 느릴수록 로그인 폭주는 더 아프다([Security 노트 7절](../security-chain/concept.md#7-비밀번호-해시는-일부러-느리다)).
- (라) **기밀성**. 모자란 것은 **인가**(소유 확인)다. 로그인(인증)은 했지만 "이 주문이 네 것이냐"를 묻지 않았다.
- (마) **무결성**. 모자란 것은 **추적**이다. 기록이 없으면 누가 언제 지웠는지 모른다. 최소 권한(1-5)이었다면 지울 수 있는 사람부터 적었다.

</details>

(가) · (나) · (다)처럼 받치는 셋으로 설명이 안 되는 사고가 절반이 넘는다. 인증 · 인가 · 추적은 출발점이고, 저장 · 입력 · 양에 대한 대책이 따로 필요하다. [1-3 요청 하나가 지나는 관문](#1-3-요청-하나가-지나는-관문)이 그 목록이다.

(라)가 가장 흔하다. 로그인을 붙이면 "누구냐"는 풀리지만 "이 데이터를 봐도 되냐"는 코드가 따로 물어야 한다. OWASP Top 10(웹 앱의 흔한 취약점 순위. 출처: [OWASP Top 10:2025](https://top10.owasp.org/2025/))에서 1위가 바로 이 **접근 통제 실패**(Broken Access Control)다. 이 장의 2절(주입)은 5위, 3절(암호 실패)은 4위, 4절의 "새는 로그 · 기록 없음"은 9위(로깅 · 경보 실패), 4절의 예외 메시지는 10위(예외 상황 처리 실수)와 닿는다. **2위는 설정 실수, 3위는 의존성(소프트웨어 공급망)** 이다. 코드 밖의 구멍이 위쪽에 있다는 뜻이고, [5절 의존성 · 설정](#5-남이-만든-코드와-설정의-구멍--의존성--설정)에서 짧게 본다.

### 1-2. "보안을 지켰다"고 말할 수 있을 때

**완벽한 보안은 없다.** 그래서 "보안을 지켰다"는 말은 "아무도 못 뚫는다"가 아니라, 아래 여섯 줄에 답할 수 있다는 뜻이다. 로그인만 붙인 앱은 조건 4(대책)의 한 칸을 채운 것이다.

| 조건                                 | 묻는 것                                                            | 예                                                                          | 이 장         |
| ------------------------------------ | ------------------------------------------------------------------ | --------------------------------------------------------------------------- | ------------- |
| 1. 무엇을 지키나(자산)               | 새면 · 바뀌면 · 멈추면 곤란한 것이 무엇인가                        | 비밀번호, 개인정보, 결제, 서비스 자체                                       | 1-1           |
| 2. 누구로부터(위협)                  | 누가 해를 끼칠 수 있나                                             | 밖의 공격자, 권한이 있는 내부 사용자, **실수**(잘못 올린 커밋 하나)         | 4절           |
| 3. 어디로 들어오나(공격 면)          | 공격자가 손댈 수 있는 입구는 어디인가                              | 요청 파라미터 · 헤더, 로그, 저장소, 설정(Actuator 노출 · 오류 응답), 의존성 | 2 · 4 · 5절   |
| 4. 대책이 있다                       | 입구마다 무엇으로 막나                                             | `PreparedStatement`, 느린 해시, 비밀값을 코드 밖으로                        | 2 ~ 5절       |
| 5. 실제로 막히는지 확인했다          | 공격 입력을 넣어 봤나                                              | 공격 입력을 테스트에 넣어 결과를 본다                                       | 2 · 3절       |
| 6. 뚫렸을 때 알아채고 대응할 수 있다 | 기록과 탐지가 있나, 그 기록은 믿을 만한가, 누가 무엇을 바꾸고 끊나 | 감사 로그, 로그인 실패 급증 알림, 비밀값 교체 · 토큰 무효화 · 패치          | 2-3 · 4 · 5절 |

조건 5가 자주 빠진다. 대책을 "넣었다"와 "막힌다"는 다르다. [2절 SQL 주입](#2-입력이-코드가-될-때--sql-주입과-로그-주입)에서 평범한 입력과 공격 입력을 같은 코드에 넣어 직접 확인한다.

**예측**: 로그인한 사용자가 자기 주문 하나를 보는 `GET /orders/{id}`가 있다. 조건 1 ~ 3을 한 줄씩 적어 본다.

<details>
<summary>답 펼치기(예시)</summary>

- 조건 1 자산: 주문 내역(받는 사람 이름 · 주소 · 전화번호, 결제 금액). 개인정보다.
- 조건 2 위협: 로그인한 **다른 사용자**(가장 흔하다), 로그인 안 한 사람, 주소를 로그에 남기는 내 코드(실수).
- 조건 3 공격 면: 경로의 `{id}`(숫자를 바꿔 본다, 1-1의 (라)), 인증 토큰, 응답(필요 없는 칸까지 내보내나), 이 요청을 찍는 로그.

여기서 바로 대책이 나온다. 주문을 꺼낸 뒤 주인이 요청한 사용자인지 확인하고, 응답에는 필요한 칸만 담고, 로그에는 id만 찍는다.

</details>

### 1-3. 요청 하나가 지나는 관문

요청 하나가 들어와 응답이 나갈 때까지, 보안은 관문 여러 개로 나뉘어 있다.

```text
클라이언트
   │  ① 전송 보호 ─ HTTPS: 가는 길에서 엿보기 · 바꿔치기를 막는다
   ▼
[ ② 인증 ] 너는 누구냐 ──────────────────── 실패 → 401
   ▼
[ ③ 인가(입구) ] 이 기능을 써도 되나(역할 · URL) ── 실패 → 403
   ▼
[ ④ 입력 검증 ] 값이 말이 되나(형식 · 범위 · 허용 목록) ── 실패 → 400
   ▼
[ ⑤ 처리 · 저장 보호 ]
   · 데이터를 꺼낸 뒤 주인 확인 ──────────── 남의 것 → 403 또는 404
   · SQL은 자리표시자로, 비밀번호는 해시, 민감 정보는 암호화
   ▼
[ ⑥ 응답 ] 오류 메시지에 내부 정보(스택 · SQL · 비밀값)가 새지 않게
   ▼
[ ⑦ 기록 ] 누가 무엇을 했나 ─ 단, 기록에 비밀값은 남기지 않는다
```

- 관문 ① 전송 보호: [4-2절](#4-2-https가-지켜-주는-것--못-지켜-주는-것)의 "HTTPS가 지켜 주는 것" 표
- 관문 ② 인증 · ③ 인가: [Security 필터 체인](../security-chain/concept.md) 3절(401 · 403), 4절(CSRF)
- 관문 ④ 입력 검증: [예외가 HTTP 응답이 될 때](../error-response/concept.md) 3절(`@Valid`), 이 장 2-1절(허용 목록)
- 관문 ⑤ 처리 · 저장 보호: 이 장 2절(자리표시자) · 3절(해시), [MyBatis 2절 `#{}`와 `${}`](../mybatis/concept.md#2-와---서버는-무엇을-받나), [Security 노트 7절](../security-chain/concept.md#7-비밀번호-해시는-일부러-느리다)(bcrypt)
- 관문 ⑥ 응답: [예외가 HTTP 응답이 될 때](../error-response/concept.md) 2절(Boot의 기본 오류 응답) · 4절(한 형식 만들기), 이 장 [5-2절 설정](#5-2-설정--기본값을-내가-여는-곳)
- 관문 ⑦ 기록: 이 장 [2-3절 로그 주입](#2-3-로그-주입--입력의-줄바꿈이-가짜-줄을-만든다) · [4절 비밀값이 새는 길](#4-비밀값이-새는-길--tostring--예외-메시지--깃), [관측 비용](../observability/concept.md) 3절(로그 한 줄)

관문은 순서가 있다. 누구인지 모르면 권한을 물을 수 없다. 두 가지는 따로 기억한다.

- **관문 ④ 입력 검증은 SQL 주입을 막지 못한다.** 검증은 형식 · 범위를 거를 뿐이다. 이름 칸에 따옴표가 든 값은 형식상 멀쩡할 수 있다. 주입은 SQL을 만드는 자리(관문 ⑤)에서 자리표시자가 막는다(2절). 검증과 자리표시자는 **다른 겹**이다(1-5의 심층 방어).
- **"이 주문이 네 것이냐"는 입구의 필터에서 물을 수 없다.** 주문을 꺼내 봐야 주인을 안다. 그래서 관문 ⑤ 안, 서비스 코드에서 묻는다. 남의 것에는 403 대신 404를 주는 곳도 많다. 그 id가 있는지조차 알려 주지 않으려는 것이다([RFC 9110 15.5.4절](https://www.rfc-editor.org/rfc/rfc9110#section-15.5.4)이 허용하는 방식이다).

### 1-4. 만드는 과정의 단계

관문은 코드 한 곳이 아니라 만드는 과정 전체에서 챙긴다.

| 단계 | 하는 일                                                      | 1년 차가 할 수 있는 것                                                                                                        |
| ---- | ------------------------------------------------------------ | ----------------------------------------------------------------------------------------------------------------------------- |
| 설계 | 기능을 만들기 전에 1-2의 조건 1 ~ 3을 적어 본다(위협 모델링) | "이 API는 남의 데이터를 볼 수 있나?"를 설계 리뷰에서 묻는다                                                                   |
| 구현 | 입구마다 대책을 넣는다                                       | 이 장 2 ~ 4절. 자리표시자, 해시, 비밀값을 코드 밖으로                                                                         |
| 점검 | 코드 리뷰, 의존성 취약점 점검, 비밀값 검사                   | PR에서 `+ "'"` · `${}` · `toString` · 커밋된 비밀번호를 지적한다. 취약점 알림이 오면 어디서 들어온 라이브러리인지 찾는다(5절) |
| 운영 | 보안 패치 적용, 비밀값 교체, 사고 대응                       | 새어 나간 비밀값은 지우는 게 아니라 **바꾼다**(4절). Spring Boot 패치 버전을 올린다(5절)                                      |

점검 · 운영 단계의 의존성 이야기는 5절에서 실제 명령으로 본다. 점검 도구를 고르고 CI에 붙이는 일은 "지금은 건너뛰어도 되는 것" 표에 두었다.

### 1-5. 원칙 둘

- **심층 방어**([NIST 용어집 defense-in-depth](https://csrc.nist.gov/glossary/term/defense_in_depth)): 한 겹이 뚫려도 다음 겹이 막게 여러 겹을 둔다. 2절의 주입을 자리표시자로 막고, 그래도 앱의 DB 계정에는 `DROP` 권한을 주지 않는다. 3절의 해시는 DB가 이미 털린 뒤를 위한 겹이다.
- **최소 권한**([NIST 용어집 least privilege](https://csrc.nist.gov/glossary/term/least_privilege)): 사람 · 프로그램 · 계정에 필요한 만큼만 준다. 조회만 하는 배치는 읽기 전용 계정으로, 운영 DB 쓰기 권한은 꼭 필요한 사람만. 뚫렸을 때 피해의 크기를 정하는 것이 이 원칙이다.

---

## 2. 입력이 코드가 될 때 — SQL 주입과 로그 주입

> 1-2의 조건 3 공격 면(요청 파라미터) · 조건 4 대책 · 조건 5 확인. 1-3의 관문 ⑤ 처리(SQL은 자리표시자로). 입구의 관문 ④ 입력 검증과는 다른 겹이다.

SQL은 데이터(`'alice'`)와 코드(`WHERE`, `OR`, `--`)가 한 문자열에 섞인다. 사용자 입력을 문자열로 이어 붙이면, 입력 안의 따옴표가 데이터를 끝내고 그 뒤가 **코드로** 읽힌다. 이것이 SQL 주입(SQL injection)이다.

실험은 H2 메모리 DB에 `users` 테이블을 만들고 세 명을 넣는다.

```text
id | name  | pw
 1 | alice | apple
 2 | bob   | banana
 3 | carol | cherry
```

(실제로는 비밀번호를 이렇게 두지 않는다. [3절 해시 · 솔트](#3-비밀번호는-암호화가-아니라-해시--솔트와-느린-해시)의 주제다. 여기서는 주입만 본다.)

로그인 조회를 두 가지로 쓴다.

```java
// 설명용 예시 (레포에 없음) — 실제 코드는 SecurityDemo.java · section2()
// (1) 문자열 이어 붙이기
String sql = "SELECT name FROM users WHERE name = '" + name
           + "' AND pw = '" + pw + "'";
statement.executeQuery(sql);

// (2) 자리표시자 — PreparedStatement
PreparedStatement p = c.prepareStatement(
        "SELECT name FROM users WHERE name = ? AND pw = ?");
p.setString(1, name);
p.setString(2, pw);
```

입력은 넷이다. 정상, 틀린 비밀번호, 그리고 공격 입력 둘.

| name          | pw            |
| ------------- | ------------- |
| `alice`       | `apple`       |
| `alice`       | `wrong`       |
| `' OR '1'='1` | `' OR '1'='1` |
| `alice' --`   | `x`           |

(`--`는 줄 끝까지 주석이다 — [H2 문법 "Comment"](https://h2database.com/html/grammar.html#comment). MySQL은 `--` 뒤에 공백이 있어야 주석이라 `alice' -- `처럼 끝에 공백을 두거나 `#`을 쓴다 — [MySQL 8.4 Comments](https://dev.mysql.com/doc/refman/8.4/en/comments.html))

**예측**: 네 입력에 대해 (1)과 (2)는 각각 몇 명을 돌려줄까? 셋째 · 넷째 입력이 특히 궁금하다. (1)에서 셋째는 0명 · 1명 · 3명 중 어느 것일까?

**실험 준비** — 위 표의 세 명을 H2 메모리 DB(`jdbc:h2:mem:sec11`)의 `users` 테이블에 넣고, 네 입력을 (1) · (2) 두 방식에 차례로 넣는다. 같은 실행이 2-1절의 (3) · (4)와 2-3절의 (5) 단락까지 찍는다.

```bash
# SecurityDemo.java · main() → section2()
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.SecurityDemo -Pargs=2
```

<details>
<summary>답 펼치기</summary>

```text
## (1) 문자열 이어 붙이기 — Statement
name=alice | pw=apple
  WHERE name = 'alice' AND pw = 'apple'
  → [alice]
name=alice | pw=wrong
  WHERE name = 'alice' AND pw = 'wrong'
  → []
name=' OR '1'='1 | pw=' OR '1'='1
  WHERE name = '' OR '1'='1' AND pw = '' OR '1'='1'
  → [alice, bob, carol]
name=alice' -- | pw=x
  WHERE name = 'alice' --' AND pw = 'x'
  → [alice]

## (2) 자리표시자 — PreparedStatement
name=alice | pw=apple → [alice]
name=alice | pw=wrong → []
name=' OR '1'='1 | pw=' OR '1'='1 → []
name=alice' -- | pw=x → []
```

출력 읽는 법: `##`로 시작하는 줄이 단락 머리다. (1)은 입력 하나에 세 줄이다. 넣은 입력, 그 입력으로 만들어진 SQL(앞의 `SELECT name FROM users`는 빼고 `WHERE`부터 찍는다), `→` 뒤의 돌려받은 이름 목록이다. (2)는 SQL 모양이 늘 같아서 입력과 결과만 한 줄에 찍는다. `[]`는 0명이다.

</details>

- **평범한 입력에서는 둘이 똑같다.** 정상 · 틀린 비밀번호 테스트만 하면 (1)의 문제가 안 보인다. 1-2의 조건 5 "공격 입력을 넣어 봤나"가 여기서 갈린다.
- **셋째 입력은 세 명 전부.** 만들어진 SQL을 보면 입력의 `'`가 문자열을 닫고 `OR '1'='1'`이 조건이 됐다. `AND`가 `OR`보다 먼저 묶이므로([MySQL 8.4 연산자 우선순위](https://dev.mysql.com/doc/refman/8.4/en/operator-precedence.html)) `name = '' OR ('1'='1' AND pw = '') OR '1'='1'`이고, 마지막 `'1'='1'`이 늘 참이다. 로그인 코드가 "1명 이상이면 첫 사람으로 로그인"이라면 alice로 들어간다.
- **넷째 입력은 비밀번호 없이 alice.** `--`가 뒤의 비밀번호 조건을 주석으로 지웠다. 이름 하나만 알면 된다.
- **(2)는 넷 다 문자 그대로 비교했다.** `?` 자리에 들어간 값은 SQL의 모양을 바꾸지 못하고 값 하나로만 쓰인다. 이름이 정말로 `' OR '1'='1`인 사람을 찾았고, 없으니 0명이다. 어떻게 값으로 만드는지는 드라이버마다 다르다. H2는 값을 따로 받고, MySQL 드라이버는 기본 설정([Connector/J `useServerPrepStmts`](https://dev.mysql.com/doc/connector-j/en/connector-j-connp-props-prepared-statements.html) 기본값 `false`)에서 값을 문자열 리터럴 하나로 감싸 끼워 한 문장으로 보낸다([MyBatis 노트 2절 서버는 무엇을 받나](../mybatis/concept.md#2-와---서버는-무엇을-받나)). 어느 쪽이든 따옴표 처리(이스케이프)를 내가 손으로 하지 않고 드라이버 · DB가 맡으니 빠뜨릴 일이 없다.

JPA의 `@Query`와 Spring Data 메서드 이름 쿼리, MyBatis의 `#{}`는 모두 (2)로 간다. **(1)이 생기는 곳은 문자열을 직접 만드는 곳이다.** JPQL을 `+`로 잇거나, MyBatis에서 `${}`를 쓰거나([MyBatis 문서 "String Substitution"](https://mybatis.org/mybatis-3/sqlmap-xml.html)), `JdbcTemplate`에 이어 붙인 SQL을 넘길 때. MyBatis의 `#{}` · `${}`가 서버에 무엇을 보내는지는 [MyBatis 노트 2절](../mybatis/concept.md#2-와---서버는-무엇을-받나)이 MySQL 일반 로그로 보여 준다. 실무에서 `${}`가 가장 많이 끼어드는 곳은 검색의 `LIKE '%${q}%'`와 `IN (${ids})`다. 둘 다 `#{}`로 쓰는 법이 그 노트 [2-1절](../mybatis/concept.md#2-1-like도-로-쓸-수-있다) · [2-4절](../mybatis/concept.md#2-4-in-목록--쉼표-문자열-하나를-넘기면)에 있다.

### 2-1. `?`로 못 넣는 곳 — 정렬 칸은 허용 목록으로

자리표시자는 **값** 자리에만 쓴다. 테이블 이름 · 열 이름 · `ASC`/`DESC` 같은 SQL의 모양은 `?`로 못 넣는다. 화면의 "이름순 · 최신순" 정렬이 대표적이다. 시험 삼아 열 이름을 `?`에 넣어 봤다. 같은 실행(`-Pargs=2`)의 (3) 단락이다. `SELECT name FROM users ORDER BY ? DESC`의 `?`에 `name`과 `pw`를 차례로 넣고, 실패하면 예외 이름과 메시지 첫 줄을 찍는다.

```text
## (3) ORDER BY ? — 열 이름을 값으로 넣으면
ORDER BY ?(name) → JdbcSQLDataException
  Data conversion error converting "name"
ORDER BY ?(pw) → JdbcSQLDataException
  Data conversion error converting "pw"
```

H2는 `ORDER BY ?`의 값을 "몇 번째 열"이라는 숫자로 읽으려다 실패했다. DB마다 다르게 실패한다. MySQL은 문자열 `'name'`이라는 상수로 정렬해서 오류 없이 **정렬이 안 된 채로** 돌려준다([MyBatis 노트 2-2절](../mybatis/concept.md#2-2-order-by-자리--열-이름을-받을-때)). 어느 쪽이든 열 이름은 SQL 문자열에 넣을 수밖에 없다.

그래서 **들어온 값을 SQL에 넣지 않고, 열쇠로만 쓴다.** SQL 조각은 코드 안에만 있다.

```java
// SecurityDemo.java · SORTS — 아래 세 줄은 section2()를 줄인 설명용
static final Map<String, String> SORTS = Map.of(
        "name", "name",
        "newest", "id DESC");

String orderBy = SORTS.get(sort);          // 화면이 보낸 값은 찾기에만 쓴다
if (orderBy == null) → 400으로 거절
"SELECT name FROM users ORDER BY " + orderBy
```

같은 실행의 (4) 단락은 `sort` 값 셋을 차례로 넣은 결과다.

```text
## (4) 허용 목록 — 들어온 값은 열쇠로만 쓴다
sort=name → ORDER BY name → [alice, bob, carol]
sort=newest → ORDER BY id DESC → [carol, bob, alice]
sort=pw; DROP TABLE users → 거절(400)
```

`+`로 잇는 줄이 남아 있지만 이어 붙는 것은 코드가 정한 두 문자열 중 하나다. 입력이 무엇이든 SQL에 들어갈 수 없다. 반대로 "위험한 글자(`;` · `'` · `--`)를 막는" 금지 목록은 빠뜨린 글자 하나로 뚫린다. 고를 수 있는 값이 정해진 곳은 늘 허용 목록이다.

### 2-2. 직접 해 보기

`SecurityDemo`의 `SORTS`에 `"oldest"` → `"id"`를 더하고, `section2()`의 (4) 단락 `List.of("name", "newest", …)`에 `"oldest"`와 `"name DESC"`를 넣어 돌린다. 돌리기 전에 두 줄의 결과를 먼저 적는다.

<details>
<summary>답 펼치기</summary>

`sort=oldest → ORDER BY id → [alice, bob, carol]`, `sort=name DESC → 거절(400)`. `name DESC`는 SQL로는 멀쩡하지만 허용 목록의 열쇠가 아니다. 내림차순을 열고 싶으면 `"name_desc"` 같은 열쇠를 하나 더 만든다. 입력이 SQL처럼 생겼는지는 묻지 않는다.

</details>

### 2-3. 로그 주입 — 입력의 줄바꿈이 가짜 줄을 만든다

입력이 코드가 되는 곳은 SQL만이 아니다. 로그도 "한 줄 = 한 사건"이라는 문법이 있다. 로그인 실패를 이렇게 찍는다고 하자.

```java
// 설명용 예시 (레포에 없음) — 실제 코드는 SecurityDemo.java · logFail()
log.warn("로그인 실패 user=" + user);
```

공격자가 아이디 칸에 줄바꿈이 든 값을 보낸다(HTTP 본문 · JSON에는 `\n`을 넣을 수 있다). 실험은 `mallory` + 줄바꿈 + `INFO  로그인 성공 user=admin`을 넣었다. 같은 실행의 (5) 단락이고, 로거 대신 `logFail()`이 `System.out`에 `WARN  로그인 실패 user=` 뒤에 입력을 붙여 찍는다. `--`로 시작하는 줄은 어느 방식인지 알리는 머리다.

```text
## (5) 로그 주입 — 입력의 줄바꿈
-- 그대로 찍기
WARN  로그인 실패 user=mallory
INFO  로그인 성공 user=admin
-- 줄바꿈을 \n 글자로 바꿔 찍기
WARN  로그인 실패 user=mallory\nINFO  로그인 성공 user=admin
```

로그를 보는 사람에게는 admin이 로그인에 성공한 것처럼 보인다. 1-2의 조건 6 "그 기록은 믿을 만한가"가 깨졌다. 사고 뒤 로그로 원인을 찾으려 할 때 가짜 줄이 섞여 있으면 추적이 흔들린다.

막는 법은 둘이다([OWASP Logging Cheat Sheet "Log Injection"](https://cheatsheetseries.owasp.org/cheatsheets/Logging_Cheat_Sheet.html#log-injection)). 로그에 넣기 전에 `\r` · `\n`을 보이는 글자로 바꾸거나(위 둘째 줄), 로그를 JSON 형식으로 내서 값 안의 줄바꿈이 `\n`으로 이스케이프되게 한다. 로그를 JSON으로 내는 법은 [관측 비용 노트](../observability/concept.md)와 [Spring Boot 3.5 "Structured Logging"](https://docs.spring.io/spring-boot/3.5/reference/features/logging.html#features.logging.structured)에 있다.

---

## 3. 비밀번호는 암호화가 아니라 해시 — 솔트와 느린 해시

> 1-2의 조건 4 대책 · 조건 5 확인. 1-3의 관문 ⑤ 저장 보호. 1-5의 심층 방어(DB가 털린 뒤의 겹).

DB는 언젠가 털릴 수 있다고 보고 설계한다. 그때 비밀번호 칸이 평문이면 모든 사용자의 비밀번호가 그대로 나간다. 사람들은 같은 비밀번호를 여러 사이트에 쓰니 피해가 그 서비스에서 끝나지 않는다.

먼저 세 단어를 가른다.

| 무엇       | 되돌릴 수 있나               | 쓰는 곳                                      |
| ---------- | ---------------------------- | -------------------------------------------- |
| **인코딩** | 누구나. 열쇠가 없다          | 전송 형식 맞추기(Base64, URL 인코딩)         |
| **암호화** | 열쇠가 있는 사람만           | 나중에 원문이 필요한 것(카드 정보, 개인정보) |
| **해시**   | 아무도. 되돌리는 함수가 없다 | 원문이 필요 없고 "같은지"만 보면 되는 것     |

비밀번호는 서버가 원문을 알 필요가 없다. 로그인할 때 들어온 비밀번호를 같은 방식으로 해시해 저장된 값과 같은지만 보면 된다. 그래서 **해시**다. 암호화로 저장하면 열쇠가 함께 털리는 순간 전부 풀린다.

3절 실험 출력의 마지막 단락 (5)가 셋을 나란히 보여 준다(2절 출력의 (5)와는 다른 단락이다).

```text
## (5) 인코딩 · 암호화 · 해시
Base64 → YXBwbGU= → 디코딩(열쇠 없이) → apple
AES → Fz4pP/YDa9gi/NXHMIq9us38luDx → 열쇠로 복호화 → apple
AES 다른 열쇠로 복호화 → AEADBadTagException
SHA-256 → 3a7bd3e2360a3d29eea436fc… → 되돌리는 함수가 없다
```

`YXBwbGU=`처럼 읽을 수 없어 보이는 값이 Base64면 누구나 한 줄로 되돌린다([RFC 4648 4절](https://www.rfc-editor.org/rfc/rfc4648#section-4), 열쇠가 없는 변환이다). "비밀번호를 Base64로 바꿔 저장했다", "토큰을 Base64로 감췄다"는 보안이 아니다. 흔히 쓰는 서명만 한 JWT(JWS)의 본문도 Base64url이라 누구나 읽는다([RFC 7519 3절](https://www.rfc-editor.org/rfc/rfc7519#section-3)). 서명은 위조를 막을 뿐 내용을 가리지 않으니, 개인정보를 JWT에 넣지 않는다.

`AEADBadTagException`은 복호화할 때 인증 태그를 검증하지 못했다는 예외다([JDK 21 API](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/javax/crypto/AEADBadTagException.html)). 여기서는 열쇠가 틀려 복호화가 거절됐다. 열쇠 없이는 원문을 못 얻는다. (AES 줄의 암호문은 돌릴 때마다 다르다. 실험이 열쇠와 IV — 암호화할 때마다 새로 섞는 무작위 시작값 — 를 매번 새로 만들어서다.)

그런데 해시도 그냥 쓰면 안 된다.

**예측**:

1. alice와 bob이 둘 다 비밀번호 `apple`을 쓴다. SHA-256 해시값은 같을까, 다를까?
2. SHA-256 한 번은 이 맥에서 1µs쯤 걸린다. 비밀번호 전용 느린 해시 PBKDF2를 60만 번 반복([OWASP가 PBKDF2-HMAC-SHA256에 권하는 값](https://cheatsheetseries.owasp.org/cheatsheets/Password_Storage_Cheat_Sheet.html#pbkdf2))으로 돌리면 한 번에 얼마나 걸릴까? (가) 1ms 안팎 (나) 50ms 안팎 (다) 0.5초 안팎

**실험 준비** — (1)은 두 사람의 `apple`을 SHA-256으로 해시한다. (2)는 사람마다 16바이트 무작위 솔트를 앞에 붙인다. (3)은 솔트 없는 `apple`의 해시값을 후보 여섯 개(`123456` · `password` · `qwerty` · `iloveyou` · `apple` · `dragon`)와 차례로 맞혀 본다. (4)는 솔트를 붙인 `apple`을 SHA-256 한 번과 PBKDF2(HMAC-SHA256) 반복 1,000 · 1만 · 10만 · 60만 번으로 해시하는 시간을 잰다. 예열한 뒤 21번 재서 중앙값을 쓰고, SHA-256은 1,000번을 묶어 1회 평균을 낸다.

```bash
# SecurityDemo.java · main() → section3()
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.SecurityDemo -Pargs=3
```

<details>
<summary>답 펼치기</summary>

```text
## (1) SHA-256 — 같은 비밀번호를 쓰는 두 사람
alice apple → 3a7bd3e2360a3d29eea436fcfb7e44c7…
bob   apple → 3a7bd3e2360a3d29eea436fcfb7e44c7…

## (2) 사람마다 다른 솔트를 앞에 붙이면
alice salt=c48ab151287c… → f3c4a896e942ae61b7151c0d53b59e57…
bob   salt=05fbd44aec04… → 1d91fc23389da9343d0763c3958bbc29…

## (3) 사전 대입 — 솔트 없는 SHA-256 값 되돌리기
찾음: apple (5번째 후보)

## (4) 1회 시간 — 예열 뒤 21번 잰 중앙값
방식                      1회  1초에 몇 번
SHA-256 x1              1.3µs      749,583
PBKDF2 x1,000           1.7ms          573
PBKDF2 x10,000         11.6ms           85
PBKDF2 x100,000        93.5ms           10
PBKDF2 x600,000       521.8ms            1
```

출력 읽는 법: 해시값은 16진수 앞 32글자, 솔트는 앞 12글자만 찍고 `…`로 줄였다. (4) 표의 `1회`는 한 번 해시하는 시간의 중앙값, `1초에 몇 번`은 1초를 그 시간으로 나눈 값이다.

세 번 돌린 범위: SHA-256 1.1 ~ 1.4µs, PBKDF2 1,000번 1.2 ~ 1.7ms, 1만 번 9.1 ~ 11.6ms, 10만 번 93 ~ 95ms, 60만 번 **522 ~ 580ms**. 솔트 · 해시값은 돌릴 때마다 다르다.

</details>

**1. 같다.** 해시는 같은 입력에 늘 같은 값을 낸다. 그래서 DB를 보면 "alice와 bob은 비밀번호가 같다"가 보이고, 한 사람의 비밀번호를 알면 다른 사람 것도 안다.

더 큰 문제는 (3)이다. 해시를 되돌리는 함수는 없지만, **맞혀 볼 수는 있다.** 흔한 비밀번호 목록(사전)을 하나씩 해시해서 털린 값과 같은지 본다. 실험은 후보 여섯 개 중 다섯 번째에서 찾았다. 실제 사전은 유출 사고에서 모인 수억 개짜리이고, 흔한 비밀번호의 SHA-256 값을 미리 계산해 둔 표도 돌아다닌다.

**솔트**(salt)는 사용자마다 다른 무작위 값이다. 비밀번호 앞에 붙여 해시하고, 해시값 옆에 그대로 저장한다(비밀이 아니다). (2)처럼 같은 `apple`이 서로 다른 값이 된다. 미리 계산한 표가 쓸모없어지고([OWASP "Salting"](https://cheatsheetseries.owasp.org/cheatsheets/Password_Storage_Cheat_Sheet.html#salting)), 공격자는 사용자마다 따로 맞혀 봐야 한다.

**2. (다), 0.5초 남짓.** 솔트가 있어도 SHA-256은 너무 빠르다. 이 맥의 코어 하나로 1초에 수십만 ~ 100만 번 남짓 맞혀 본다(매번 해시 객체를 만드는 시간까지 넣은 값이라, 해시만 재면 더 빠르다). 비밀번호 전용 해시(PBKDF2 · bcrypt · Argon2)는 **반복 횟수로 일부러 느리게** 만든다. 반복이 10배면 시간도 대략 10배다(1만 → 10만 → 60만 번이 10ms → 93ms → 0.5초대).

얼마나 차이 나는지 위 숫자로 계산해 보면(실측이 아니라 계산이다), 후보 1억 개를 맞혀 보는 데 코어 하나로

- SHA-256(1회 1.3µs): 약 130초, 2분 남짓
- PBKDF2 60만 번(1회 약 0.55초): 약 5,500만 초, **1년 반 넘게**

공격자는 GPU를 여러 장 쓰니 실제로는 둘 다 훨씬 빨라진다. 그래도 **비율**은 남는다. 같은 장비로 몇 분이 몇 년이 된다.

느린 해시의 값은 로그인 한 번에도 그대로 든다. 60만 번이면 로그인 요청 하나에 CPU 0.5초다. 그래서 반복 횟수는 "로그인 시간이 견딜 만한 한도 안에서 가장 크게" 정하고, 로그인 주소에는 시도 횟수 제한을 둔다(1-1 예측의 (다)). (이 실험의 PBKDF2는 JDK 내장 구현이다. 라이브러리 구현은 같은 반복에서 더 빠를 수 있어, 반복 수는 쓰는 구현으로 직접 재서 정한다.)

**무엇을 고르나.** 실험이 PBKDF2인 것은 JDK에 내장돼 있어서다. 새로 고른다면 권고 순서는 Argon2id → scrypt → bcrypt → PBKDF2이고, PBKDF2는 FIPS 인증 같은 규정이 요구할 때 쓴다(출처: [OWASP Password Storage Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Password_Storage_Cheat_Sheet.html)). 60만 번은 PBKDF2-HMAC-SHA256을 **쓴다면**의 값이다.

**실제 Spring 앱에서는 직접 만들지 않는다.** `PasswordEncoder`가 솔트 생성 · 저장 형식 · 비교를 다 한다(`PasswordEncoderFactories.createDelegatingPasswordEncoder()`가 만드는 기본 위임 인코더는 bcrypt로 인코딩한다. [Spring Security 6.5 `PasswordEncoderFactories`](https://docs.spring.io/spring-security/reference/6.5/api/java/org/springframework/security/crypto/factory/PasswordEncoderFactories.html)). 두 가지를 같이 기억한다.

- bcrypt 결과 문자열(`$2a$10$` + 솔트 + 해시)에는 **솔트가 안에 들어 있다**([OpenBSD crypt(3)](https://man.openbsd.org/crypt.3): 비용 뒤에 솔트와 해시를 이어 붙인다). 위에서 "솔트는 옆에 저장한다"고 했지만, bcrypt를 쓰면 솔트 칸을 따로 만들지 않는다.
- 비교는 `encode()`로 다시 만들어 `equals`하지 않고 `matches(입력, 저장값)`로 한다([Spring Security 6.5 "Password Storage"](https://docs.spring.io/spring-security/reference/6.5/features/authentication/password-storage.html)). 솔트가 매번 새로 생기니 `encode()`는 부를 때마다 다른 문자열을 낸다.

bcrypt의 비용 숫자와 그것이 API 처리량의 천장이 되는 장면은 [Security 노트 7절](../security-chain/concept.md#7-비밀번호-해시는-일부러-느리다)에 실측이 있다. 이 절에서 가져갈 것은 "왜 그렇게 생겼나"다. 솔트는 같은 비밀번호를 가리고, 느림은 맞혀 보기를 비싸게 한다.

---

## 4. 비밀값이 새는 길 — toString · 예외 메시지 · 깃

> 1-2의 조건 2 위협 중 **실수** · 조건 3 공격 면(로그 · 저장소) · 조건 6 기록. 1-3의 관문 ⑥ 응답 · 관문 ⑦ 기록.

3절에서 저장을 잘 해도, 비밀번호 원문은 요청이 들어와서 해시되기 전까지 메모리에 있다. 그 사이에 로그 한 줄이 그것을 밖으로 옮긴다. 로그는 보통 DB보다 접근하는 사람이 많고, 오래 남고, 다른 시스템(로그 수집기)으로 복사된다.

가입 요청을 record로 받는다.

```java
// SecurityDemo.java · User — log 줄은 설명용(실제는 section4())
record User(String name, String password) {}

log.info("가입 {}", user);
```

**예측**: 이 로그 한 줄에는 무엇이 찍힐까? (가) `User@1b6d3586` 같은 주소 (나) `User[name=alice]` (다) 비밀번호까지 전부

**실험 준비** — (1)은 `User("alice", "apple123")`를 찍고, 비교용 `SafeUser`(아래 고치는 법에서 본다)도 같이 찍는다. (2)는 `Authorization` 헤더 값 `Bearer hunter2-token`에서 토큰을 `Integer.parseInt`로 숫자로 바꾸려 하고, PIN 검사 `checkPin()`에 `4321-secret`을 넣는다.

```bash
# SecurityDemo.java · main() → section4()
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.SecurityDemo -Pargs=4
```

<details>
<summary>답 펼치기</summary>

```text
## (1) record의 toString
log.info("가입 {}", user) → 가입 User[name=alice, password=apple123]
log.info("가입 {}", safe) → 가입 SafeUser[name=alice, password=***]

## (2) 예외 메시지에 들어가는 입력값
java.lang.NumberFormatException: For input string: "hunter2-token"
java.lang.IllegalArgumentException: PIN 형식이 아님: 4321-secret
```

출력 읽는 법: 실험은 로거 대신 `System.out`에 찍는다. (1)의 `→` 왼쪽은 흉내 낸 로그 호출, 오른쪽은 그 호출이 남길 메시지다. (2)의 줄은 잡은 예외를 그대로 찍은 것으로, `예외 클래스: 메시지` 모양이다.

</details>

**(다) 전부.** record는 `toString`을 자동으로 만들고, 거기에 모든 필드를 넣는다([JDK 21 `Record.toString`](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/Record.html#toString())). Lombok의 `@Data` · `@ToString`도 같다([Lombok `@ToString`](https://projectlombok.org/features/ToString), [`@Data`](https://projectlombok.org/features/Data)). "객체를 통째로 찍는" 디버그 로그 한 줄이 비밀번호 로그가 된다.

고치는 법은 둘이다.

- 비밀값이 든 타입은 `toString`을 재정의해 가린다(위 출력의 `SafeUser`는 같은 두 필드에 `toString`만 재정의해 password를 `***`로 찍는 record다. Lombok이면 그 필드에 `@ToString.Exclude`).
- 더 좋은 것은 **찍을 값을 고르는 것**이다. `log.info("가입 name={}", user.name())`. 객체를 통째로 찍지 않으면 나중에 필드가 늘어도 새지 않는다.

(2)는 예외 메시지다. 첫 줄은 JDK의 `Integer.parseInt`가 만든 메시지인데, **입력값을 그대로 담았다.** `Authorization` 헤더의 토큰을 숫자로 잘못 바꾸려다 실패하면 토큰이 예외 메시지에 들어가고, 그 예외가 로그에 스택 트레이스와 함께 찍힌다. 둘째 줄처럼 내가 만든 예외에 입력값을 넣는 것도 흔하다. 예외 메시지에는 "형식이 아님"까지만 쓰고 값은 빼거나 가린다. 그리고 그 메시지를 **응답**으로 그대로 내보내지 않는다(1-3의 관문 ⑥, [5-2절 설정](#5-2-설정--기본값을-내가-여는-곳)).

`toString`과 예외 메시지보다 실제로 더 많이 새는 곳은 **디버그용으로 켠 로그**다. 개발 중에 켜기 쉽고, 운영에 그대로 따라간다. (실측 없음. 정리 목록이다.)

- **HTTP 클라이언트 전체 로깅**([Feign `Logger.Level.FULL` · `HEADERS`](https://docs.spring.io/spring-cloud-openfeign/reference/spring-cloud-openfeign.html#feign-logging), 헤더를 찍는 `RestTemplate` 인터셉터): `Authorization` 헤더의 토큰과 본문이 찍힌다. 운영에서는 끄고, 헤더를 찍어야 하면 `Authorization`은 가린다.
- **요청 본문 로깅 필터**(`CommonsRequestLoggingFilter`의 [`includePayload`](https://docs.spring.io/spring-framework/docs/6.2.x/javadoc-api/org/springframework/web/filter/AbstractRequestLoggingFilter.html)): 로그인 요청의 비밀번호가 찍힌다. 경로 · 상태 코드 · 시간만 남긴다.
- **SQL 바인드 값 로그**(Hibernate 6 `logging.level.org.hibernate.orm.jdbc.bind=trace`, [Hibernate 6.6 `JdbcBindingLogging`](https://github.com/hibernate/hibernate-orm/blob/6.6.53/hibernate-core/src/main/java/org/hibernate/type/descriptor/JdbcBindingLogging.java)): `?`에 들어간 값, 곧 비밀번호 해시 · 전화번호가 찍힌다. 운영에서는 끈다.
- **개인정보를 그대로 찍는 업무 로그**: 전화번호 · 이메일 · 주소. id로 대신하거나 `010-****-1234`처럼 가린다.

### 4-1. 깃에 커밋한 비밀번호 — 지워도 남는다

`application.properties`에 DB 비밀번호를 넣고 커밋했다가, 실수를 알아채고 환경 변수로 바꿔 다시 커밋했다. 빈 저장소에서 그대로 해 봤다. 따라 칠 명령은 이렇다(아무 빈 폴더에서).

```bash
# 따라 치는 명령 (레포에 없음) — 아무 빈 폴더에서
git init -q .
echo 'spring.datasource.url=jdbc:mysql://db:3306/shop' > application.properties
echo 'spring.datasource.password=hunter2' >> application.properties
git add . && git commit -qm "DB 설정 추가"
sed -i.bak 's/=hunter2/=${DB_PASSWORD}/' application.properties
rm application.properties.bak
git commit -qam "비밀번호를 환경 변수로"
```

```text
$ cat application.properties
spring.datasource.url=jdbc:mysql://db:3306/shop
spring.datasource.password=${DB_PASSWORD}
$ git log --oneline
<해시> 비밀번호를 환경 변수로
<해시> DB 설정 추가
$ git log -S hunter2 --oneline
<해시> 비밀번호를 환경 변수로
<해시> DB 설정 추가
$ git log -p | grep hunter2
-spring.datasource.password=hunter2
+spring.datasource.password=hunter2
$ git show HEAD~1:application.properties
spring.datasource.url=jdbc:mysql://db:3306/shop
spring.datasource.password=hunter2
```

`$` 줄이 친 명령이고 그 아래가 출력이다. `<해시>`는 커밋 해시 자리다.

지금 파일에는 없지만 **히스토리에는 그대로 있다.** `git log -S`(그 글자가 나오는 횟수가 바뀐 커밋, 곧 생기거나 없어진 커밋 찾기. [git-log 문서](https://git-scm.com/docs/git-log#Documentation/git-log.txt--Sstring))가 두 커밋을 바로 짚고, `git show`가 옛 파일을 통째로 보여 준다. `git log -p`는 최신 커밋부터 보여 줘서 지운 줄(`-`)이 먼저 나왔다. 저장소를 클론한 모든 사람, 포크, CI 캐시가 이 히스토리를 갖고 있다. 공개 저장소라면 올린 순간 자동 수집기가 긁어 간다고 보는 게 맞다.

그래서 순서가 정해져 있다.

1. **먼저 비밀번호를 바꾼다**(비밀값 교체). 히스토리를 지우는 것보다 이것이 먼저다([GitHub 문서 "Removing sensitive data from a repository"](https://docs.github.com/en/authentication/keeping-your-account-and-data-secure/removing-sensitive-data-from-a-repository)). 이미 복사된 것은 지울 수 없다.
2. 그다음 필요하면 히스토리에서 지운다(`git filter-repo` 등, 모두가 다시 클론해야 하는 큰 작업이다).
3. 처음부터 비밀값은 코드 밖에 둔다. 위처럼 `${DB_PASSWORD}`라고 쓰면 Spring이 실행할 때 환경 변수에서 채운다([Spring Boot 3.5 "Property Placeholders"](https://docs.spring.io/spring-boot/3.5/reference/features/external-config.html#features.external-config.files.property-placeholders)). 운영에서는 [쿠버네티스 Secret](https://kubernetes.io/docs/concepts/configuration/secret/)이나 비밀값 관리 서비스가 그 환경 변수를 넣어 준다.

로컬용 값은 `.env` · `application-local.yml` 같은 파일에 두고 `.gitignore`에 넣는다. 다만 **처음 만들 때** 넣어야 한다. 이미 커밋한 `.env`를 나중에 `.gitignore`에 넣고 비밀번호를 바꿔 봤다. 빈 저장소에서 `.env`를 커밋한 뒤 `.gitignore`에 `.env`를 넣고 값을 `DB_PASSWORD=newpw`로 바꿨다. 그다음 `git add -A` · commit, `git rm --cached .env` · commit 순서로 쳤다. `←` 뒤는 그 시점을 적은 설명이다.

```text
$ git status --short          ← .env를 커밋한 뒤 .gitignore에 넣고 값을 바꿈
 M .env
?? .gitignore
$ git show HEAD:.env          ← git add -A · commit 뒤
DB_PASSWORD=newpw
$ git rm --cached .env
$ git status --short
D  .env
$ ls -a | grep env            ← commit 뒤
.env
$ git ls-files
.gitignore
```

`.gitignore`는 아직 추적하지 않는 파일에만 듣는다([gitignore 문서](https://git-scm.com/docs/gitignore)). 이미 추적 중인 `.env`는 계속 ` M`으로 잡혔고, 습관대로 `git add -A`로 커밋하자 **새 비밀번호까지** 올라갔다. `git rm --cached <파일>`로 추적을 끊어야 한다(내 폴더의 파일은 남는다). 그리고 이미 올라간 값은 위 순서의 1번(먼저 비밀번호를 바꾼다)대로 바꾼다.

### 4-2. HTTPS가 지켜 주는 것 · 못 지켜 주는 것

(실측 없음. 정리 표다. HTTPS가 쓰는 TLS가 주는 성질은 [RFC 8446 1절](https://www.rfc-editor.org/rfc/rfc8446#section-1)의 인증 · 기밀성 · 무결성이다.) "HTTPS를 켰으니 안전하다"는 말이 어디까지 맞는지 1-3의 관문으로 가른다.

| HTTPS가 지켜 준다                                    | HTTPS가 못 지켜 준다                         |
| ---------------------------------------------------- | -------------------------------------------- |
| 가는 길에서 비밀번호 · 토큰을 엿보기(기밀성, 관문 ①) | 서버에 도착한 뒤의 SQL 주입(2절)             |
| 가는 길에서 내용 바꿔치기(무결성, 관문 ①)            | DB가 털렸을 때의 비밀번호(3절)               |
| 접속한 서버가 진짜 그 도메인인지(인증서)             | 로그 · 예외 메시지 · 깃으로 새는 비밀값(4절) |
|                                                      | 남의 주문을 보는 인가 실패(1-1 예측의 (라))  |

HTTPS는 관문 ① 하나다. 나머지 여섯 관문은 앱 코드가 지킨다.

---

## 5. 남이 만든 코드와 설정의 구멍 — 의존성 · 설정

> 1-2의 조건 3 공격 면(의존성 · 설정) · 조건 6 대응. 1-4의 점검 · 운영 단계. OWASP Top 10:2025의 2위(설정 실수) · 3위(소프트웨어 공급망).

2 ~ 4절은 내가 짠 코드의 구멍이었다. 그런데 앱 jar 안의 코드는 대부분 내가 짜지 않았다. 뉴스에 나오는 큰 보안 사고는 라이브러리의 취약점(2021년 Log4j의 Log4Shell, [CVE-2021-44228](https://logging.apache.org/log4j/2.x/security.html) 같은)이나, 기본값을 누군가 열어 둔 설정에서 시작하는 일이 많다.

### 5-1. 의존성 — 알림이 오면 어디서 들어왔나부터

라이브러리 취약점에는 **CVE**(공개된 취약점 번호, 예: `CVE-2021-44228`)가 붙고, 저장소에 [Dependabot](https://docs.github.com/en/code-security/dependabot/dependabot-alerts/about-dependabot-alerts) 같은 알림이 켜져 있으면 "tomcat-embed-core 10.1.x에 취약점"처럼 온다. 그런데 이 레포의 `build.gradle`에는 tomcat이 한 줄도 없다.

**예측**: `tomcat-embed-core`는 누가 끌고 왔고, 버전은 누가 정했을까? (가) 내가 어딘가 적었다 (나) `spring-boot-starter-web`이 끌고 왔고 버전은 Spring Boot가 정했다 (다) Gradle이 그날의 최신 버전을 골랐다

```bash
# 레포 루트에서 — Gradle 내장 태스크, 대상은 build.gradle의 의존성
./gradlew -q dependencyInsight --dependency tomcat-embed-core \
  --configuration runtimeClasspath
```

<details>
<summary>답 펼치기</summary>

```text
org.apache.tomcat.embed:tomcat-embed-core:10.1.55 (selected by rule)
  (속성 표 생략)

org.apache.tomcat.embed:tomcat-embed-core:10.1.55
+--- org.apache.tomcat.embed:tomcat-embed-websocket:10.1.55
|    \--- org.springframework.boot:spring-boot-starter-tomcat:3.5.15
|         \--- org.springframework.boot:spring-boot-starter-web:3.5.15
|              \--- runtimeClasspath (requested …:spring-boot-starter-web)
\--- org.springframework.boot:spring-boot-starter-tomcat:3.5.15 (*)
```

(속성 표와 끝의 안내 문장은 줄였고, 긴 줄 하나는 `…`로 줄였다.)

</details>

**(나).** 아래에서 위로 읽는다. 내가 적은 `spring-boot-starter-web`이 `spring-boot-starter-tomcat`을, 그것이 `tomcat-embed-core`를 끌고 왔다. 첫 줄의 `selected by rule`은 버전을 **규칙**이 정했다는 뜻이다. 이 레포는 Spring Boot의 의존성 관리 플러그인(`io.spring.dependency-management`)을 쓰고([Spring Boot Gradle 플러그인 "Managing Dependencies"](https://docs.spring.io/spring-boot/3.5/gradle-plugin/managing-dependencies.html)), 그 규칙이 "Boot 3.5.15에는 tomcat 10.1.55"처럼 서로 맞춰 둔 버전 목록(BOM)을 적용한다.

그래서 알림이 왔을 때 1년 차가 할 일은 이 순서다.

1. `dependencyInsight`로 그 라이브러리가 **어느 경로로, 몇 버전으로** 들어왔는지 본다. 테스트에만 쓰는 것인지(`testRuntimeClasspath`), 실제 앱에 들어가는 것인지도 여기서 갈린다.
2. 첫 수는 **Spring Boot 패치 버전**(3.5.15의 마지막 숫자)을 올리는 것이다. Boot가 맞춰 둔 라이브러리 버전이 함께 올라가고, 패치 버전은 이전 버전과 호환되는 것이 원칙이라 부담이 작다([Spring Boot "Supported Versions"](https://github.com/spring-projects/spring-boot/wiki/Supported-Versions)).
3. Boot의 새 패치가 아직 없으면 그 라이브러리 버전만 덮어쓰는 방법이 있다(Spring Boot 문서 ["Customizing Managed Versions"](https://docs.spring.io/spring-boot/3.5/gradle-plugin/managing-dependencies.html#managing-dependencies.dependency-management-plugin.customizing). 이 장에서는 해 보지 않았다).

(Dependabot 알림을 켜는 곳은 GitHub 저장소 설정이다. 이 장에서는 켜 보지 않았다.)

### 5-2. 설정 — 기본값을 내가 여는 곳

Spring Boot의 기본값은 대체로 닫혀 있다. 구멍은 개발 중에 편하려고 **내가 연** 설정이 운영까지 따라갈 때 생긴다. (실측은 각 근거 노트에 있다. 이 장에서는 다시 돌리지 않았다.)

| 연 설정                                              | 무엇이 새나                                                                                                                    | 기본값                                                                                                                                                                                                                                     | 근거                                                                                                 |
| ---------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------ | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ | ---------------------------------------------------------------------------------------------------- |
| `management.endpoints.web.exposure.include=*`        | `/actuator/env`(설정값), `/actuator/heapdump`(힙 전체). 힙 덤프에는 해시하기 전의 비밀번호와 토큰이 평문으로 있다(4절 첫 문단) | HTTP로는 `health`만 열림([문서](https://docs.spring.io/spring-boot/3.5/reference/actuator/endpoints.html#actuator.endpoints.exposing))                                                                                                     | [Spring 기초 런북 "정리"](../spring-fundamentals/runbook.md#정리--학습용-코드-제거)                  |
| `@ExceptionHandler`가 `e.getMessage()`를 응답 본문에 | 4절의 예외 메시지(입력값 · SQL · 내부 경로)가 클라이언트에게                                                                   | Boot의 기본 오류 응답은 메시지 · 스택을 넣지 않음([`server.error.include-*` 기본값 `never`](https://docs.spring.io/spring-boot/3.5/appendix/application-properties/index.html#application-properties.server.server.error.include-message)) | [예외가 HTTP 응답이 될 때 2절](../error-response/concept.md#2-아무것도-안-했을-때--boot의-기본-응답) |
| `-XX:+HeapDumpOnOutOfMemoryError`의 덤프 파일        | 위의 힙 덤프와 같다. 볼륨에 남은 덤프 파일이 비밀값 보관물이 된다                                                              | 꺼져 있음([JDK 21 `java` 문서](https://docs.oracle.com/en/java/javase/21/docs/specs/man/java.html))                                                                                                                                        | [컨테이너 JVM 노트](../container-jvm/concept.md) 체크리스트                                          |

직접 만든 오류 핸들러는 Boot가 막아 둔 것을 다시 여는 대표적인 곳이다. 응답에는 미리 정한 문구와 오류 코드만 넣고, 자세한 내용은 로그(비밀값은 가린)로 보낸다.

---

## 6. 다 했다면

### 할 수 있다

- [ ] 사고 사례를 듣고 CIA 중 무엇이 깨졌는지, 인증 · 인가 · 추적 중 무엇이 모자랐는지 말할 수 있다. 특히 "로그인했는데 남의 데이터가 보인다"가 인가 실패임을 안다
- [ ] 1-2의 여섯 조건을 **문서를 닫고** 적고, 내가 만든 API 하나에 대해 조건 1 ~ 3을 채울 수 있다
- [ ] 문자열을 이어 붙인 SQL에 `' OR '1'='1`과 `alice' --`를 넣으면 어떻게 되는지 만들어진 SQL로 설명하고, PR에서 `+`로 잇는 SQL · `${}`를 지적할 수 있다
- [ ] `?`로 못 넣는 정렬 칸을 허용 목록으로 짤 수 있다(2-2절 "직접 해 보기"를 답 없이)
- [ ] 인코딩 · 암호화 · 해시를 "되돌릴 수 있나"로 가르고, 비밀번호가 왜 해시 · 솔트 · 느린 해시여야 하는지 3절 숫자(1µs 대 0.5초)로 말할 수 있다
- [ ] record · `@Data`의 `toString`, 예외 메시지, 깃 히스토리로 비밀값이 새는 길을 말하고, 커밋된 비밀번호는 지우기 전에 먼저 바꾼다는 것을 안다. 이미 커밋한 `.env`는 `.gitignore`만으로 안 되는 이유도 안다
- [ ] 취약점 알림을 받은 라이브러리가 어디서 들어왔는지 `dependencyInsight`로 찾고, 첫 수가 Spring Boot 패치 버전 올리기임을 말할 수 있다. PR에서 Actuator `*` 노출 · `e.getMessage()` 응답 · 디버그 로그 설정을 지적할 수 있다

### 기억할 것 셋

| 무엇   | 한 줄                                                                                               |
| ------ | --------------------------------------------------------------------------------------------------- |
| 보안   | CIA를 인증 · 인가 · 추적으로 지킨다. "지켰다"는 자산 · 위협 · 입구 · 대책 · 확인 · 탐지에 답하는 것 |
| 입력   | 값은 자리표시자로, 모양(정렬 칸)은 허용 목록으로. 입력이 코드가 될 틈을 주지 않는다                 |
| 비밀값 | 비밀번호는 솔트 + 느린 해시. 비밀값은 로그 · 예외 · 깃에 남기지 않고, 새면 바꾼다                   |

### 지금은 건너뛰어도 되는 것

| 주제                                  | 이런 일이 생기면 펼친다                                              | 어디서                                                                                                                                                                                         |
| ------------------------------------- | -------------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| XSS · CSRF                            | 사용자가 쓴 글을 HTML로 보여 주거나, 쿠키 로그인에서 POST가 403일 때 | [OWASP Cheat Sheet "XSS Prevention"](https://cheatsheetseries.owasp.org/cheatsheets/Cross_Site_Scripting_Prevention_Cheat_Sheet.html), [Security 노트 4절](../security-chain/concept.md)(CSRF) |
| JWT · OAuth2 · 세션 설계              | 로그인 방식을 직접 고르거나 토큰 만료 · 재발급을 설계할 때           | [Spring Security 문서 "OAuth2"](https://docs.spring.io/spring-security/reference/6.5/servlet/oauth2/index.html), [Security 노트](../security-chain/concept.md)                                 |
| 의존성 점검 도구 고르기 · CI에 붙이기 | 알림을 받는 것을 넘어, 취약한 버전이 빌드에서 막히게 하고 싶을 때    | GitHub Dependabot, [OWASP Dependency-Check](https://owasp.org/www-project-dependency-check/) 문서                                                                                              |
| 비밀값 검사 · 비밀값 관리 서비스      | 저장소에 비밀값이 올라가는 것을 자동으로 막고 싶을 때                | [GitHub "Secret scanning"](https://docs.github.com/en/code-security/secret-scanning/introduction/about-secret-scanning), 쿠버네티스 Secret 문서                                                |
| 암호화 알고리즘 고르기 · 열쇠 관리    | 개인정보 칸을 암호화해 저장해야 할 때                                | 직접 만들지 말고 클라우드 KMS · 검증된 라이브러리 문서부터                                                                                                                                     |
| 시도 횟수 제한 · 봇 차단              | 로그인 · 인증번호 API에 반복 요청이 몰릴 때                          | [외부 호출 · 장애 전파 노트](../resilience/concept.md), 게이트웨이 문서                                                                                                                        |
| 위협 모델링 방법(STRIDE 등)           | 새 서비스 설계 리뷰에서 1-2의 조건 1 ~ 3을 체계적으로 적어야 할 때   | [OWASP "Threat Modeling"](https://owasp.org/www-community/Threat_Modeling) 문서                                                                                                                |

다음: [Security 필터 체인 노트](../security-chain/concept.md)를 읽을 때 1-3의 그림을 옆에 둔다. 그 노트는 관문 ② · ③을 Spring이 어떻게 맡는지를 401 · 403 · CSRF 실험으로 보여 준다. 기초의 다음 장은 [12. 어노테이션](12-annotations.md)이다.

검토 기록: [review-11.md](review-11.md)

[기초 목차](README.md)
