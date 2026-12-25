# 검증 규칙을 직접 만들 때 — 런북

[concept.md](concept.md)의 실험을 돌리는 절차와, 2026-12-25에 이 맥에서 얻은 출력이다. 시나리오 열일곱을 3번씩 돌렸고, 세 번의 출력이 바이트 단위로 같았다(`md5`로 비교). 시간을 재는 실험은 없다. 위반 **건수 · 경로 · 메시지**와 HTTP **상태 · 본문**만 본다.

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
- [⑨ 안쪽 객체 · 목록 — nested · list](#-안쪽-객체--목록--nested--list)
- [⑩ 서비스 · 경로 이름 · javax · JPA · @ModelAttribute · 구현체 없음](#-서비스--경로-이름--javax--jpa--modelattribute--구현체-없음)
- [단서 — 확인한 것과 추론](#단서--확인한-것과-추론)
- [직접 해 본 결과(스포일러)](#직접-해-본-결과스포일러)

## 준비

- Docker도 외부 DB도 필요 없다. 순수 검증 실험은 서버 없이 `Validator`를 직접 부른다. HTTP 장면(`define` · `type` · `classlevel` · `groups` · `nested` · `list` · `model` · `nohv`)만 `127.0.0.1:18340`에 실제 서버를 띄운다. 맥의 8080은 건드리지 않는다. `jpa`는 H2 메모리 DB를 쓴다.
- 새로 받은 의존성은 하나다. `javax.validation:validation-api:2.0.1.Final`(jar 93,107바이트 · pom)을 2026-12-25에 받았다(새로 받음). concept 11-1 "javax 어노테이션 + jakarta 검증기"를 재현하려고 받았고, 다른 시나리오는 쓰지 않는다. `spring-boot-starter-validation`(Hibernate Validator 8.0.3.Final) · web · data-jpa · h2는 캐시에 있던 것이다(`--offline`으로 빌드해 확인). 모두 소스 세트 `valid`(`src/valid`)에만 넣었다.
- 명령은 레포 루트(`build.gradle`이 있는 곳)에서 친다. Gradle은 JDK 17로 띄우고, 실험 코드는 툴체인 JDK 21로 빌드된다(레포 규칙). fish · zsh 모두에서 도는 `env` 형태다.

```bash
env JAVA_HOME=$HOME/.sdkman/candidates/java/17.0.18-amzn \
  ./gradlew -q --offline validLab -Pscenario=define
```

`JAVA_HOME`은 이 맥의 sdkman 경로다. 자기 JDK 17 경로로 바꿔 쓴다. 아래에서는 짧게 `./gradlew -q validLab ...`으로 적는다. 한 시나리오는 3 ~ 10초쯤 걸린다.

- 환경: macOS 15.8.3(i5-8259U) · JDK 21.0.10 · Spring Boot 3.5.15 · Spring 6.2.19 · Hibernate Validator 8.0.3.Final(Jakarta Validation API 3.0.2) · EL은 tomcat-embed-el 10.1.55 · Hibernate ORM 6.6.53 · H2 2.3.232 · Tomcat 10.1.55.
- **로캘은 `ValidLab.main`이 `Locale.setDefault(Locale.ENGLISH)`로 고정한다.** 내장 제약의 기본 메시지는 JVM 로캘(웹이면 요청의 `Accept-Language`)을 따른다. HTTP 요청에는 `Accept-Language`를 보내지 않았다. 이 맥의 시스템 로캘은 `en_KR`이다.

## 명령과 옵션

| 시나리오 | 노트 | 띄우는 것 | 하는 일 |
| --- | --- | --- | --- |
| `define` | 1 · 2-1 · 2-2 | Validator 직접 / 서버 | 정상 `@Phone`, 필수 요소 하나씩 뺀 셋, `@Retention` 없는 것, 서버에 요청 둘 |
| `type` | 2-3 | Validator 직접 / 서버 | `@Phone Long`에 값 · `null`, HTTP |
| `nulls` | 3 | Validator 직접 | `@Phone` · `@NotBlank @Phone` · 내장 제약에 `null` · `""` |
| `classlevel` | 4 | Validator 직접 / 서버 | `@PasswordMatch` 세 구현, HTTP 셋 |
| `groups` | 5-1 | Validator 직접 / 서버 | 그룹 조합 다섯, HTTP 둘 |
| `compose` | 5-2 | Validator 직접 | 합성 제약 · 입력 넷, 로캘 KOREAN 비교 |
| `message` | 6 | Validator 직접(EL 설정 셋) / Boot 컨텍스트 | 메시지 키, 입력을 메시지에 넣는 방법 |
| `inject` | 7 | Boot 컨텍스트(웹 없음) / Validator 직접 | 필드 · 생성자 주입 검사기, 저장소 빈이 없을 때 |
| `share` | 8 | Validator 직접 · 스레드 8개 | 검사기 인스턴스 수 · `initialize` 수 |
| `nested` | 9-1 | Validator 직접 / 서버 | 안쪽 객체 · 목록 · 원소 제약 |
| `list` | 9-2 | 서버 | 본문이 목록 그 자체 · 감싼 목록 |
| `service` | 10-1 | Validator 직접 / Boot 컨텍스트 | 인터페이스 · 구현의 매개변수 제약, 자기 호출 |
| `path` | 10-2 | Boot 컨텍스트 / Validator 직접 | 메서드 검증의 경로 |
| `javax` | 11-1 | Validator 직접 | javax · jakarta `@NotBlank` |
| `jpa` | 11-2 | Boot 컨텍스트 + H2 | 엔티티 저장 직전 검증(SEQUENCE · IDENTITY · `saveAndFlush`) |
| `model` | 11-3 | 서버 | `@Valid @ModelAttribute` |
| `nohv` | 12-1 | 서버(hibernate-validator 없는 클래스패스) | `@Valid`가 붙은 요청 |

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

패키지 이름 `com.example.demo.notes.valid.`는 `printEx`가 지운다(서버 로그 줄은 그대로). 위반 `Set`처럼 순서가 없는 목록은 문자열로 정렬해 찍었다. 로그는 WARN 이상만, 스택 트레이스 없이(`%nopex`) 찍는다.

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
- (4)의 `ERROR` 줄은 Tomcat이 남긴 것이다. 실험 advice(`WebApp.ApiErrors`)는 error-response 4-1 advice 중 `errors`를 만드는 부분만 같고 `Exception` 처리기가 없어서 이 예외를 안 받는다. 본문은 Boot 기본 `/error` JSON이다.
- 4-1 advice 전체였다면: HV000074 `ConstraintDefinitionException`과 ② HV000030 `UnexpectedTypeException`은 둘 다 `jakarta.validation.ValidationException`의 자식이고 `ConstraintViolationException`이 아니다(jakarta.validation-api 3.0.2 javap: `ConstraintDefinitionException extends ValidationException`, `UnexpectedTypeException extends ConstraintDeclarationException extends ValidationException`). 그래서 `ConstraintViolationException`을 400으로 바꾸는 처리기에는 안 걸리고 `Exception` 처리기(ProblemDetail 500 + `log.error`)로 갈 것이다(추론, 그 advice로는 재지 않았다).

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

concept 6절. 사용자 번들은 `src/valid/resources/ValidationMessages.properties`. 입력을 메시지에 넣는 방법은 셋이다. `concat`은 입력을 템플릿 문자열에 이어 붙이고, `param`은 `addMessageParameter("input", v)` + 템플릿 `{input}`, `var`는 `addExpressionVariable("input", v)` + 템플릿 `${input}`이다(`Messages.java`).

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
## (4) 기본 설정 + 검사기가 위반마다 enableExpressionLanguage() 를 부르면
  입력 admin
    → 위반 2건
      경로 "concat" · @NoAdminConcatEl · 쓸 수 없는 이름: admin
      경로 "param" · @NoAdminParamEl · 쓸 수 없는 이름: admin
  입력 admin${1+1}
    → 위반 2건
      경로 "concat" · @NoAdminConcatEl · 쓸 수 없는 이름: admin2
      경로 "param" · @NoAdminParamEl · 쓸 수 없는 이름: admin2
  입력 admin${'x'.toUpperCase()}
ERROR [ElTermResolver] HV000264: Unable to interpolate EL expression '${'x'.toUpperCase()}' as it uses a disabled feature.
ERROR [ElTermResolver] HV000264: Unable to interpolate EL expression '${'x'.toUpperCase()}' as it uses a disabled feature.
    → 위반 2건
      경로 "concat" · @NoAdminConcatEl · 쓸 수 없는 이름: admin${'x'.toUpperCase()}
      경로 "param" · @NoAdminParamEl · 쓸 수 없는 이름: admin${'x'.toUpperCase()}
  입력 admin{validation.phone}
    → 위반 2건
      경로 "concat" · @NoAdminConcatEl · 쓸 수 없는 이름: admin전화번호 형식이 아니다
      경로 "param" · @NoAdminParamEl · 쓸 수 없는 이름: admin{validation.phone}
## (5) Boot 컨텍스트의 Validator 빈(기본 설정)으로 (2)와 같은 것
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
```

- (2)의 `WARN`은 `var`(EL 변수)를 쓴 검사기에서 입력마다 한 번씩 찍혔다. 기본 설정에서 검사기가 만든 위반은 EL을 계산하지 않는다는 뜻이다.
- (3)의 설정은 `Configuration.addProperty("hibernate.validator.custom_violation_expression_language_feature_level", "bean-methods")`다. `bean_methods`로 쓰면 팩토리를 만들 때 `HV000262: Unable to find an expression language feature level for value bean_methods.`로 실패했다. 받는 값은 HV 8.0.3 jar의 `ExpressionLanguageFeatureLevel`(javap)에서 `default` · `none` · `variables` · `bean-properties` · `bean-methods`였다.
- (4)는 설정을 건드리지 않고 검사기가 위반마다 `HibernateConstraintValidatorContext`의 `enableExpressionLanguage()`를 부른 것이다. 산술 `${1+1}`은 계산됐고, 메서드 호출은 `HV000264` ERROR 로그와 함께 글자 그대로 남았다.
- (5)는 Boot 컨텍스트의 `jakarta.validation.Validator` 빈이다. (2)와 줄마다 같았다.
- 보간 순서는 HV 8.0.3 `AbstractMessageInterpolator.interpolateMessage`의 바이트코드에서 확인했다. 번들 `{키}`(`resolveMessage`) → 매개변수(`InterpolationTermType.PARAMETER`) → EL(`InterpolationTermType.EL`, 기능 수준이 `NONE`이 아닐 때만) 순서로 부른다. `param`이 EL이 켜졌을 때 계산된 것은 매개변수를 끼운 뒤 EL 단계가 돌기 때문이다.

### ⑥-1. 입력별 결과 표

(2) · (4) · (3)을 한 표로 모았다. "기본"은 HV 8 기본 설정이다.

| 입력 | 기본 · concat | 기본 · param | 기본 · var | `enableExpressionLanguage()` · concat = param | `bean-methods` · concat = param | `bean-methods` · var |
| --- | --- | --- | --- | --- | --- | --- |
| `admin` | `admin` | `admin` | `${input}` | `admin` | `admin` | `admin` |
| `admin${1+1}` | `admin${1+1}` | `admin${1+1}` | `${input}` | **`admin2`** | **`admin2`** | `admin${1+1}` |
| `admin${'x'.toUpperCase()}` | 그대로 | 그대로 | `${input}` | 그대로(HV000264) | **`adminX`** | 그대로 |
| `admin{validation.phone}` | **`admin전화번호 형식이 아니다`** | `admin{validation.phone}` | `${input}` | concat **`admin전화번호 형식이 아니다`** · param 그대로 | concat **`admin전화번호 형식이 아니다`** · param 그대로 | 그대로 |

- 이어 붙인 입력의 `{키}`는 어느 설정에서나 해석됐다. 입력이 템플릿의 일부가 되기 때문이다.
- `var`는 `bean-methods`에서도 값 안의 `${…}`를 다시 계산하지 않았다. EL 변수의 값은 식이 아니라 값으로 들어간다. 대신 기본 설정에서는 쓸 수 없다(`${input}` + HV000257).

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
- **EL 구현은 `tomcat-embed-el`**이다. validation 스타터가 직접 끌어오고, web 스타터도 끌어온다. 그래서 웹이 없는 앱에도 있다. `org.glassfish.expressly:expressly`는 그래프에 없다.

## ⑦ 검사기 안의 빈 — inject

concept 7절. 저장소 `MemberRepo`는 `kim@example.com` 하나만 있는 흉내다. `UniqueEmailValidator`는 `@Autowired` 필드, `CtorUniqueEmailValidator`는 생성자로 저장소를 받는다(`Inject.java`).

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
  CtorJoinForm("kim@example.com")  — 생성자 주입 검사기
    → 위반 1건
      경로 "email" · @CtorUniqueEmail · 이미 가입한 이메일이다

## (2) Validation.buildDefaultValidatorFactory() 로 직접 만든 Validator — 단위 테스트의 흔한 모양
  JoinForm("lee@example.com")      — 필드 주입 검사기
    → 예외 ValidationException: HV000028: Unexpected exception during isValid call.
      원인 NullPointerException: Cannot invoke "Inject$MemberRepo.exists(String)" because "this.repo" is null
  CtorJoinForm("lee@example.com")  — 생성자 주입 검사기
    → 예외 ValidationException: HV000064: Unable to instantiate ConstraintValidator: Inject$CtorUniqueEmailValidator.
      원인 NoSuchMethodException: Inject$CtorUniqueEmailValidator.<init>()
## (3) 검사기를 new 로 만들어 isValid 를 직접 — 가짜 저장소
  isValid("kim@example.com") → false · isValid("lee@example.com") → true
## (4) Spring 이 만든 Validator — 저장소(MemberRepo) 빈이 없는 컨텍스트
  JoinForm("lee@example.com")
    → 예외 UnsatisfiedDependencyException: Error creating bean with name 'Inject$UniqueEmailValidator': Unsatisfied dependency expressed through field 'repo': No qualifying bean of type 'Inject$MemberRepo' available: expected at least 1 bean which qualifies as autowire candidate. Dependency annotations: {@org.springframework.beans.factory.annotation.Autowired(required=true)}
      원인 NoSuchBeanDefinitionException: No qualifying bean of type 'Inject$MemberRepo' available: expected at least 1 bean which qualifies as autowire candidate. Dependency annotations: {@org.springframework.beans.factory.annotation.Autowired(required=true)}
```

- (2)의 생성자 주입 검사기는 기본 `ConstraintValidatorFactory`가 인자 없는 생성자를 찾다가 실패했다(`NoSuchMethodException … <init>()`).
- (4)는 `MemberRepo`를 컨텍스트에 넣지 않은 것이다. 컨텍스트는 떴고, 검사하는 순간 검사기를 만들다 실패했다.

## ⑧ 공유 인스턴스 — share

concept 8절. `PhoneValidator`는 그대로 두고, 실험용 `Counting`이 검사기를 만드는 공장(`ConstraintValidatorFactory`)을 바꿔 `PhoneValidator` 자리에 세는 하위 클래스를 넣었다. 인스턴스는 `IdentityHashMap`으로 만든 집합에 `isValid`의 `this`를 넣어 셌다(같은 객체면 하나).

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

- (3) 다른 DTO의 `@Phone`(같은 속성값)은 새 객체를 만들지 않았다. 묶는 단위는 DTO가 아니라 어노테이션의 속성값이다.
- (4) 팩토리를 하나 더 만들면 처음부터 다시 만들었다. 캐시는 팩토리마다 따로다.
- 묶는 열쇠에 검사할 타입(T)도 들어간다는 것은 HV 8.0.3 `ConstraintValidatorManagerImpl`의 캐시 키(`CacheKey`의 필드가 어노테이션 설명 · `validatedType` · 검사기 공장 · 초기화 문맥이다, javap)로 본 것이다. 타입을 바꿔 재지는 않았다.

## ⑨ 안쪽 객체 · 목록 — nested · list

concept 9-1.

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

concept 9-2. 같은 `Item`을 본문 목록으로 받는 엔드포인트 셋이다. `/bulk`는 `@RequestBody @Valid List<Item>`, `/bulk-size`는 거기에 `@Size(max = 2)`, `/wrap`은 `record Wrap(@Valid @Size(max = 2) List<Item> items)`다.

```bash
./gradlew -q validLab -Pscenario=list
```

```text
## 본문이 목록일 때 — 둘째 품목 name="" qty=0 / 품목 셋
POST /bulk  본문 [{"name":"펜","qty":1},{"name":"","qty":0}]
  → 400
  본문: {"title":"Bad Request","status":400,"detail":"Validation failure"}
  MVC 예외: HandlerMethodValidationException
  매개변수 items · ParameterErrors · 원소 1 · [name: must not be blank | qty: must be greater than or equal to 1]

POST /bulk-size  본문 [{"name":"a","qty":1},{"name":"b","qty":1},{"name":"c","qty":1}]
  → 400
  본문: {"title":"Bad Request","status":400,"detail":"Validation failure"}
  MVC 예외: HandlerMethodValidationException
  매개변수 items · ParameterValidationResult · 원소 null · [size must be between 0 and 2]

POST /wrap  본문 {"items":[{"name":"펜","qty":1},{"name":"","qty":0}]}
  → 400
  본문: {"title":"Bad Request","status":400,"detail":"입력값을 확인한다","code":"INVALID","errors":[{"field":"items[1].name","message":"must not be blank"},{"field":"items[1].qty","message":"must be greater than or equal to 1"}]}
  MVC 예외: MethodArgumentNotValidException
  getFieldErrors 2개 [items[1].name, items[1].qty] · getGlobalErrors 0개 []
```

- `HandlerMethodValidationException` 줄은 실험 advice가 `getParameterValidationResults()`를 풀어 찍은 것이다(응답 본문에는 없다). `/bulk`의 메시지 둘은 돌릴 때마다 순서가 바뀌어 정렬해 찍었다.
- 응답 본문은 `ResponseEntityExceptionHandler`의 기본 ProblemDetail이다. 4-1 advice는 이 예외를 따로 다루지 않아 `code` · `errors`가 없다.

## ⑩ 서비스 · 경로 이름 · javax · JPA · @ModelAttribute · 구현체 없음

concept 10-1. `Service.java`의 서비스들이다.

```bash
./gradlew -q validLab -Pscenario=service
```

```text
## (1) Hibernate Validator 를 직접 — getExecutableValidator().validateParameters(…)
  인터페이스에만 @Valid — OnlyIfaceImpl.join("")
    → 위반 1건
      경로 "join.r.email" · @NotBlank · must not be blank
  구현에만 @Valid — OnlyImpl.join("")
    → 예외 ConstraintDeclarationException: HV000151: A method overriding another method must not redefine the parameter constraint configuration, but method OnlyImpl#join(JoinReq) redefines the configuration of OnlyImplApi#join(JoinReq).
  둘 다 @NotNull — Both.find(null)
    → 위반 1건
      경로 "find.id" · @NotNull · must not be null
## (2) Spring 의 @Validated 빈 — 인터페이스로 주입받아 부른다
  MemberService.join("")        — 구현에만 @Valid
    → 예외 ConstraintDeclarationException: HV000151: A method overriding another method must not redefine the parameter constraint configuration, but method MemberServiceImpl#join(JoinReq) redefines the configuration of MemberService#join(JoinReq).
  PlainService.join("")         — 인터페이스 · 구현 둘 다 @Valid
    → 예외 ConstraintViolationException
    → 위반 1건
      경로 "join.r.email" · @NotBlank · must not be blank
  PlainService.joinAll([""])    — 안에서 this.join
    → 모두 가입
```

- (1) HV를 직접 부른 것과 (2) Spring의 `@Validated` 빈 프록시가 같은 규칙을 따랐다. 구현에만 매개변수 제약이 있으면 HV000151이다.
- (2)의 `PlainService.joinAll`은 안에서 `this.join`을 불러 프록시를 거치지 않았다. 빈 이메일이 그대로 "가입"됐다.

concept 10-2.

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

concept 11-1.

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

concept 11-2. `PhoneEntity`는 `@Id @GeneratedValue`(전략 기본값, H2에서 SEQUENCE), `IdPhoneEntity`는 `@GeneratedValue(strategy = IDENTITY)`, `EmailEntity`는 7절의 `@UniqueEmail`을 붙였다.

```bash
./gradlew -q validLab -Pscenario=jpa
```

```text
## (1) PhoneRepo.save(new PhoneEntity("abc"))  — 엔티티 필드에 @Phone · id 는 SEQUENCE
    → 예외 TransactionSystemException: Could not commit JPA transaction
      원인 RollbackException: Error while committing the transaction
      원인 ConstraintViolationException: Validation failed for classes [jpa.PhoneEntity] during persist time for groups [jakarta.validation.groups.Default, ]
    저장된 행: 0
## (1-b) PhoneRepo.saveAndFlush(new PhoneEntity("abc"))
    → 예외 ConstraintViolationException: Validation failed for classes [jpa.PhoneEntity] during persist time for groups [jakarta.validation.groups.Default, ]
    저장된 행: 0
## (1-c) IdPhoneRepo.save(new IdPhoneEntity("abc"))  — id 만 IDENTITY
    → 예외 ConstraintViolationException: Validation failed for classes [jpa.IdPhoneEntity] during persist time for groups [jakarta.validation.groups.Default, ]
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

이 시나리오가 넣는 설정은 아래 셋뿐이다(`ValidLab.jpa`). `jakarta.persistence.validation.mode`는 건드리지 않았다.

```properties
spring.datasource.url=jdbc:h2:mem:valid;DB_CLOSE_DELAY=-1
spring.jpa.hibernate.ddl-auto=create-drop
logging.level.org.hibernate.orm.deprecation=OFF
```

- (1) SEQUENCE는 `save`가 id만 받아 오고 INSERT를 커밋까지 미뤘다. 검증은 INSERT 직전(Hibernate의 저장 전 이벤트)에 돌아서 커밋에서 `TransactionSystemException`으로 싸여 나왔다.
- (1-b) · (1-c) `saveAndFlush`와 IDENTITY(INSERT를 해야 id를 안다)는 그 줄에서 바로 `ConstraintViolationException`이었다.
- error-response 4-1 advice는 `ConstraintViolationException`을 400으로 바꾸므로, (1-b) · (1-c)가 컨트롤러까지 올라가면 400이 나간다(추론, 그 advice로는 재지 않았다).

concept 11-3.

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

  MethodArgumentNotValidException 의 부모 클래스: org.springframework.validation.BindException
```

concept 12-1 0단계. `nohv`만 `build.gradle`이 다른 main(`nohv.NoHvLab`)을, 실행 클래스패스에서 `hibernate-validator-*.jar` 하나만 뺀 채 띄운다. `jakarta.validation-api`는 남아서 컴파일도 실행도 된다.

```bash
./gradlew -q validLab -Pscenario=nohv
```

```text
## 실행 클래스패스에 hibernate-validator 가 없는 앱
  HibernateValidator 클래스가 있나: false
  jakarta.validation.Valid 클래스가 있나: true
  앱 시작: 성공 · mvcValidator 빈: ValidatorAdapter

POST /join  본문 {"email":""}
  → 200
  본문: 저장: email=''
```

- 앱 시작에도 요청에도 경고 로그가 없었다(로그 수준 WARN). `mvcValidator` 빈은 `ValidatorAdapter`였다.
- 자기 앱에 구현체가 있는지는 `./gradlew dependencies --configuration runtimeClasspath | grep hibernate-validator`로 본다. 한 줄도 없으면 이 상태다.

## 단서 — 확인한 것과 추론

| 노트의 문장 | 근거 |
| --- | --- |
| 필수 요소가 빠지면 컴파일 · 앱 시작은 되고 첫 검사에서 HV000074 | 실측(① (2) · (4)) |
| HTTP로는 500 + Tomcat ERROR, 매번 | 실측(① (4) 요청 둘) |
| 4-1 advice 전체라면 ProblemDetail 500 + `log.error` | 추론(① 끝, 예외 계층 javap + 4-1 advice 소스) |
| `@Retention`이 없으면 위반 0건, 경고 없음 | 실측(① (3), 로그 없음) |
| `@Phone Long`은 `null`이어도 HV000030, HTTP 500 | 실측(②) |
| 타입별 검사기를 나열하면 골라 쓴다 | 문서 근거(Jakarta Validation 명세). 재지 않았다 |
| 값의 모양을 보는 내장 제약(잰 셋)은 `null`을 통과, `""`은 제약마다 다르다 | 실측(③ (3)) |
| 빈 경로 위반은 전역 오류(`ObjectError`)가 된다 · advice가 버린다 | 실측(④ `getGlobalErrors 1개` · `errors":[]`) |
| ① 없이 ② ③이면 2건 | 실측(④ C) |
| 그룹을 주면 그룹 없는 제약이 빠진다 · `extends Default`로 고친다 | 실측(⑤ · 맨 끝 표) |
| `@ReportAsSingleViolation`이면 한 건 | 실측(⑤ compose) |
| 로캘에 따라 기본 문구가 바뀐다 | 실측(⑤ compose의 KOREAN 비교) · error-response 4-1의 `Accept-Language` 실측 |
| `javax.` 메시지 키는 안 먹는다 · 없는 키는 그대로 | 실측(⑥ (1) · ⑤) |
| 이어 붙인 입력의 `{키}`가 해석된다 · 기본 설정에서 `${}`는 그대로 | 실측(⑥ (2)) |
| `enableExpressionLanguage()`를 부르면 concat · param 모두 산술이 계산된다 | 실측(⑥ (4)) |
| `bean-methods`면 메서드 호출까지 계산된다 · EL 변수 값은 다시 계산되지 않는다 | 실측(⑥ (3)) |
| 보간 순서 `{키}` → 매개변수 → EL | 바이트코드(HV 8.0.3 `AbstractMessageInterpolator.interpolateMessage`) |
| Spring Validator 빈에서도 같은 메시지 | 실측(⑥ (5)) |
| 옛 Boot 2(HV 6.2 미만)는 EL을 기본으로 계산할 수 있다 | 확인하지 못했다(그 버전을 받지 않았다) |
| EL 구현은 `tomcat-embed-el`, HV 8.0.3 · API 3.0.2 | 의존성 그래프(⑥-2) |
| Boot는 검증 메시지를 `MessageSource`에서도 찾는다 | 바이트코드(spring-boot-autoconfigure 3.5.15 `ValidationAutoConfiguration`이 `MessageInterpolatorFactory(MessageSource)`를 만든다). 섞일 때의 순서는 재지 않았다 |
| Spring의 Validator에서는 필드 · 생성자 주입 모두 채워진다 · 검사기는 빈이 아니다 | 실측(⑦ (1), 빈 개수 0) |
| 직접 만든 Validator는 필드 주입이면 NPE(HV000028), 생성자 주입이면 HV000064 | 실측(⑦ (2)) |
| 검사기를 `new`로 만들어 `isValid`를 직접 부를 수 있다 | 실측(⑦ (3)) |
| 저장소 빈이 없으면 `UnsatisfiedDependencyException` | 실측(⑦ (4)) |
| `@WebMvcTest`에서는 `@MockitoBean`으로 넣는다 | 문서 근거. 재지 않았다 |
| 수정 DTO의 `@UniqueEmail`은 자기 이메일에 걸린다 | 추론(⑦의 검사기가 저장소만 본다). 재지 않았다 |
| DB 조회 검사기를 동시 요청 둘이 통과할 수 있다 | 추론(검사와 저장 사이의 틈). 재지 않았다 |
| 속성값이 같으면 검사기 하나 · 팩토리마다 따로 · 요청이 늘어도 그대로 | 실측(⑧) |
| 캐시 열쇠에 검사할 타입도 들어간다 | 바이트코드(⑧ 끝). 재지 않았다 |
| 검사기 필드에 요청 값을 담으면 섞인다 | 추론(⑧의 공유 + 여러 스레드). 재지 않았다 |
| `@Valid`가 없으면 안쪽을 안 본다 · 원소 제약은 돈다 | 실측(⑨ nested · 맨 끝 표) |
| 본문이 목록이면 `HandlerMethodValidationException` · 감싸면 `items[1].name` | 실측(⑨ list) |
| 구현에만 매개변수 제약이면 HV000151 · 인터페이스에만 · 둘 다 같으면 돈다 · `this.` 호출은 검사 없음 | 실측(⑩ service) |
| 경로 `join.req.phone` · `-parameters` | 실측(⑩ path, `isNamePresent=true`). `-parameters` 없이 컴파일한 것은 돌리지 않았다 |
| javax 어노테이션은 보이지만 검사되지 않는다 | 실측(⑩ javax) |
| Hibernate가 저장 때 검사 · SEQUENCE는 커밋에서 `TransactionSystemException` · IDENTITY · `saveAndFlush`는 바로 `ConstraintViolationException` | 실측(⑩ jpa) |
| JPA 저장 직전 검증에서는 주입이 안 된다 | 실측(⑩ jpa (3) NPE). Hibernate가 Spring의 Validator를 쓰지 않았다는 것은 NPE에서 본 추론이다. 설정으로 넘기는 길은 확인하지 않았다 |
| JPA의 `ConstraintViolationException`이 4-1 advice로 400 | 추론(⑩ jpa 끝) |
| `@ModelAttribute`도 `MethodArgumentNotValidException`(`BindException`의 하위) | 실측(⑩ model, 부모 클래스 줄). 다른 버전은 재지 않았다 |
| 구현체가 없으면 `@Valid`가 200, 경고 없음 | 실측(⑩ nohv) |

## 직접 해 본 결과(스포일러)

concept 12-2의 "할 수 있다" 항목을 직접 해 보고 되돌린 결과다. 먼저 해 보고 맞춰 본다.

| 고친 곳 | 시나리오 | 결과 |
| --- | --- | --- |
| `Phone.java` · `PhoneValidator.java`를 지우고 빈 파일에 다시 씀(`@Target`에 `TYPE_USE`, `allowHyphen`, 정규식 `01\d-?\d{3,4}-?\d{4}` · `01\d{8,9}`) | `define` · `nested` · `share` | `define` (1) 0건 · 1건, `nested`에 `phones[1].<list element>`, `share` 3개 · 6개 |
| `Pw.java` `MatchA`에 ① ② ③ | `classlevel` | `/join-a` 400, `errors":[{"field":"passwordConfirm","message":"비밀번호 확인이 다르다"}]`, `getGlobalErrors 0개` |
| `Groups.java` `OnCreate extends Default` | `groups` | `validate(p, OnCreate.class)` 위반 1건, `POST /posts` 400 |
| `ValidationMessages.properties`의 `javax.validation…Size.message` → `jakarta.validation…Size.message` | `compose` | `경로 "each" · @Size · 길이는 2 ~ 10자다`. 사용자 번들이 로캘보다 먼저라 `(비교) KOREAN` 줄도 `길이는 2 ~ 10자다`로 바뀐다 |
| `Nested.java` `items` 앞에 `@Valid` | `nested` | 위반 6건(`items[1].name` · `items[1].qty`가 더해짐) |
