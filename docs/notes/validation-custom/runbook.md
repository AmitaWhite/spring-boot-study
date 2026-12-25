# 검증 규칙을 직접 만들 때 — 런북

[concept.md](concept.md)의 실험을 돌리는 절차와, 2026-12-25 오후에 이 맥에서 얻은 출력이다. 시나리오 열넷을 3번씩 돌렸고, 세 번의 출력이 바이트 단위로 같았다(`md5`로 비교). 시간을 재는 실험은 없다. 위반 **건수 · 경로 · 메시지**와 HTTP **상태 · 본문**만 본다.

## 목차

- [준비](#준비)
- [명령과 옵션](#명령과-옵션)
- [출력 읽는 법](#출력-읽는-법)
- [① 제약 하나 · 필수 요소 · @Retention — define](#-제약-하나--필수-요소--retention--define)
- [② 타입이 안 맞을 때 — type](#-타입이-안-맞을-때--type)
- [③ null과 "" — nulls](#-null과---nulls)
- [④ 클래스 레벨 제약 — classlevel](#-클래스-레벨-제약--classlevel)
- [⑤ 검증 그룹 · 합성 제약 — groups · compose](#-검증-그룹--합성-제약--groups--compose)
- [⑥ 메시지 — message · 의존성 그래프](#-메시지--message--의존성-그래프)
- [⑦ 검사기 안의 빈 — inject](#-검사기-안의-빈--inject)
- [⑧ 공유 인스턴스 — share](#-공유-인스턴스--share)
- [⑨ 안쪽 객체 · 목록 — nested](#-안쪽-객체--목록--nested)
- [⑩ javax · 경로 이름 · JPA · @ModelAttribute](#-javax--경로-이름--jpa--modelattribute)
- [⑪ 직접 해 보기에서 고친 것](#-직접-해-보기에서-고친-것)
- [단서 — 확인한 것과 추론](#단서--확인한-것과-추론)

## 준비

- Docker도 외부 DB도 필요 없다. 순수 검증 실험은 서버 없이 `Validator`를 직접 부른다. HTTP 장면(`define` · `type` · `classlevel` · `groups` · `nested` · `model`)만 `127.0.0.1:18340`에 실제 서버를 띄운다. 맥의 8080은 건드리지 않는다. `jpa`는 H2 메모리 DB를 쓴다.
- 새로 받은 의존성은 하나다. `javax.validation:validation-api:2.0.1.Final`(jar 93,107바이트 · pom)을 2026-12-25에 받았다(새로 받음). 10-1절 "javax 어노테이션 + jakarta 검증기"를 재현하려고 받았고, 다른 시나리오는 쓰지 않는다. `spring-boot-starter-validation`(Hibernate Validator 8.0.3.Final) · web · data-jpa · h2는 캐시에 있던 것이다(`--offline`으로 빌드해 확인). 모두 소스 세트 `valid`(`src/valid`)에만 넣었다.
- 명령은 레포 루트(`build.gradle`이 있는 곳)에서 친다. Gradle은 JDK 17로 띄우고, 실험 코드는 툴체인 JDK 21로 빌드된다(레포 규칙). fish · zsh 모두에서 도는 `env` 형태다.

```bash
env JAVA_HOME=$HOME/.sdkman/candidates/java/17.0.18-amzn \
  ./gradlew -q --offline validLab -Pscenario=define
```

`JAVA_HOME`은 이 맥의 sdkman 경로다. 자기 JDK 17 경로로 바꿔 쓴다. 아래에서는 짧게 `./gradlew -q validLab ...`으로 적는다. 한 시나리오는 3 ~ 10초쯤 걸린다.

- **로캘은 `ValidLab.main`이 `Locale.setDefault(Locale.ENGLISH)`로 고정한다.** 내장 제약의 기본 메시지는 JVM 로캘(웹이면 요청의 `Accept-Language`)을 따른다. HTTP 요청에는 `Accept-Language`를 보내지 않았다. 이 맥의 시스템 로캘은 `en_KR`이다.

## 명령과 옵션

| 시나리오     | 노트  | 띄우는 것                                    | 하는 일                                                                  |
| ------------ | ----- | -------------------------------------------- | ------------------------------------------------------------------------ |
| `define`     | 1 · 2-1 · 2-2 | Validator 직접 / 서버                | 정상 `@Phone`, 필수 요소 하나씩 뺀 셋, `@Retention` 없는 것, 서버에 요청 둘 |
| `type`       | 2-3   | Validator 직접 / 서버                        | `@Phone Long`에 값 · `null`, HTTP                                        |
| `nulls`      | 3     | Validator 직접                               | `@Phone` · `@NotBlank @Phone` · 내장 제약에 `null` · `""`                |
| `classlevel` | 4     | Validator 직접 / 서버                        | `@PasswordMatch` 세 구현, HTTP 셋                                        |
| `groups`     | 5-1   | Validator 직접 / 서버                        | 그룹 조합 다섯, HTTP 둘                                                  |
| `compose`    | 5-2   | Validator 직접                               | 합성 제약 · 입력 넷, 로캘 KOREAN 비교                                    |
| `message`    | 6     | Validator 직접(둘째는 EL 설정을 바꾼 것)     | 메시지 키, 입력을 메시지에 넣는 세 방법                                  |
| `inject`     | 7     | Boot 컨텍스트(웹 없음) / Validator 직접      | `@Autowired` 검사기                                                      |
| `share`      | 8     | Validator 직접 · 스레드 8개                  | 검사기 인스턴스 수 · `initialize` 수                                     |
| `nested`     | 9     | Validator 직접 / 서버                        | 안쪽 객체 · 목록 · 원소 제약                                              |
| `javax`      | 10-1  | Validator 직접                               | javax · jakarta `@NotBlank`                                              |
| `path`       | 10-2  | Boot 컨텍스트 / Validator 직접               | 메서드 검증의 경로                                                       |
| `jpa`        | 10-3  | Boot 컨텍스트 + H2                           | 엔티티 저장 직전 검증                                                    |
| `model`      | 10-4  | 서버                                         | `@Valid @ModelAttribute`                                                 |

앱 설정은 `-Pargs`로 넘긴다. 그 시나리오가 띄우는 Boot 컨텍스트에 들어간다(순수 Validator 실험에는 안 들어간다).

```bash
./gradlew -q validLab -Pscenario=classlevel \
  -Pargs='--logging.level.org.springframework.web=debug'
```

## 출력 읽는 법

```text
  JoinReq("02-123-4567")                          ← 검사한 것
    → 위반 1건                                    ← validate 가 돌려준 위반 수
      경로 "phone" · @Phone · 전화번호 형식이 아니다  ← 경로 · 제약 이름 · 메시지 (경로 순으로 정렬)
    → 예외 X: 메시지 첫 줄                         ← 검사 자체가 던진 예외
      원인 Y: …                                    ← 원인 사슬
POST /join-a  본문 {…}                            ← HTTP 요청(127.0.0.1:18340)
  → 400                                           ← 상태
  본문: {…}                                       ← 응답 본문. timestamp 는 …, type · instance 는 뺐다
  MVC 예외: …                                     ← advice 가 받은 예외
  getFieldErrors N개 [...] · getGlobalErrors M개 [...]
```

패키지 이름 `com.example.demo.notes.valid.`는 `printEx`가 지운다(서버 로그 줄은 그대로). 위반 `Set`은 순서가 없어서 문자열로 정렬해 찍었다. 로그는 WARN 이상만, 스택 트레이스 없이(`%nopex`) 찍는다.


## ① 제약 하나 · 필수 요소 · @Retention — define

concept 1-1 · 2-1 · 2-2.

```bash
./gradlew -q validLab -Pscenario=define
```

```text
## (1) 정상 @Phone — Validator 를 직접 만들어 부른다
  JoinReq("010-1234-5678")
    → 위반 0건
  JoinReq("02-123-4567")
    → 위반 1건
      경로 "phone" · @Phone · 전화번호 형식이 아니다
## (2) 필수 요소를 하나씩 뺀 제약 — 컴파일은 됐다
  Validator 만들기 → 성공 (ValidatorImpl)
  FormNoMessage("010-1234-5678")  — message() 없음 · 맞는 값
    → 예외 ConstraintDefinitionException: HV000074: Broken$PhoneNoMessage contains Constraint annotation, but does not contain a message parameter.
  FormNoGroups("010-1234-5678")   — groups() 없음 · 맞는 값
    → 예외 ConstraintDefinitionException: HV000074: Broken$PhoneNoGroups contains Constraint annotation, but does not contain a groups parameter.
  FormNoPayload("010-1234-5678")  — payload() 없음 · 맞는 값
    → 예외 ConstraintDefinitionException: HV000074: Broken$PhoneNoPayload contains Constraint annotation, but does not contain a payload parameter.
  FormNoGroups("010-1234-5678")   — 같은 것을 한 번 더
    → 예외 ConstraintDefinitionException: HV000074: Broken$PhoneNoGroups contains Constraint annotation, but does not contain a groups parameter.
## (3) @Retention 을 뺀 제약 (@PhoneNoRet) — 틀린 값 "abc"
  FormNoRet("abc")
    → 위반 0건
  phone 필드의 getAnnotations() → []

## (4) HTTP — groups() 없는 제약을 쓰는 DTO 를 받는 컨트롤러
  앱 시작: 성공

POST /no-groups  본문 {"phone":"010-1234-5678"}
ERROR [[dispatcherServlet]] Servlet.service() for servlet [dispatcherServlet] in context with path [] threw exception [Request processing failed: jakarta.validation.ConstraintDefinitionException: HV000074: com.example.demo.notes.valid.Broken$PhoneNoGroups contains Constraint annotation, but does not contain a groups parameter.] with root cause
  → 500
  본문: {"timestamp":"…","status":500,"error":"Internal Server Error","path":"/no-groups"}

POST /no-groups  본문 {"phone":"010-1234-5678"}
ERROR [[dispatcherServlet]] Servlet.service() for servlet [dispatcherServlet] in context with path [] threw exception [Request processing failed: jakarta.validation.ConstraintDefinitionException: HV000074: com.example.demo.notes.valid.Broken$PhoneNoGroups contains Constraint annotation, but does not contain a groups parameter.] with root cause
  → 500
  본문: {"timestamp":"…","status":500,"error":"Internal Server Error","path":"/no-groups"}
```

- (2)는 Validator를 만든 다음, 맞는 값으로 처음 검사할 때 터졌다. 같은 것을 두 번째 검사해도 다시 터졌다.
- (4)의 `ERROR` 줄은 Tomcat이 남긴 것이다(advice가 이 예외를 안 받는다). 본문은 Boot 기본 `/error` JSON이다.

## ② 타입이 안 맞을 때 — type

concept 2-3.

```bash
./gradlew -q validLab -Pscenario=type
```

```text
## (1) @Phone 을 Long 필드에 — Validator 를 직접 부른다
  FormLong(1012345678L)
    → 예외 UnexpectedTypeException: HV000030: No validator could be found for constraint 'Phone' validating type 'java.lang.Long'. Check configuration for 'phone'
  FormLong(null)
    → 예외 UnexpectedTypeException: HV000030: No validator could be found for constraint 'Phone' validating type 'java.lang.Long'. Check configuration for 'phone'
## (2) HTTP — @RequestBody @Valid FormLong
POST /type  본문 {"phone":1012345678}
ERROR [[dispatcherServlet]] Servlet.service() for servlet [dispatcherServlet] in context with path [] threw exception [Request processing failed: jakarta.validation.UnexpectedTypeException: HV000030: No validator could be found for constraint 'com.example.demo.notes.valid.Phone' validating type 'java.lang.Long'. Check configuration for 'phone'] with root cause
  → 500
  본문: {"timestamp":"…","status":500,"error":"Internal Server Error","path":"/type"}
```


## ③ null과 "" — nulls

concept 3절.

```bash
./gradlew -q validLab -Pscenario=nulls
```

```text
## (1) @Phone 만 — 선택 입력
  Optional(null)
    → 위반 0건
  Optional("")
    → 위반 1건
      경로 "phone" · @Phone · 전화번호 형식이 아니다
  Optional("010-1234-5678")
    → 위반 0건
## (2) @NotBlank @Phone — 필수 입력
  Required(null)
    → 위반 1건
      경로 "phone" · @NotBlank · must not be blank
  Required("")
    → 위반 2건
      경로 "phone" · @NotBlank · must not be blank
      경로 "phone" · @Phone · 전화번호 형식이 아니다
  Required("abc")
    → 위반 1건
      경로 "phone" · @Phone · 전화번호 형식이 아니다
## (3) 내장 제약 @Size(min=2) · @Pattern · @Email
  Builtins(null, null, null)
    → 위반 0건
  Builtins("", "", "")
    → 위반 2건
      경로 "pattern" · @Pattern · must match "^01.*"
      경로 "size" · @Size · size must be between 2 and 2147483647
```


## ④ 클래스 레벨 제약 — classlevel

concept 4절. advice(`WebApp.ApiErrors`)는 error-response 4-1처럼 `getFieldErrors()`만 `errors`로 옮긴다.

```bash
./gradlew -q validLab -Pscenario=classlevel
```

```text
## (1) Validator 를 직접 — password="secret1" · passwordConfirm="secret2"
  A  return false 만
    → 위반 1건
      경로 "" · @PasswordMatchA · 비밀번호 확인이 다르다
  B  ① disable + ② addPropertyNode + ③
    → 위반 1건
      경로 "passwordConfirm" · @PasswordMatchB · 비밀번호 확인이 다르다
  C  ① 없이 ② ③
    → 위반 2건
      경로 "" · @PasswordMatchC · 비밀번호 확인이 다르다
      경로 "passwordConfirm" · @PasswordMatchC · 비밀번호 확인이 다르다
## (2) HTTP — 같은 본문, error-response 4-1 과 같은 advice
POST /join-a  본문 {"password":"secret1","passwordConfirm":"secret2"}
  → 400
  본문: {"title":"Bad Request","status":400,"detail":"입력값을 확인한다","code":"INVALID","errors":[]}
  MVC 예외: MethodArgumentNotValidException
  getFieldErrors 0개 [] · getGlobalErrors 1개 [joinA]

POST /join-b  본문 {"password":"secret1","passwordConfirm":"secret2"}
  → 400
  본문: {"title":"Bad Request","status":400,"detail":"입력값을 확인한다","code":"INVALID","errors":[{"field":"passwordConfirm","message":"비밀번호 확인이 다르다"}]}
  MVC 예외: MethodArgumentNotValidException
  getFieldErrors 1개 [passwordConfirm] · getGlobalErrors 0개 []

POST /join-c  본문 {"password":"secret1","passwordConfirm":"secret2"}
  → 400
  본문: {"title":"Bad Request","status":400,"detail":"입력값을 확인한다","code":"INVALID","errors":[{"field":"passwordConfirm","message":"비밀번호 확인이 다르다"}]}
  MVC 예외: MethodArgumentNotValidException
  getFieldErrors 1개 [passwordConfirm] · getGlobalErrors 1개 [joinC]
```


## ⑤ 검증 그룹 · 합성 제약 — groups · compose

concept 5-1.

```bash
./gradlew -q validLab -Pscenario=groups
```

```text
## (1) 등록 요청 id=null · title="" — 그룹이 Default 를 상속하지 않는다 (PostReq)
  validate(p)                       — 그룹 없이 = Default
    → 위반 1건
      경로 "title" · @NotBlank · must not be blank
  validate(p, OnCreate.class)
    → 위반 0건
  validate(p, OnCreate.class, Default.class)
    → 위반 1건
      경로 "title" · @NotBlank · must not be blank
## (2) 같은 요청 — 그룹이 Default 를 상속한다 (PostReqD)
  validate(p, OnCreateD.class)
    → 위반 1건
      경로 "title" · @NotBlank · must not be blank
## (3) 수정 요청 id=null · title="글"
  validate(p, OnUpdate.class)
    → 위반 1건
      경로 "id" · @NotNull · must not be null
## (4) HTTP — @Validated(OnCreate.class) · @Validated(OnCreateD.class)
POST /posts  본문 {"id":null,"title":""}
  → 200
  본문: 저장: id=null title=''

POST /posts-d  본문 {"id":null,"title":""}
  → 400
  본문: {"title":"Bad Request","status":400,"detail":"입력값을 확인한다","code":"INVALID","errors":[{"field":"title","message":"must not be blank"}]}
  MVC 예외: MethodArgumentNotValidException
  getFieldErrors 1개 [title] · getGlobalErrors 0개 []
```


concept 5-2.

```bash
./gradlew -q validLab -Pscenario=compose
```

```text
## 합성 제약 — single: @Nickname (@ReportAsSingleViolation 있음) · each: 같은 묶음, 그 한 줄만 없음
  "가"
    → 위반 2건
      경로 "each" · @Size · size must be between 2 and 10
      경로 "single" · @Nickname · 닉네임은 2 ~ 10자의 한글 · 영문 · 숫자다
  ""
    → 위반 4건
      경로 "each" · @NotBlank · must not be blank
      경로 "each" · @Pattern · must match "^[가-힣a-zA-Z0-9]+$"
      경로 "each" · @Size · size must be between 2 and 10
      경로 "single" · @Nickname · 닉네임은 2 ~ 10자의 한글 · 영문 · 숫자다
  "kim lee"
    → 위반 2건
      경로 "each" · @Pattern · must match "^[가-힣a-zA-Z0-9]+$"
      경로 "single" · @Nickname · 닉네임은 2 ~ 10자의 한글 · 영문 · 숫자다
  "김철수"
    → 위반 0건
## (비교) 로캘을 KOREAN 으로 만든 Validator — "가"
  "가"
    → 위반 2건
      경로 "each" · @Size · 크기가 2에서 10 사이여야 합니다
      경로 "single" · @Nickname · 닉네임은 2 ~ 10자의 한글 · 영문 · 숫자다
```

`each`의 `@Size` 문구가 영어인 것은 `ValidationMessages.properties`의 `javax.validation.constraints.Size.message`가 안 먹었다는 뜻이기도 하다(⑥).


## ⑥ 메시지 — message · 의존성 그래프

concept 6절. 사용자 번들은 `src/valid/resources/ValidationMessages.properties`.

```bash
./gradlew -q validLab -Pscenario=message
```

```text
## (1) 메시지 키 — email="kim" · name="k" · qty=11 · memo=null · phone="abc"
  MsgForm
    → 위반 5건
      경로 "email" · @Email · 이메일 모양이 아니다
      경로 "memo" · @NotNull · {nope.key}
      경로 "name" · @Size · size must be between 2 and 10
      경로 "phone" · @Phone · 전화번호 형식이 아니다
      경로 "qty" · @Max · 최대 10개다. 받은 값: 11
## (2) 사용자 입력을 메시지에 — 기본 설정 (Hibernate Validator 8)
  입력 admin
WARN  [ConstraintValidatorContextImpl] HV000257: Expression variables have been defined for constraint interface com.example.demo.notes.valid.Messages$NoAdminVar while Expression Language is not enabled.
    → 위반 3건
      경로 "concat" · @NoAdminConcat · 쓸 수 없는 이름: admin
      경로 "param" · @NoAdminParam · 쓸 수 없는 이름: admin
      경로 "var" · @NoAdminVar · 쓸 수 없는 이름: ${input}
  입력 admin${1+1}
WARN  [ConstraintValidatorContextImpl] HV000257: Expression variables have been defined for constraint interface com.example.demo.notes.valid.Messages$NoAdminVar while Expression Language is not enabled.
    → 위반 3건
      경로 "concat" · @NoAdminConcat · 쓸 수 없는 이름: admin${1+1}
      경로 "param" · @NoAdminParam · 쓸 수 없는 이름: admin${1+1}
      경로 "var" · @NoAdminVar · 쓸 수 없는 이름: ${input}
  입력 admin${'x'.toUpperCase()}
WARN  [ConstraintValidatorContextImpl] HV000257: Expression variables have been defined for constraint interface com.example.demo.notes.valid.Messages$NoAdminVar while Expression Language is not enabled.
    → 위반 3건
      경로 "concat" · @NoAdminConcat · 쓸 수 없는 이름: admin${'x'.toUpperCase()}
      경로 "param" · @NoAdminParam · 쓸 수 없는 이름: admin${'x'.toUpperCase()}
      경로 "var" · @NoAdminVar · 쓸 수 없는 이름: ${input}
  입력 admin{validation.phone}
WARN  [ConstraintValidatorContextImpl] HV000257: Expression variables have been defined for constraint interface com.example.demo.notes.valid.Messages$NoAdminVar while Expression Language is not enabled.
    → 위반 3건
      경로 "concat" · @NoAdminConcat · 쓸 수 없는 이름: admin전화번호 형식이 아니다
      경로 "param" · @NoAdminParam · 쓸 수 없는 이름: admin{validation.phone}
      경로 "var" · @NoAdminVar · 쓸 수 없는 이름: ${input}
## (3) 같은 것을 custom_violation_expression_language_feature_level=bean-methods 로
  입력 admin
    → 위반 3건
      경로 "concat" · @NoAdminConcat · 쓸 수 없는 이름: admin
      경로 "param" · @NoAdminParam · 쓸 수 없는 이름: admin
      경로 "var" · @NoAdminVar · 쓸 수 없는 이름: admin
  입력 admin${1+1}
    → 위반 3건
      경로 "concat" · @NoAdminConcat · 쓸 수 없는 이름: admin2
      경로 "param" · @NoAdminParam · 쓸 수 없는 이름: admin2
      경로 "var" · @NoAdminVar · 쓸 수 없는 이름: admin${1+1}
  입력 admin${'x'.toUpperCase()}
    → 위반 3건
      경로 "concat" · @NoAdminConcat · 쓸 수 없는 이름: adminX
      경로 "param" · @NoAdminParam · 쓸 수 없는 이름: adminX
      경로 "var" · @NoAdminVar · 쓸 수 없는 이름: admin${'x'.toUpperCase()}
  입력 admin{validation.phone}
    → 위반 3건
      경로 "concat" · @NoAdminConcat · 쓸 수 없는 이름: admin전화번호 형식이 아니다
      경로 "param" · @NoAdminParam · 쓸 수 없는 이름: admin{validation.phone}
      경로 "var" · @NoAdminVar · 쓸 수 없는 이름: admin{validation.phone}
```

- (2)의 `WARN`은 `var`(EL 변수)를 쓴 검사기에서 입력마다 한 번씩 찍혔다. 기본 설정에서 검사기가 만든 위반은 EL을 계산하지 않는다는 뜻이다.
- (3)의 설정 값은 `bean-methods`다. `bean_methods`로 쓰면 팩토리를 만들 때 `HV000262: Unable to find an expression language feature level for value bean_methods.`로 실패했다. 받는 값은 HV 8.0.3 jar의 `ExpressionLanguageFeatureLevel`(javap)에서 `default` · `none` · `variables` · `bean-properties` · `bean-methods`였다.

### ⑥-2. 의존성 그래프 — 버전과 EL 구현

```bash
./gradlew -q dependencies --configuration validRuntimeClasspath
```

검증과 관계있는 줄만 남겼다(`| sort -u`).

```text
+--- javax.validation:validation-api:2.0.1.Final
+--- org.springframework.boot:spring-boot-starter-validation -> 3.5.15
\--- com.h2database:h2 -> 2.3.232
|         +--- jakarta.validation:jakarta.validation-api:3.0.2
|    +--- org.apache.tomcat.embed:tomcat-embed-el:10.1.55
|    +--- org.hibernate.orm:hibernate-core:6.6.53.Final
|    \--- org.hibernate.validator:hibernate-validator:8.0.3.Final
|    |    +--- org.apache.tomcat.embed:tomcat-embed-el:10.1.55
```

- Boot 3.5.15가 정한 버전은 **Hibernate Validator 8.0.3.Final · Jakarta Validation API 3.0.2**다. Validation 3.1 · HV 9는 이 레포에 없다.
- **EL 구현은 `tomcat-embed-el`**이다. validation 스타터가 직접 끌어오고, web 스타터도 끌어온다. `org.glassfish.expressly:expressly`는 그래프에 없다.

## ⑦ 검사기 안의 빈 — inject

concept 7절.

```bash
./gradlew -q validLab -Pscenario=inject
```

```text
## (1) Spring 이 만든 Validator — Boot 컨텍스트의 jakarta.validation.Validator 빈
  Validator 빈의 클래스: LocalValidatorFactoryBean
  JoinForm("kim@example.com")
    → 위반 1건
      경로 "email" · @UniqueEmail · 이미 가입한 이메일이다
  JoinForm("lee@example.com")
    → 위반 0건
  JoinForm("park@example.com")
    → 위반 0건
  UniqueEmailValidator 빈 개수: 0 · 검사 세 번에 쓰인 인스턴스: 1개

## (2) Validation.buildDefaultValidatorFactory() 로 직접 만든 Validator — 단위 테스트의 흔한 모양
  JoinForm("lee@example.com")
    → 예외 ValidationException: HV000028: Unexpected exception during isValid call.
      원인 NullPointerException: Cannot invoke "Inject$MemberRepo.exists(String)" because "this.repo" is null
```


## ⑧ 공유 인스턴스 — share

concept 8절. 인스턴스는 `IdentityHashMap`으로 만든 집합에 `isValid`의 `this`를 넣어 셌다(같은 객체면 하나).

```bash
./gradlew -q validLab -Pscenario=share
```

```text
## ShareForm — @Phone a · b · c (같은 속성) · d (allowHyphen=false) · e (message 만 다름)
  (1) 한 객체를 한 번 검사
    PhoneValidator 인스턴스 3개 · initialize 호출 3번
  (2) 같은 Validator 로 1,000개를 스레드 8개에서 더 검사
    PhoneValidator 인스턴스 3개 · initialize 호출 3번
  (3) 다른 DTO OtherForm(@Phone x) 를 검사
    PhoneValidator 인스턴스 3개 · initialize 호출 3번
  (4) ValidatorFactory 를 하나 더 만들어 ShareForm 을 검사
    PhoneValidator 인스턴스 6개 · initialize 호출 6번
```


## ⑨ 안쪽 객체 · 목록 — nested

concept 9절.

```bash
./gradlew -q validLab -Pscenario=nested
```

```text
## (1) Validator 를 직접 — 주소 city="" · 둘째 품목 name="" qty=0 · 둘째 전화 "abc"
  OrderForm
    → 위반 4건
      경로 "checkedItems[1].name" · @NotBlank · must not be blank
      경로 "checkedItems[1].qty" · @Min · must be greater than or equal to 1
      경로 "office.city" · @NotBlank · must not be blank
      경로 "phones[1].<list element>" · @Phone · 전화번호 형식이 아니다
## (2) HTTP — 같은 본문
POST /orders  본문 {"home":{"city":""},"office":{"city":""},"items":[{"name":"펜","qty":1},{"name":"","qty":0}],"checkedItems":[{"name":"펜","qty":1},{"name":"","qty":0}],"phones":["010-1234-5678","abc"]}
  → 400
  본문: {"title":"Bad Request","status":400,"detail":"입력값을 확인한다","code":"INVALID","errors":[{"field":"checkedItems[1].name","message":"must not be blank"},{"field":"checkedItems[1].qty","message":"must be greater than or equal to 1"},{"field":"office.city","message":"must not be blank"},{"field":"phones[1]","message":"전화번호 형식이 아니다"}]}
  MVC 예외: MethodArgumentNotValidException
  getFieldErrors 4개 [checkedItems[1].name, checkedItems[1].qty, office.city, phones[1]] · getGlobalErrors 0개 []
```


## ⑩ javax · 경로 이름 · JPA · @ModelAttribute

concept 10절.

```bash
./gradlew -q validLab -Pscenario=javax
```

```text
## javaxName · jakartaName 둘 다 ""
  JavaxForm("", "")
    → 위반 1건
      경로 "jakartaName" · @NotBlank · must not be blank
  javaxName 필드의 getAnnotations() → [@javax.validation.constraints.NotBlank]
```

```bash
./gradlew -q validLab -Pscenario=path
```

```text
## join(JoinReq req) 의 매개변수 이름 — 클래스 파일에 남았나
  getParameters()[0] = req · isNamePresent=true
## (1) Spring 의 메서드 검증 — @Validated 빈 JoinService.join(new JoinReq("abc"))
    → 위반 1건
      경로 "join.req.phone" · @Phone · 전화번호 형식이 아니다
## (2) Hibernate Validator 를 직접 — getExecutableValidator().validateParameters(…)
  join(new JoinReq("abc"))
    → 위반 1건
      경로 "join.req.phone" · @Phone · 전화번호 형식이 아니다
```

`isNamePresent=true`는 클래스 파일에 매개변수 이름이 남았다는 뜻이다. Spring Boot Gradle 플러그인이 `JavaCompile`에 `-parameters`를 붙인다.

```bash
./gradlew -q validLab -Pscenario=jpa
```

```text
## (1) PhoneRepo.save(new PhoneEntity("abc"))  — 엔티티 필드에 @Phone
    → 예외 TransactionSystemException: Could not commit JPA transaction
      원인 RollbackException: Error while committing the transaction
      원인 ConstraintViolationException: Validation failed for classes [jpa.PhoneEntity] during persist time for groups [jakarta.validation.groups.Default, ]
    저장된 행: 0
## (2) PhoneRepo.save(new PhoneEntity("010-1234-5678"))
    → 성공
    저장된 행: 1
## (3) EmailRepo.save(new EmailEntity("lee@example.com"))  — 엔티티 필드에 @UniqueEmail (7절)
    → 예외 TransactionSystemException: Could not commit JPA transaction
      원인 RollbackException: Error while committing the transaction
      원인 ValidationException: HV000028: Unexpected exception during isValid call.
      원인 NullPointerException: Cannot invoke "Inject$MemberRepo.exists(String)" because "this.repo" is null
    저장된 행: 0
```

설정은 `spring.datasource.url=jdbc:h2:mem:valid` · `spring.jpa.hibernate.ddl-auto=create-drop`뿐이다. `jakarta.persistence.validation.mode`는 건드리지 않았다.

```bash
./gradlew -q validLab -Pscenario=model
```

```text
## @Valid @ModelAttribute JoinReq — 쿼리 파라미터로 받는다
GET /model?phone=abc
  → 400
  본문: {"title":"Bad Request","status":400,"detail":"입력값을 확인한다","code":"INVALID","errors":[{"field":"phone","message":"전화번호 형식이 아니다"}]}
  MVC 예외: MethodArgumentNotValidException
  getFieldErrors 1개 [phone] · getGlobalErrors 0개 []
```


## ⑪ 직접 해 보기에서 고친 것

concept 11-2의 "직접 해 봤다" 항목이다. 고치고 돌린 뒤 되돌렸다.

| 고친 곳 | 시나리오 | 결과 |
| ------- | -------- | ---- |
| `Pw.java` `MatchA`에 ① ② ③ | `classlevel` | `/join-a` 400, `errors":[{"field":"passwordConfirm","message":"비밀번호 확인이 다르다"}]`, `getGlobalErrors 0개` |
| `Groups.java` `OnCreate extends Default` | `groups` | `validate(p, OnCreate.class)` 위반 1건, `POST /posts` 400 |
| `ValidationMessages.properties`의 `javax.validation…Size.message` → `jakarta.validation…Size.message` | `compose` | `경로 "each" · @Size · 길이는 2 ~ 10자다` |
| `Nested.java` `items` 앞에 `@Valid` | `nested` | 위반 6건(`items[1].name` · `items[1].qty`가 더해짐) |

## 단서 — 확인한 것과 추론

| 노트의 문장 | 근거 |
| ----------- | ---- |
| 필수 요소가 빠지면 컴파일 · 앱 시작은 되고 첫 검사에서 HV000074 | 실측(① (2) · (4)) |
| HTTP로는 500 + Tomcat ERROR, 매번 | 실측(① (4) 요청 둘) |
| `@Retention`이 없으면 위반 0건, 경고 없음 | 실측(① (3), 로그 없음) |
| `@Phone Long`은 `null`이어도 HV000030, HTTP 500 | 실측(②) |
| 타입별 검사기를 나열하면 골라 쓴다 | 문서 근거(Jakarta Validation 명세). 재지 않았다 |
| 내장 제약도 `null`은 통과, `""`은 제약마다 다르다 | 실측(③ (3)) |
| 빈 경로 위반은 전역 오류(`ObjectError`)가 된다 · advice가 버린다 | 실측(④ `getGlobalErrors 1개` · `errors":[]`) |
| ① 없이 ② ③이면 2건 | 실측(④ C) |
| 그룹을 주면 그룹 없는 제약이 빠진다 · `extends Default`로 고친다 | 실측(⑤ · ⑪) |
| `@ReportAsSingleViolation`이면 한 건 | 실측(⑤ compose) |
| 로캘에 따라 기본 문구가 바뀐다 | 실측(⑤ compose의 KOREAN 비교) · error-response 4-1의 `Accept-Language` 실측 |
| `javax.` 메시지 키는 안 먹는다 · 없는 키는 그대로 | 실측(⑥ (1) · ⑤) |
| 이어 붙인 입력의 `{키}`가 해석된다 · 기본 설정에서 `${}`는 그대로 | 실측(⑥ (2)) |
| EL을 켜면 이어 붙인 입력과 `addMessageParameter` 값이 식으로 실행된다 · EL 변수는 그대로 | 실측(⑥ (3)) |
| 기본 설정에서 EL 변수는 안 쓰인다 | 실측(⑥ (2) `${input}` · HV000257 WARN) |
| EL 구현은 `tomcat-embed-el`, HV 8.0.3 · API 3.0.2 | 의존성 그래프(⑥-2) |
| Boot는 검증 메시지를 `MessageSource`에서도 찾는다 | 바이트코드(spring-boot-autoconfigure 3.5.15 `ValidationAutoConfiguration`이 `MessageInterpolatorFactory(MessageSource)`를 만든다). 섞일 때의 순서는 재지 않았다 |
| Spring의 Validator에서는 `@Autowired`가 채워진다 · 검사기는 빈이 아니다 | 실측(⑦ (1), 빈 개수 0) |
| 직접 만든 Validator는 NPE(HV000028) | 실측(⑦ (2)) |
| DB 조회 검사기를 동시 요청 둘이 통과할 수 있다 | 추론(검사와 저장 사이의 틈). 재지 않았다 |
| 속성값이 같으면 검사기 하나 · 팩토리마다 따로 · 요청이 늘어도 그대로 | 실측(⑧) |
| 검사기 필드에 요청 값을 담으면 섞인다 | 추론(⑧의 공유 + 여러 스레드). 재지 않았다 |
| `@Valid`가 없으면 안쪽을 안 본다 · 원소 제약은 돈다 | 실측(⑨ · ⑪) |
| javax 어노테이션은 보이지만 검사되지 않는다 | 실측(⑩ javax) |
| 경로 `join.req.phone` · `-parameters` | 실측(⑩ path, `isNamePresent=true`). `-parameters` 없이 컴파일한 것은 돌리지 않았다 |
| Hibernate가 저장 때 검사 · 커밋에서 `TransactionSystemException` · 주입 안 됨 | 실측(⑩ jpa). Hibernate가 자기 `ValidatorFactory`를 만든 것은 NPE에서 본 추론이다. 설정으로 Spring의 Validator를 넘기는 길은 확인하지 않았다 |
| `@ModelAttribute`도 `MethodArgumentNotValidException` | 실측(⑩ model) |
