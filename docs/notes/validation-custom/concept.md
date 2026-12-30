# 검증 규칙을 직접 만들 때 — `@Constraint` · null · 클래스 레벨 · 그룹 · 메시지 · 빈 주입 · 공유 인스턴스

> **실무 노트** — [예외가 HTTP 응답이 될 때 3절](../error-response/concept.md#3-valid-실패--본문--경로-변수--validated)이 `@NotBlank` · `@Email` 같은 **이미 있는** 제약으로 400을 만들었다. 이 노트는 제약을 **직접** 만든다. 휴대폰 번호 `@Phone`, 비밀번호 확인 `@PasswordMatch`, 이메일 중복 `@UniqueEmail`을 만들고, 컴파일은 되는데 에러 없이 빠지거나 500이 되는 곳을 하나씩 잰다.

`@Phone`을 만들어 붙였는데 틀린 번호가 그냥 들어온다. 또는 400이 와야 할 요청에 500이 나간다. 검증이 실패하는 길은 둘이다. **에러 없이 통과**(위반 0건)하거나, **검증 자체가 예외**로 터진다. 어느 쪽인지는 붙인 코드만 봐서는 안 보인다.

가져갈 것은 셋이다. 검증이 안 먹을 때 보는 **순서**([12-1 표](#12-1-검증이-안-먹을-때-보는-순서)), 내 제약의 **관례**(null은 통과 · 위반은 필드에 · 상태 없는 검사기), 그리고 **누가 검사기를 만드느냐**(Spring · 직접 · JPA)에 따라 결과가 달라진다는 것이다.

예제는 절마다 작은 요청 DTO(record) 하나다. 중심은 1절에서 만드는 휴대폰 번호 제약 `@Phone`이고, 뒤 절 대부분이 이것을 다시 붙인다. DTO는 실험마다 바뀌어서 각 절의 **실험 준비**에서 필드와 넣는 값을 밝힌다. 코드는 모두 `src/valid`의 실험 코드이고, 테이블은 11-2절의 H2 메모리 DB에만 있다.

절차 · 원본 출력은 [runbook.md](runbook.md), 코드는 [`src/valid`](../../../src/valid/java/com/example/demo/notes/valid/README.md), 용어는 [용어집 오류 응답](../basics/glossary.md#오류-응답).

> **먼저 읽으면 좋은 것**
>
> - [예외가 HTTP 응답이 될 때 3절](../error-response/concept.md#3-valid-실패--본문--경로-변수--validated) · [4-1 업무 · 시스템 예외를 나누는 advice](../error-response/concept.md#4-1-responseentityexceptionhandler를-상속하고-업무--시스템-예외를-나눈다) **(가장 중요)** — `@Valid` 실패가 400이 되는 길과 `errors`를 만드는 advice
> - [기초 12 3절 보존 정책](../basics/12-annotations.md#3-보존-정책--어디까지-살아남나) — 2-2절(`@Retention`을 빠뜨리면)이 기댄다
> - [Spring 기초 7절 싱글톤에 상태를 두면 안 되는 이유](../spring-fundamentals/concept.md#싱글톤에-상태를-두면-안-되는-이유) — 8절(검사기는 하나를 같이 쓴다)이 기댄다

환경: JDK 21.0.10 · Spring Boot 3.5.15 · Spring 6.2.19 · Hibernate Validator 8.0.3.Final(Jakarta Validation API 3.0.2) · Hibernate ORM 6.6.53. 2026-12-25, 시나리오마다 3번 돌려 출력이 같았다(순서가 없는 목록은 정렬해 찍었다). 전체 버전은 runbook 준비. **로캘은 `Locale.ENGLISH`로 고정했다**(내장 제약 문구가 로캘을 따른다, [Jakarta Bean Validation 3.0 명세 6.3.1.2절](https://jakarta.ee/specifications/bean-validation/3.0/jakarta-bean-validation-spec-3.0.html#validationapi-message-defaultmessageinterpolation-locale)).

## 목차

1. [제약 하나 만들기 — `@Phone`과 검사기](#1-제약-하나-만들기--phone과-검사기)
2. [컴파일은 되는데 — 필수 요소 · `@Retention` · 타입](#2-컴파일은-되는데--필수-요소--retention--타입)
3. [null은 통과시킨다 — `@NotBlank`와 나눠 맡기](#3-null은-통과시킨다--notblank와-나눠-맡기)
4. [필드 둘을 같이 보는 규칙 — 클래스 레벨 제약](#4-필드-둘을-같이-보는-규칙--클래스-레벨-제약)
5. [등록과 수정에서 다르게 — 검증 그룹 · 합성 제약](#5-등록과-수정에서-다르게--검증-그룹--합성-제약)
6. [메시지 — `{키}`와 `${식}`](#6-메시지--키와-식)
7. [검사기 안에서 빈을 쓰면](#7-검사기-안에서-빈을-쓰면)
8. [검사기는 하나를 같이 쓴다](#8-검사기는-하나를-같이-쓴다)
9. [안쪽 객체와 목록 — `@Valid`가 있어야 본다](#9-안쪽-객체와-목록--valid가-있어야-본다)
10. [서비스 계층에서 검증할 때](#10-서비스-계층에서-검증할-때)
11. [그 밖에 잰 것 — javax · JPA · `@ModelAttribute`](#11-그-밖에-잰-것--javax--jpa--modelattribute)
12. [검증이 안 먹을 때 · 할 수 있다 · PR에서 물어볼 것](#12-검증이-안-먹을-때--할-수-있다--pr에서-물어볼-것)
13. [핵심 정리 · 지금은 건너뛰어도 되는 것](#13-핵심-정리--지금은-건너뛰어도-되는-것)

---

## 1. 제약 하나 만들기 — `@Phone`과 검사기

### 1-1. 어노테이션 하나, 검사기 하나

**Bean Validation**(자바 객체 검증 표준, 패키지 `jakarta.validation`, [Jakarta Bean Validation 3.0 명세](https://jakarta.ee/specifications/bean-validation/3.0/jakarta-bean-validation-spec-3.0.html))에서 **제약**(constraint)은 "이 값은 이래야 한다"는 규칙을 단 어노테이션이다. `@NotBlank`도 제약이다. 표준 제약으로 못 쓰는 규칙(휴대폰 번호 모양, 두 필드가 같은가, 이미 있는 이메일인가)은 직접 만든다. 그러면 모양 · 형식을 보는 `if`문이 DTO 선언으로 모인다. 저장소 · 현재 상태를 보는 업무 규칙은 서비스에 남는다. DB를 보는 검사기는 최종 보장이 못 된다([7절 검사기 안에서 빈을 쓰면](#7-검사기-안에서-빈을-쓰면)).

만드는 것은 둘이다.

```java
// Phone.java · 일부
@Constraint(validatedBy = PhoneValidator.class)   // 이 검사기로 검사하라
@Target({FIELD, PARAMETER, TYPE_USE})
@Retention(RUNTIME)
public @interface Phone {
    String message() default "{validation.phone}";       // 필수 요소 1
    Class<?>[] groups() default {};                       // 필수 요소 2
    Class<? extends Payload>[] payload() default {};      // 필수 요소 3
    boolean allowHyphen() default true;                   // 내가 더한 속성
}

// PhoneValidator.java · initialize() · isValid() · 일부
public class PhoneValidator implements ConstraintValidator<Phone, String> {
    private Pattern pattern;      // initialize 에서 한 번 정하고 읽기만 한다

    @Override public void initialize(Phone ann) {
        pattern = ann.allowHyphen() ? WITH_HYPHEN : DIGITS_ONLY;
    }

    @Override public boolean isValid(String value,
                                     ConstraintValidatorContext ctx) {
        if (value == null) return true;       // 3절
        return pattern.matcher(value).matches();
    }
}
```

- `ConstraintValidator<A, T>`의 **A**는 읽을 어노테이션, **T**는 검사할 값의 타입이다([명세 3.4절](https://jakarta.ee/specifications/bean-validation/3.0/jakarta-bean-validation-spec-3.0.html#constraintsdefinitionimplementation-validationimplementation)). T가 필드 타입과 안 맞으면 검사하는 순간 예외(HV000030)가 난다([2-3절 타입이 안 맞을 때](#2-3-타입이-안-맞을-때--phone-long)).
- `initialize`는 속성(`allowHyphen`)을 읽고, `isValid`는 값이 맞으면 `true`다.
- 필수 요소([명세 3.1.1절](https://jakarta.ee/specifications/bean-validation/3.0/jakarta-bean-validation-spec-3.0.html#constraintsdefinitionimplementation-constraintdefinition-properties)): `message`는 위반 문구([6절 메시지](#6-메시지--키와-식)), `groups`는 검증 그룹([5-1절 검증 그룹](#5-1-그룹이-default를-상속하지-않으면)), `payload`는 꼬리표(드물다).
- 검사기에 `@Component`는 없다. `validatedBy`가 등록이다.

**Hibernate Validator**(HV)가 Bean Validation의 구현체다([HV 8.0.3 레퍼런스 원본 머리말](https://github.com/hibernate/hibernate-validator/blob/8.0.3.Final/documentation/src/main/asciidoc/pr01.asciidoc)). Spring 없이 직접 불러 본다. 검사할 DTO `JoinReq`는 `@Phone` 필드 하나짜리 record다(`PathCheck.java`).

```java
// ValidLab.java · validator() · define() · 일부
Validator v = Validation.buildDefaultValidatorFactory().getValidator();
// record JoinReq(@Phone String phone)
v.validate(new JoinReq("02-123-4567"));
```

명령을 치는 곳 · `JAVA_HOME`은 [runbook 준비](runbook.md#준비).

```bash
# build.gradle · validLab → ValidLab.java · define()
./gradlew -q validLab -Pscenario=define
```

```text
## (1) 정상 @Phone — Validator 를 직접 만들어 부른다
  JoinReq("010-1234-5678")
    → 위반 0건
  JoinReq("02-123-4567")
    → 위반 1건
      경로 "phone" · @Phone · 전화번호 형식이 아니다
```

**출력 읽는 법**(모든 시나리오가 같은 모양이다. [runbook 출력 읽는 법](runbook.md#출력-읽는-법))

- `## (1) …`은 한 시나리오 안의 장면 이름이다. 본문의 "(3)을 본다"는 이 번호다.
- 두 칸 들여 쓴 줄(`JoinReq("02-123-4567")`)이 검사한 것이고, 그 아래 `→ 위반 N건`이 `validate`가 돌려준 위반 수다.
- `경로 "phone" · @Phone · 문구` 한 줄이 위반 하나다. 경로 · 제약 이름 · 메시지 순이고, 경로 순으로 정렬해 찍었다.
- `→ 예외 X: …`는 위반이 아니라 검사 자체가 던진 예외, `원인 Y: …`는 그 원인이다. 패키지 이름 `com.example.demo.notes.valid.`는 지웠다.
- HTTP 장면은 `POST /경로  본문 {…}` 아래에 `→ 상태`, `본문:`(응답), `MVC 예외:`(advice가 받은 예외)가 온다. 서버 로그는 WARN 이상만, 스택 트레이스 없이 찍었다.

문구는 `ValidationMessages.properties`의 `validation.phone` 값이다([6절 메시지](#6-메시지--키와-식)).

### 1-2. 어디서 깨질까

읽기 전에 답을 적는다. 답은 각 절과 [13절 핵심 정리](#13-핵심-정리--지금은-건너뛰어도-되는-것)에 있다. 고르는 문제의 보기는 가 · 나 · 다로 적었다. 나머지 예측은 각 절 안에 있다.

1. `message()`를 빠뜨린 제약. 가. 컴파일 에러 나. 앱 시작 실패 다. 그 DTO를 처음 검사할 때 예외 (2-1)
2. `@Retention`을 빠뜨린 제약에 틀린 값 `"abc"`. 위반 몇 건? (2-2)
3. `@Phone`만 붙인 필드에 `null` · `""`. 각각 위반 몇 건? (3절)
4. 클래스에 붙인 `@PasswordMatch`가 `return false`만 한다. advice가 만든 `errors`에는 무엇이 있을까? (4절)
5. `OnCreate`가 `Default`를 상속하지 않는다. `@Validated(OnCreate.class)`에 `title: ""`. 상태 코드는? (5-1)
6. `ValidationMessages.properties`에 `javax.validation.constraints.Size.message`를 적었다. 먹을까? (6-1)
7. 검사기의 `@Autowired` 필드. `buildDefaultValidatorFactory()`로 만든 Validator에서는? (7절)
8. `List<Item>`에 `@Valid`가 없다. 안쪽 `Item`의 위반은? (9-1)

---

## 2. 컴파일은 되는데 — 필수 요소 · `@Retention` · 타입

이 절의 HTTP 장면은 `127.0.0.1:18340`에 실제 서버를 띄워 요청을 보냈다(8080은 쓰지 않는다). 응답은 실험 advice(`WebApp.ApiErrors`)가 만든다. [error-response 4-1 업무 · 시스템 예외를 나누는 advice](../error-response/concept.md#4-1-responseentityexceptionhandler를-상속하고-업무--시스템-예외를-나눈다) 중 **`errors`를 만드는 부분만** 같고, `Exception` 처리기는 없다. 그래서 처리 못 한 예외가 Boot 기본 `/error` 500 + Tomcat ERROR로 나간다.

### 2-1. 필수 요소를 빠뜨리면

`message` · `groups` · `payload` 중 하나씩만 뺀 `@Phone` 셋을 만들었다(`Broken.java`). 셋 다 **컴파일은 된다.** 맞는 값 `"010-1234-5678"`로 검사하고, 같은 DTO를 받는 컨트롤러를 띄워 요청도 보냈다.

**실험 준비**: DTO는 그 셋을 필드 `phone` 하나에 각각 붙인 `FormNoMessage` · `FormNoGroups` · `FormNoPayload`다(`Broken.java`). 컨트롤러는 `FormNoGroups`를 받는 `POST /no-groups` 하나이고, 같은 요청을 두 번 보낸다.

**예측**: [1-2 어디서 깨질까](#1-2-어디서-깨질까)의 질문 1. 앱 시작은? 맞는 값이면 괜찮을까? 답을 적고 `./gradlew -q validLab -Pscenario=define`.

<details>
<summary>답 펼치기 (출력의 (2) · (4), 패키지는 줄였다)</summary>

```text
## (2) 필수 요소를 하나씩 뺀 제약 — 컴파일은 됐다
  Validator 만들기 → 성공 (ValidatorImpl)
  FormNoMessage("010-1234-5678")  — message() 없음 · 맞는 값
    → 예외 ConstraintDefinitionException: HV000074: Broken$PhoneNoMessage
      contains Constraint annotation, but does not contain a message parameter.
  …
## (4) HTTP — groups() 없는 제약을 쓰는 DTO 를 받는 컨트롤러
  앱 시작: 성공

POST /no-groups  본문 {"phone":"010-1234-5678"}
ERROR [[dispatcherServlet]] … ConstraintDefinitionException: HV000074: …
  → 500
```

`groups` · `payload`도 같은 HV000074에 낱말만 다르다. 두 번째 요청도 똑같이 500이었다.

</details>

- **앱은 뜨고, 그 DTO를 처음 검사할 때 터진다.** 값이 맞아도 터진다.
- **HTTP로는 500이다.** 검증 실패가 아니라 검증기의 **설정 오류**라서다([명세 3.1절](https://jakarta.ee/specifications/bean-validation/3.0/jakarta-bean-validation-spec-3.0.html#constraintsdefinitionimplementation-constraintdefinition)). 매번 다시 터졌다. HTTP는 `groups()`를 뺀 제약(`/no-groups`)으로만 쟀다. `message()`를 뺀 것도 (2)에서 같은 예외(HV000074)라 500이 될 것이다(추론).
- error-response 4-1 advice 전체였다면 `Exception` 처리기가 받아 ProblemDetail 500 + `log.error`가 됐을 것이다(추론, 그 advice로는 재지 않았다). HV000074(`ConstraintDefinitionException`)는 `ConstraintViolationException`이 아니라 둘 다 `ValidationException`의 자식이라(jakarta.validation-api 3.0.2 javap, [명세 10장](https://jakarta.ee/specifications/bean-validation/3.0/jakarta-bean-validation-spec-3.0.html#exception)), 400으로 바꾸는 `violation` 처리기에는 안 걸린다. 바로 아래 [2-3절 타입이 안 맞을 때](#2-3-타입이-안-맞을-때--phone-long)의 HV000030도 같다.

### 2-2. `@Retention`을 빠뜨리면

`@Retention`을 안 쓰면 `CLASS`이고, 실행 중 리플렉션에 안 보인다([기초 12 3절](../basics/12-annotations.md#3-보존-정책--어디까지-살아남나)). Spring AOP에서의 증상은 [내 어노테이션이 안 먹을 때 4절](../annotation-aop/concept.md#4-살아-있나--retention을-깜빡하면)에 있다.

**실험 준비**: `@Phone`에서 `@Retention` 한 줄만 뺀 `@PhoneNoRet`을 `FormNoRet`의 필드 `phone`에 붙이고, 틀린 값 `"abc"`로 검사한다(`Broken.java`).

**예측**: 1-2 질문 2. 답을 적고 `./gradlew -q validLab -Pscenario=define`의 (3)을 본다.

<details>
<summary>답 펼치기</summary>

```text
## (3) @Retention 을 뺀 제약 (@PhoneNoRet) — 틀린 값 "abc"
  FormNoRet("abc")
    → 위반 0건
  phone 필드의 getAnnotations() → []
```

</details>

**오류도 경고도 없이 0건이다.** HV에게는 "제약 없는 필드"다.

### 2-3. 타입이 안 맞을 때 — `@Phone Long`

`PhoneValidator`의 T는 `String`이다. 번호를 숫자로 받겠다고 `@Phone Long phone`을 썼다.

**실험 준비**: DTO는 `FormLong(@Phone Long phone)`이다(`Broken.java`). Validator로 `1012345678L`과 `null`을 검사하고, HTTP는 `POST /type`에 `{"phone":1012345678}`을 보낸다.

**예측**: HTTP 응답은 400일까 500일까? 값이 `null`이면?

```bash
# build.gradle · validLab → ValidLab.java · type()
./gradlew -q validLab -Pscenario=type
```

<details>
<summary>답 펼치기</summary>

```text
  FormLong(1012345678L)
    → 예외 UnexpectedTypeException: HV000030: No validator could be found for
      constraint 'Phone' validating type 'java.lang.Long'. Check
      configuration for 'phone'
  FormLong(null)
    → 예외 UnexpectedTypeException: HV000030: …(같다)
## (2) HTTP — @RequestBody @Valid FormLong
POST /type  본문 {"phone":1012345678}
ERROR [[dispatcherServlet]] … UnexpectedTypeException: HV000030: …
  → 500
```

</details>

**500이다. 값이 `null`이어도 터진다.** HV는 값을 보기 전에 타입에 맞는 검사기부터 고른다([명세 5.7.4절](https://jakarta.ee/specifications/bean-validation/3.0/jakarta-bean-validation-spec-3.0.html#constraintdeclarationvalidationprocess-validationroutine-typevalidatorresolution)). 여러 타입에 쓰려면 `validatedBy`에 타입별 검사기를 나열한다(재지 않았다).

---

## 3. null은 통과시킨다 — `@NotBlank`와 나눠 맡기

`PhoneValidator`는 `null`이면 `true`다. 일부러다.

**실험 준비**(`ValidLab.java` · `nulls()`): DTO 셋에 `null`과 `""`을 넣는다. `Optional(@Phone phone)`은 선택 입력, `Required(@NotBlank @Phone phone)`은 필수 입력, `Builtins`는 내장 제약 비교용으로 필드 `size` · `pattern` · `email`에 `@Size(min = 2)` · `@Pattern(regexp = "^01.*")` · `@Email`을 하나씩 붙였다. 출력의 `…`는 그 밖의 값 한 건씩을 줄인 자리다.

**예측**: 1-2 질문 3. 그리고 `@NotBlank @Phone`에 `""`이면 몇 건? 내장 제약 `@Size(min=2)` · `@Pattern` · `@Email`은 `null`과 `""`을 어떻게 볼까?

```bash
# build.gradle · validLab → ValidLab.java · nulls()
./gradlew -q validLab -Pscenario=nulls
```

<details>
<summary>답 펼치기</summary>

```text
## (1) @Phone 만 — 선택 입력
  Optional(null)
    → 위반 0건
  Optional("")
    → 위반 1건
  …
## (2) @NotBlank @Phone — 필수 입력
  Required(null)
    → 위반 1건
      경로 "phone" · @NotBlank · must not be blank
  Required("")
    → 위반 2건
      경로 "phone" · @NotBlank · must not be blank
      경로 "phone" · @Phone · 전화번호 형식이 아니다
  …
## (3) 내장 제약 @Size(min=2) · @Pattern · @Email
  Builtins(null, null, null)
    → 위반 0건
  Builtins("", "", "")
    → 위반 2건
      경로 "pattern" · @Pattern · must match "^01.*"
      경로 "size" · @Size · size must be between 2 and 2147483647
```

</details>

- **값의 모양을 보는 내장 제약(잰 셋 `@Size` · `@Pattern` · `@Email`)은 `null`을 통과시켰다.** 이 관례([명세 3.4절](https://jakarta.ee/specifications/bean-validation/3.0/jakarta-bean-validation-spec-3.0.html#constraintsdefinitionimplementation-validationimplementation)의 권장)를 따르면 `@Phone` 하나를 선택 입력(`@Phone`만)과 필수 입력(`@NotBlank @Phone`)에 같이 쓴다. `null`에서 `false`면 선택 입력에 못 쓴다.
- **`""`은 제약마다 다르다.** `@Email`은 통과, `@Size(min=2)` · `@Pattern` · `@Phone`은 위반이었다. 그래서 `@NotBlank @Phone`에 `""`이면 두 건이다. 한 건만 원하면 검사기가 `""`도 `true`로 넘긴다.

---

## 4. 필드 둘을 같이 보는 규칙 — 클래스 레벨 제약

"비밀번호 확인이 같은가"는 필드 하나만 봐서는 모른다. 제약을 **클래스**에 붙이고, 검사기의 T를 DTO로 한다. 같은 검사를 세 가지로 구현했다(`Pw.java`).

**실험 준비**: DTO는 `JoinA` · `JoinB` · `JoinC`다. 필드는 셋 다 `@NotBlank String password` · `passwordConfirm`이고, 클래스에 각각 `@PasswordMatchA` · `B` · `C`(이 절에서 `@PasswordMatch`라고 부르는 것)를 붙였다. 두 값이 같으면 `true`인 검사는 셋이 같고, 다를 때 위반을 남기는 방법만 아래 A · B · C로 다르다. HTTP는 `/join-a` · `/join-b` · `/join-c`가 각각 받는다.

```java
// Pw.java · MatchB.isValid() · 일부
// A: return false 만
// B: ① ② ③ 모두
// C: ① 없이 ② ③
ctx.disableDefaultConstraintViolation();      // ① 클래스의 기본 위반을 끈다
ctx.buildConstraintViolationWithTemplate(
        ctx.getDefaultConstraintMessageTemplate())
   .addPropertyNode("passwordConfirm")       // ② 위반을 이 필드에 단다
   .addConstraintViolation();                // ③ 등록
return false;
```

응답의 `errors`는 error-response 4-1과 같은 advice가 만든다. 그 두 줄이다.

```java
// valid/WebApp.java · ApiErrors.handleMethodArgumentNotValid() · 일부
p.setProperty("errors", e.getFieldErrors().stream()     // 필드 오류만 옮긴다
        .map(f -> new FieldErr(f.getField(), f.getDefaultMessage())) …);
```

**예측**: 1-2 질문 4. 그리고 C는 몇 건일까? `password="secret1"` · `passwordConfirm="secret2"`를 보낸다.

```bash
# build.gradle · validLab → ValidLab.java · classLevel()
./gradlew -q validLab -Pscenario=classlevel
```

<details>
<summary>답 펼치기 (요약 표, 원본은 runbook ④ 클래스 레벨 제약)</summary>

| 구현 | 위반 · 경로 | `getFieldErrors` | `getGlobalErrors` | 응답의 `errors` |
| --- | --- | --- | --- | --- |
| A | 1건 · `""`(빈 경로) | 0개 | 1개 `joinA` | **`[]`** |
| B | 1건 · `passwordConfirm` | 1개 | 0개 | `[{"field":"passwordConfirm",…}]` |
| C | **2건** · `""` + `passwordConfirm` | 1개 | 1개 `joinC` | `[{"field":"passwordConfirm",…}]` |

세 요청 모두 400 `MethodArgumentNotValidException`이었다.

</details>

- **A는 400인데 `errors`가 빈 목록이다.** 경로가 빈 위반은 Spring에서 필드 오류가 아니라 **전역 오류**(`ObjectError`, 객체 전체에 대한 오류)가 된다. 표의 `joinA`는 그 오류가 붙은 객체 이름이다. advice는 `getFieldErrors()`만 옮긴다. 클라이언트는 "400인데 무엇이 틀렸는지 없음"을 받는다.
- **B가 기본 모양이다.** 위반이 그 입력칸에 붙는다([HV 8.0.3 레퍼런스 원본 6장 Custom property paths](https://github.com/hibernate/hibernate-validator/blob/8.0.3.Final/documentation/src/main/asciidoc/ch06.asciidoc)).
- **C는 응답만 보면 B와 같다.** 그런데 전역 오류가 하나 더 숨어 있다. advice가 `getGlobalErrors()`도 옮기게 고치는 날 같은 문구가 두 번 나온다.

advice에서 `getGlobalErrors()`도 옮겨도 된다. **둘 다 안 고치면 A가 된다.**

---

## 5. 등록과 수정에서 다르게 — 검증 그룹 · 합성 제약

### 5-1. 그룹이 `Default`를 상속하지 않으면

등록에서는 `id`가 없어야 하고 수정에서는 있어야 한다. 같은 DTO에 **검증 그룹**(group, 제약을 골라 켜는 이름표)을 단다. 그룹을 쓰려면 컨트롤러에서 `@Valid` 대신 Spring의 `@Validated(그룹)`을 쓴다([Spring 6.2 `@Validated` 문서](https://docs.spring.io/spring-framework/docs/6.2.x/javadoc-api/org/springframework/validation/annotation/Validated.html)). `@Valid`는 그룹을 못 받는다.

```java
// Groups.java · OnCreate · OnCreateD · PostReq · 일부
public interface OnCreate {}                 // Default 를 상속하지 않는다
public interface OnCreateD extends Default {}

public record PostReq(
    @Null(groups = OnCreate.class) @NotNull(groups = OnUpdate.class) Long id,
    @NotBlank @Size(max = 100) String title) {}       // groups 생략 = Default

// valid/WebApp.java · Api.create()
@PostMapping("/posts")
String create(@RequestBody @Validated(OnCreate.class) PostReq p) { … }
```

**실험 준비**: `/posts-d`가 받는 `PostReqD`는 같은 필드에 그룹만 `OnCreateD` · `OnUpdateD`(둘 다 `extends Default`)로 바꾼 DTO다. Validator로도 같은 값 `PostReq(null, "")`을 그룹 조합별로 검사한다.

**예측**: 1-2 질문 5. `{"id":null,"title":""}`을 `/posts`에 보내면? `OnCreateD`로 받는 `/posts-d`는?

```bash
# build.gradle · validLab → ValidLab.java · groups()
./gradlew -q validLab -Pscenario=groups
```

<details>
<summary>답 펼치기</summary>

```text
  validate(p)                       — 그룹 없이 = Default
    → 위반 1건
      경로 "title" · @NotBlank · must not be blank
  validate(p, OnCreate.class)
    → 위반 0건
  …
POST /posts  본문 {"id":null,"title":""}
  → 200
  본문: 저장: id=null title=''

POST /posts-d  본문 {"id":null,"title":""}
  → 400
  본문: {…,"errors":[{"field":"title","message":"must not be blank"}]}
```

</details>

**200이다. 빈 제목이 저장됐다.** 그룹을 주면 **그 그룹의 제약만** 돈다([명세 5.4절](https://jakarta.ee/specifications/bean-validation/3.0/jakarta-bean-validation-spec-3.0.html#constraintdeclarationvalidationprocess-groupsequence)). `groups`를 안 쓴 `@NotBlank`는 `Default`라 빠진다. 경고도 없다. 그룹이 `Default`를 상속하게 하거나(`OnCreateD`, [명세 5.4.1절](https://jakarta.ee/specifications/bean-validation/3.0/jakarta-bean-validation-spec-3.0.html#constraintdeclarationvalidationprocess-groupsequence-groupinheritance)), `@Validated({OnCreate.class, Default.class})`로 둘 다 적는다.

### 5-2. 합성 제약 — `@ReportAsSingleViolation`

닉네임 규칙(비지 않음 · 2 ~ 10자 · 한글 · 영문 · 숫자)을 매번 셋 붙이지 않고 하나로 묶었다([명세 3.3절 제약 합성](https://jakarta.ee/specifications/bean-validation/3.0/jakarta-bean-validation-spec-3.0.html#constraintsdefinitionimplementation-constraintcomposition)).

```java
// Nickname.java · 일부
@NotBlank
@Size(min = 2, max = 10)
@Pattern(regexp = "^[가-힣a-zA-Z0-9]+$")
@ReportAsSingleViolation          // 셋 중 무엇이 깨지든 한 건으로
@Constraint(validatedBy = {})     // 자기 검사기는 없다
@Target({FIELD, PARAMETER}) @Retention(RUNTIME)
public @interface Nickname {
    String message() default "{validation.nickname}"; … }
```

`Each`는 같은 묶음에서 `@ReportAsSingleViolation` 한 줄만 뺐다.

**실험 준비**: DTO `Nickname.Form(@Nickname String single, @Each String each)`의 두 필드에 같은 값을 넣는다. 값은 `"가"` · `""` · `"kim lee"` · `"김철수"` 넷이다(출력은 앞의 둘).

**예측**: `""`이면 `@Nickname`과 `Each`는 각각 몇 건?

```bash
# build.gradle · validLab → ValidLab.java · compose()
./gradlew -q validLab -Pscenario=compose
```

<details>
<summary>답 펼치기 (일부)</summary>

```text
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
```

</details>

`""`은 `Each`에서 3건, `@Nickname`에서 1건이다. 대신 **무엇이 깨졌는지는 사라진다.** 메시지에 규칙을 다 적는다.

---

## 6. 메시지 — `{키}`와 `${식}`

### 6-1. 키와 덮어쓰기

`message`의 `{키}`는 클래스패스 루트의 `ValidationMessages.properties`에서 찾고, 없으면 HV 안의 기본 번들에서 찾는다([명세 6.3.1.1절](https://jakarta.ee/specifications/bean-validation/3.0/jakarta-bean-validation-spec-3.0.html#validationapi-message-defaultmessageinterpolation-resolutionalgorithm), 이 레포 `src/valid/resources`).

```properties
# ValidationMessages.properties · 일부
validation.phone=전화번호 형식이 아니다
jakarta.validation.constraints.Email.message=이메일 모양이 아니다
jakarta.validation.constraints.Max.message=최대 {value}개다. 받은 값: ${validatedValue}
javax.validation.constraints.Size.message=길이는 {min} ~ {max}자다
```

내장 제약의 문구는 그 제약의 기본 키로 덮어쓴다. 마지막 줄은 Boot 2 시절 글에서 옮겨 온 `javax` 키다.

**실험 준비**: DTO `MsgForm`(`Messages.java`)은 필드 다섯에 제약 하나씩이다. `email`은 `@Email`(jakarta 키로 덮어씀), `name`은 `@Size(min = 2, max = 10)`(javax 키로만 덮어씀), `qty`는 `@Max(10)`, `memo`는 `@NotNull(message = "{nope.key}")`(번들에 없는 키), `phone`은 `@Phone`이다. 값은 모두 틀리게 넣는다(`email="kim"` · `name="k"` · `qty=11` · `memo=null` · `phone="abc"`).

**예측**: 1-2 질문 6. 그리고 번들에 없는 `{nope.key}`를 `message`로 쓰면 무엇이 찍힐까?

```bash
# build.gradle · validLab → ValidLab.java · message()
./gradlew -q validLab -Pscenario=message
```

<details>
<summary>답 펼치기 (출력의 (1))</summary>

```text
## (1) 메시지 키 — email="kim" · name="k" · qty=11 · memo=null · phone="abc"
  MsgForm
    → 위반 5건
      경로 "email" · @Email · 이메일 모양이 아니다
      경로 "memo" · @NotNull · {nope.key}
      경로 "name" · @Size · size must be between 2 and 10
      경로 "phone" · @Phone · 전화번호 형식이 아니다
      경로 "qty" · @Max · 최대 10개다. 받은 값: 11
```

</details>

- **`javax` 키는 안 먹는다.** Boot 3의 제약은 `jakarta.validation.constraints.*`다(Bean Validation 3.0에서 패키지가 `jakarta`로 옮겨졌다, [명세 2.1절](https://jakarta.ee/specifications/bean-validation/3.0/jakarta-bean-validation-spec-3.0.html#whatsnew-30)). 경고도 없다(5-2 합성 제약의 `each`도 그래서 영어였다).
- **없는 키는 `{nope.key}`가 글자 그대로 나간다.** 응답에 중괄호가 보이면 키 오타다.
- `{value}`는 어노테이션 속성, `${validatedValue}`는 검사한 값이다([명세 6.3.1.3절](https://jakarta.ee/specifications/bean-validation/3.0/jakarta-bean-validation-spec-3.0.html#validationapi-message-defaultmessageinterpolation-expressionlanguage)). `${…}`는 **EL**(Expression Language, 문자열 안의 작은 식 언어)로 계산하고, HV는 EL 구현이 따로 있어야 한다([HV 8.0.3 레퍼런스 원본 1장 Unified EL](https://github.com/hibernate/hibernate-validator/blob/8.0.3.Final/documentation/src/main/asciidoc/ch01.asciidoc)). 이 레포의 EL 구현은 validation 스타터가 직접 끌어오는 `tomcat-embed-el`이다(web 스타터도 끌어온다). 웹이 없는 앱에도 있다(runbook ⑥-2 의존성 그래프).
- **`${validatedValue}`는 받은 값을 그대로 되돌린다.** 비밀번호 같은 필드의 메시지에 쓰면 그 값이 응답 · 로그에 남는다([error-response 3-1 틀린 필드는 어디에 남나](../error-response/concept.md#3-1-틀린-필드는-어디에-남나)).

### 6-2. 사용자 입력을 메시지에 넣을 때

"쓸 수 없는 이름: 입력값"을 만들고 싶다. 입력을 템플릿 문자열에 이어 붙이는 것(`concat`)과 메시지 매개변수로 넘기는 것(`param`)을 비교했다.

```java
// Messages.java · ConcatValidator · ParamValidator · isValid() · 일부
// concat: 입력을 템플릿에 이어 붙인다
ctx.buildConstraintViolationWithTemplate("쓸 수 없는 이름: " + v)
// param: 메시지 매개변수로 (hctx 는 HV 확장 HibernateConstraintValidatorContext)
hctx.addMessageParameter("input", v)
    .buildConstraintViolationWithTemplate("쓸 수 없는 이름: {input}")
```

HV 8.0.3의 보간 순서는 **번들의 `{키}` → 매개변수 `{…}` → EL `${…}`**다(`AbstractMessageInterpolator.interpolateMessage` 바이트코드로 확인, EL 단계는 EL이 켜졌을 때만. 명세의 기본 순서는 [6.3.1.1절](https://jakarta.ee/specifications/bean-validation/3.0/jakarta-bean-validation-spec-3.0.html#validationapi-message-defaultmessageinterpolation-resolutionalgorithm)).

**실험 준비**: DTO `NameForm`(`Messages.java`)은 같은 입력을 `concat` · `param` 필드(검사기만 다르다)에 넣는다. 셋째 필드 `var`의 결과는 runbook ⑥에만 있다. 입력은 `admin` · `admin${1+1}` · `admin${'x'.toUpperCase()}` · `admin{validation.phone}` 넷이고, 출력 (2) ~ (5)는 설정만 바꿔 같은 넷을 돌린다.

**예측**: 입력이 `admin{validation.phone}`이면 `concat`의 메시지는? 답을 적고 `./gradlew -q validLab -Pscenario=message`의 (2) ~ (5)를 본다.

<details>
<summary>답 펼치기 (요약, 전체 표는 runbook ⑥ 메시지)</summary>

| 입력 | 설정 | concat | param |
| --- | --- | --- | --- |
| `admin{validation.phone}` | 기본 | **`admin전화번호 형식이 아니다`** | `admin{validation.phone}` |
| `admin${1+1}` | 기본 | `admin${1+1}` | `admin${1+1}` |
| `admin${1+1}` | 기본 + 위반마다 `enableExpressionLanguage()` | **`admin2`** | **`admin2`** |
| `admin${'x'.toUpperCase()}` | `…feature_level=bean-methods` | **`adminX`** | **`adminX`** |

`enableExpressionLanguage()`만 켜면 메서드 호출은 `HV000264` ERROR 로그와 함께 글자 그대로 남았다. Spring Validator 빈에서도 HV 직접 기본 설정과 같았다.

</details>

- **기본 설정에서 이어 붙이면 `{키}`가 해석된다.** 입력이 템플릿이 되어 다른 문구를 끌어온다. `${…}`는 그대로였다(HV 8은 검사기가 만든 위반의 EL을 기본으로 끈다, [HV 8.0.3 레퍼런스 원본 12장 Enabling Expression Language features](https://github.com/hibernate/hibernate-validator/blob/8.0.3.Final/documentation/src/main/asciidoc/ch12.asciidoc)).
- **EL이 켜지면 입력이 식으로 실행된다.** 켜는 자리는 둘이다. 검사기 안의 `enableExpressionLanguage()`(산술까지 됐다)와, 팩토리 설정 `Configuration.addProperty("hibernate.validator.custom_violation_expression_language_feature_level", "bean-methods")`(메서드 호출까지 됐다). 메서드를 부를 수 있으면 서버에서 코드를 돌리는 길이 된다([기초 11 2절 입력이 코드가 될 때](../basics/11-security.md#2-입력이-코드가-될-때--sql-주입과-로그-주입)와 같은 모양).
- **`param`도 EL이 켜지면 계산됐다.** 매개변수를 끼운 다음 EL 단계가 돌기 때문이다(위 순서). 기본 설정에서는 `param`이 안전하다. `enableExpressionLanguage()`를 부르지 않는 한이다.

규칙: **입력을 템플릿 문자열에 이어 붙이지 않는다.** `addMessageParameter`로 넘기고, EL 설정을 바꾸는 코드와 `enableExpressionLanguage()` 호출을 PR에서 본다.

---

## 7. 검사기 안에서 빈을 쓰면

"이미 가입한 이메일인가"는 저장소에 물어야 한다. 검사기에 `@Autowired`를 단다(`Inject.java`, 저장소는 `kim@example.com` 하나를 가진 흉내다).

```java
// Inject.java · UniqueEmailValidator · 일부
public class UniqueEmailValidator
        implements ConstraintValidator<UniqueEmail, String> {
    @Autowired private MemberRepo repo;  // 검사기 클래스에 @Component 는 없다
    public boolean isValid(String email, ConstraintValidatorContext ctx) {
        return email == null || !repo.exists(email);
    }
}
```

같은 DTO를 (1) Boot 컨텍스트의 `jakarta.validation.Validator` 빈으로, (2) `Validation.buildDefaultValidatorFactory()`로 직접 만든 Validator로 검사했다. (2)는 Spring 없는 단위 테스트에서 흔히 쓰는 모양이다.

**실험 준비**: DTO는 `JoinForm(@UniqueEmail String email)`이다. 값은 저장소에 있는 `kim@example.com`과 없는 `lee@example.com` · `park@example.com`이다.

**예측**: 1-2 질문 7.

```bash
# build.gradle · validLab → ValidLab.java · inject()
./gradlew -q validLab -Pscenario=inject
```

<details>
<summary>답 펼치기 (일부)</summary>

```text
  Validator 빈의 클래스: LocalValidatorFactoryBean
  JoinForm("kim@example.com")
    → 위반 1건
  …
  UniqueEmailValidator 빈 개수: 0 · 검사 세 번에 쓰인 인스턴스: 1개
  …
## (2) Validation.buildDefaultValidatorFactory() 로 직접 만든 Validator — …
  JoinForm("lee@example.com")      — 필드 주입 검사기
    → 예외 ValidationException: HV000028: Unexpected exception during isValid call.
      원인 NullPointerException: … because "this.repo" is null
```

</details>

- **Spring이 만든 Validator에서는 주입된다.** `LocalValidatorFactoryBean`이 Spring의 빈 공장으로 검사기를 만들어 `@Autowired`를 채운다([Spring Framework 6.2.19 레퍼런스 원본 Configure Custom Constraints](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/core/validation/beanvalidation.adoc)). 검사기는 빈으로 등록되지 않는다(0개).
- **직접 만든 Validator는 `new`만 한다.** 기본 팩토리는 public 인자 없는 생성자를 쓴다([명세 3.5절](https://jakarta.ee/specifications/bean-validation/3.0/jakarta-bean-validation-spec-3.0.html#constraintsdefinitionimplementation-constraintfactory)). NPE가 HV000028로 싸여 나온다. JPA 저장 직전 검증도 같았다(뒤의 [11-2절 JPA 저장 직전에도 검사한다](#11-2-jpa-저장-직전에도-검사한다)).

**단위 테스트는 어떻게 하나.** 같은 검사를 생성자로 받는 검사기(`CtorUniqueEmailValidator(MemberRepo repo)`)를 더 만들어 잰 결과다(같은 실행의 (1) 끝 · (2) ~ (4)).

| 만드는 쪽 | 필드 주입 검사기 | 생성자 주입 검사기 |
| --- | --- | --- |
| Spring Validator 빈 | 주입됨 | 주입됨 |
| `buildDefaultValidatorFactory()` | NPE(HV000028) | `HV000064: Unable to instantiate ConstraintValidator` |
| 직접 `new CtorUniqueEmailValidator(저장소)` | — | `isValid("kim@example.com", null)` → `false` |
| Spring Validator 빈 · 저장소 빈 없음 | `UnsatisfiedDependencyException` | (재지 않았다) |

검사기 자체는 **`new`로 만들고 가짜 저장소를 넣어 `isValid`를 직접 부르는** 테스트가 가장 가볍다. DTO 전체를 검사하는 테스트는 Spring 컨텍스트의 Validator를 쓴다. 이때 저장소 빈이 없으면 검사하는 순간 `UnsatisfiedDependencyException`이다. `@WebMvcTest`처럼 리포지토리를 안 올리는 테스트에서는 `@MockitoBean`으로 넣는다([Spring Boot 3.5 `@WebMvcTest` 문서](https://docs.spring.io/spring-boot/3.5/reference/testing/spring-boot-applications.html#testing.spring-boot-applications.spring-mvc-tests), 재지 않았다).

**DB를 보는 검사기는 최종 보장이 아니다.** 검사와 저장 사이에 다른 요청이 같은 이메일을 넣을 수 있다. 막는 것은 DB의 유일 제약이다([기초 08 7절 예외 번역](../basics/08-exceptions.md#7-예외-번역--sqlexception이-dataaccessexception이-되기까지)). 검사기는 "친절한 400 문구"용이고, 요청마다 쿼리가 하나 는다. 같은 `@UniqueEmail`을 **수정** DTO에도 붙이면 자기 이메일이 이미 있어서 걸린다. 등록 그룹에만 두거나(5-1 검증 그룹) 서비스에서 확인한다(재지 않았다).

---

## 8. 검사기는 하나를 같이 쓴다

`isValid`를 부른 검사기 객체를 모아 센다(같은 객체는 하나로). `initialize` 호출 수도 센다. 세는 일은 `PhoneValidator`가 아니라 실험용 `Counting`이 한다. 검사기를 만드는 공장을 바꿔 `PhoneValidator` 자리에 세는 하위 클래스를 넣는다.

**실험 준비**: 아래 `ShareForm`의 다섯 필드에 모두 맞는 값을 넣는다(`d`만 하이픈 없는 `01012345678`).

```java
// ValidLab.java · ShareForm
record ShareForm(@Phone String a, @Phone String b, @Phone String c,
                 @Phone(allowHyphen = false) String d,
                 @Phone(message = "다른 문구") String e) {}
```

**예측**: 한 번 검사하면 객체 몇 개? 스레드 8개로 1,000개를 더 검사하면?

```bash
# build.gradle · validLab → ValidLab.java · share()
./gradlew -q validLab -Pscenario=share
```

<details>
<summary>답 펼치기 (출력의 (1) · (2))</summary>

```text
  (1) 한 객체를 한 번 검사
    PhoneValidator 인스턴스 3개 · initialize 호출 3번
  (2) 같은 Validator 로 1,000개를 스레드 8개에서 더 검사
    PhoneValidator 인스턴스 3개 · initialize 호출 3번
```

다른 DTO의 `@Phone`을 검사해도 3개 그대로, `ValidatorFactory`를 하나 더 만들면 6개였다(runbook ⑧ 공유 인스턴스).

</details>

- **속성값이 같으면 한 객체다.** `a` · `b` · `c`가 한 객체를 썼다. `d`(속성이 다름) · `e`(`message`만 다름)는 따로였다. 묶는 단위는 "어노테이션의 속성값 전부 + 검사할 타입(T)"이고, 팩토리마다 따로다.
- **요청이 늘어도 늘지 않는다.** 7절(검사기 안에서 빈을 쓰면)의 Spring Validator에서도 세 번 검사에 하나였다.

그래서 검사기는 **싱글톤 빈처럼** 다룬다. `initialize`에서 정한 필드는 읽기만 하고, `isValid`에서 인스턴스 필드에 요청 값을 담지 않는다. 여러 스레드가 같은 객체를 동시에 부른다([명세 3.4절](https://jakarta.ee/specifications/bean-validation/3.0/jakarta-bean-validation-spec-3.0.html#constraintsdefinitionimplementation-validationimplementation): 검사기 인스턴스를 캐시해도 되고 `isValid`는 스레드에 안전해야 한다. [Spring 기초 7절 싱글톤에 상태를 두면 안 되는 이유](../spring-fundamentals/concept.md#싱글톤에-상태를-두면-안-되는-이유)). `SimpleDateFormat`처럼 스레드에 안전하지 않은 객체([JDK 21 `SimpleDateFormat` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/text/SimpleDateFormat.html#synchronization))도 필드에 두지 않는다.

---

## 9. 안쪽 객체와 목록 — `@Valid`가 있어야 본다

### 9-1. 안쪽 객체 · 목록 필드

```java
// Nested.java · OrderForm
record OrderForm(
    Address home,                    // @Valid 없음
    @Valid Address office,
    List<Item> items,                // @Valid 없음
    @Valid List<Item> checkedItems,
    List<@Phone String> phones) {}   // 원소에 제약
```

**실험 준비**: `Address`는 `@NotBlank city` 하나, `Item`은 `@NotBlank name` · `@Min(1) qty`인 record다(`Nested.java`). 주소는 둘 다 `city=""`, 품목 목록은 둘 다 `[펜 1개, 이름 "" 0개]`, 전화는 `["010-1234-5678", "abc"]`. HTTP는 같은 값을 `POST /orders`로 보낸다.

**예측**: 1-2 질문 8. 위반은 몇 건이고, JSON의 `field`는 어떻게 찍힐까?

```bash
# build.gradle · validLab → ValidLab.java · nested()
./gradlew -q validLab -Pscenario=nested
```

<details>
<summary>답 펼치기</summary>

```text
  OrderForm
    → 위반 4건
      경로 "checkedItems[1].name" · @NotBlank · must not be blank
      경로 "checkedItems[1].qty" · @Min · must be greater than or equal to 1
      경로 "office.city" · @NotBlank · must not be blank
      경로 "phones[1].<list element>" · @Phone · 전화번호 형식이 아니다
…
POST /orders …
  → 400
  getFieldErrors 4개 [checkedItems[1].name, checkedItems[1].qty,
    office.city, phones[1]]
```

</details>

- **`@Valid`가 없는 `home` · `items`는 안을 안 봤다.** 에러 없이 0건이다. 요청 DTO 안의 DTO · 목록에는 `@Valid`를 단다([명세 5.1.3절](https://jakarta.ee/specifications/bean-validation/3.0/jakarta-bean-validation-spec-3.0.html#constraintdeclarationvalidationprocess-requirements-graphvalidation), `List<@Valid Item>`으로 원소에 달아도 된다).
- **`List<@Phone String>`은 `@Valid` 없이도 원소마다 돈다.** 원소 자리에 붙인 제약이라서다(`TYPE_USE`, [기초 12 4절 @Target](../basics/12-annotations.md#4-target--어디에-붙일-수-있나), [HV 8.0.3 레퍼런스 원본 2장 Container element constraints](https://github.com/hibernate/hibernate-validator/blob/8.0.3.Final/documentation/src/main/asciidoc/ch02.asciidoc)). 그래서 `@Phone`의 `@Target`에 `TYPE_USE`를 넣었다.
- 경로는 HV에서 `phones[1].<list element>`, Spring 필드 오류에서 `phones[1]`이다.

### 9-2. 본문이 목록 그 자체일 때

여러 건을 한 번에 받는 API는 본문이 `[…]`다. 셋을 비교했다. `@RequestBody @Valid List<Item>`, 거기에 `@Size(max = 2)`를 더한 것, 목록을 `record Wrap(@Valid @Size(max = 2) List<Item> items)`로 감싼 것이다.

**실험 준비**: 셋은 `/bulk` · `/bulk-size` · `/wrap`이 받는다. 품목은 9-1의 `Item`이고, 본문은 둘째 품목이 `name=""` · `qty=0`인 두 건이다(`/bulk-size`만 맞는 품목 세 건).

**예측**: 셋 다 9-1(안쪽 객체 · 목록 필드)처럼 `MethodArgumentNotValidException`이고 `errors`에 `items[1].name`이 나올까?

```bash
# build.gradle · validLab → ValidLab.java · list()
./gradlew -q validLab -Pscenario=list
```

<details>
<summary>답 펼치기 (줄였다)</summary>

```text
POST /bulk  본문 [{"name":"펜","qty":1},{"name":"","qty":0}]
  → 400
  본문: {"title":"Bad Request","status":400,"detail":"Validation failure"}
  MVC 예외: HandlerMethodValidationException
  매개변수 items · ParameterErrors · 원소 1 · [name: must not be blank | qty: …]
POST /bulk-size  본문 [{…},{…},{…}]
  MVC 예외: HandlerMethodValidationException
POST /wrap  본문 {"items":[…,{"name":"","qty":0}]}
  본문: {…,"errors":[{"field":"items[1].name",…},{"field":"items[1].qty",…}]}
```

`/bulk`의 메시지 둘은 실행마다 순서가 바뀌어 정렬해 찍었다.

</details>

- **목록 그 자체는 다른 예외다.** Spring 문서도 매개변수 하나씩 검증해 `MethodArgumentNotValidException`을 내는 것은 `Collection` 같은 컨테이너가 아닌 객체일 때라고 적는다([Spring Framework 6.2.19 레퍼런스 원본 MVC Validation](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/web/webmvc/mvc-controller/ann-validation.adoc)). `HandlerMethodValidationException`([error-response 3-2 경로 변수 검사](../error-response/concept.md#3-2-경로-변수-검사--spring-61의-메서드-검증))이고, error-response 4-1 advice로는 `errors` 없는 400이 나갔다.
- **객체로 감싸면 9-1(안쪽 객체 · 목록 필드)과 같은 모양**(`items[1].name`)이다. 목록에는 `@Size(max = …)` · `@NotEmpty`도 단다. 상한이 없으면 한 요청에 몇만 건이 들어온다.

---

## 10. 서비스 계층에서 검증할 때

배치 · 스케줄러 · 메시지 소비자는 컨트롤러의 `@Valid`를 거치지 않는다. 그래서 서비스에 `@Validated`를 붙이고 매개변수에 `@Valid`를 단다. 프록시가 검사하고 실패하면 `ConstraintViolationException`이다([Spring Framework 6.2.19 레퍼런스 원본 Spring-driven Method Validation](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/core/validation/beanvalidation.adoc), [error-response 3-3 @Validated를 붙이면](../error-response/concept.md#3-3-validated를-붙이면)).

### 10-1. 인터페이스와 구현 중 어디에 다나

**실험 준비**(`Service.java`): 여기의 `JoinReq`는 1절의 것과 이름만 같은 `record JoinReq(@NotBlank String email)`이다. 두 서비스의 구현 클래스에 `@Validated`가 붙어 있고, Boot 컨텍스트에서 인터페이스로 주입받아 부른다.

**예측**: 인터페이스 `MemberService.join(JoinReq r)`에는 아무것도 없고, 구현 `join(@Valid JoinReq r)`에만 `@Valid`가 있다. 빈 이메일로 부르면? 인터페이스와 구현 둘 다 `@Valid`인 서비스에서 `joinAll`이 안에서 `this.join`을 부르면?

```bash
# build.gradle · validLab → ValidLab.java · service()
./gradlew -q validLab -Pscenario=service
```

<details>
<summary>답 펼치기 (출력의 (2), 줄였다)</summary>

```text
  MemberService.join("")        — 구현에만 @Valid
    → 예외 ConstraintDeclarationException: HV000151: A method overriding
      another method must not redefine the parameter constraint configuration, …
  PlainService.join("")         — 인터페이스 · 구현 둘 다 @Valid
    → 예외 ConstraintViolationException
    → 위반 1건
      경로 "join.r.email" · @NotBlank · must not be blank
  PlainService.joinAll([""])    — 안에서 this.join
    → 모두 가입
```

HV를 직접 부른 (1)도 같았다. 인터페이스에만 `@Valid` → 위반 1건, 구현에만 → HV000151, 둘 다 같은 `@NotNull` → 위반 1건.

</details>

- **구현에만 제약을 더하면 선언 오류다.** HV000151도 `ValidationException`의 자식이라 웹이면 500이다(2-1 필수 요소를 빠뜨리면). 매개변수 제약은 **인터페이스에** 단다([명세 5.6.5절](https://jakarta.ee/specifications/bean-validation/3.0/jakarta-bean-validation-spec-3.0.html#constraintdeclarationvalidationprocess-methodlevelconstraints-inheritance)). 구현에 같은 것을 다시 적는 것은 괜찮았다. 명세는 이것도 금지하고 기본 동작으로 `ConstraintDeclarationException`을 요구하지만, 구현체가 더 느슨한 방식을 따로 두는 것은 허용한다(그 동작에 기대는 코드는 이식성이 없다). HV 8.0.3은 제약 구성이 같으면 HV000151을 내지 않는다([HV 8.0.3 `OverridingMethodMustNotAlterParameterConstraints`](https://github.com/hibernate/hibernate-validator/blob/8.0.3.Final/engine/src/main/java/org/hibernate/validator/internal/metadata/aggregated/rule/OverridingMethodMustNotAlterParameterConstraints.java#L19-L22)).
- **`this.join`은 검사가 없다.** 프록시를 안 거치는 자기 호출이다([내 어노테이션이 안 먹을 때 3절](../annotation-aop/concept.md#3-호출이-프록시를-거치나--this--new--private--final--static)).

### 10-2. 위반 경로 — `join.req.phone`

`@Validated` 빈의 `join(@Valid JoinReq req)`(이 `JoinReq`는 1-1의 `@Phone` 하나짜리, `PathCheck.java`)에 틀린 번호를 넣으면 경로가 Spring에서도, HV를 직접 불러도 `join.req.phone`이었다(`-Pscenario=path`). 매개변수 이름 `req`가 남은 것은 Boot Gradle 플러그인이 `-parameters`로 컴파일해서다([Spring Boot 3.5 Gradle 플러그인 문서](https://docs.spring.io/spring-boot/3.5/gradle-plugin/reacting.html#reacting-to-other-plugins.java)). 이름이 없으면 `arg0`이 된다(재지 않았다).

---

## 11. 그 밖에 잰 것 — javax · JPA · `@ModelAttribute`

원본은 runbook ⑩(서비스 · 경로 이름 · javax · JPA · @ModelAttribute · 구현체 없음).

### 11-1. javax 어노테이션 + jakarta 검증기

Boot 2 시절 코드를 옮기다 `import javax.validation.constraints.NotBlank`가 남았다. 이 실험만을 위해 `javax.validation:validation-api:2.0.1.Final`을 받아 소스 세트 `valid`에만 넣었다(새로 받음).

**실험 준비**: DTO `JavaxForm`의 `javaxName`에는 `javax.validation.constraints.NotBlank`, `jakartaName`에는 `jakarta.validation.constraints.NotBlank`를 붙였다.

**예측**: `javaxName` · `jakartaName` 둘 다 `""`. 위반 몇 건?

<details>
<summary>답 펼치기 (`-Pscenario=javax`)</summary>

```text
  JavaxForm("", "")
    → 위반 1건
      경로 "jakartaName" · @NotBlank · must not be blank
  javaxName 필드의 getAnnotations() → [@javax.validation.constraints.NotBlank]
```

</details>

어노테이션은 실행 중에 **보이는데** 검사는 안 됐다. HV 8은 `jakarta.validation`의 제약만 안다([명세 2.1절](https://jakarta.ee/specifications/bean-validation/3.0/jakarta-bean-validation-spec-3.0.html#whatsnew-30)). javax jar가 딸려 들어온 경우에만 컴파일이 되어 이렇게 조용해진다.

### 11-2. JPA 저장 직전에도 검사한다

엔티티 필드에 `@Phone`과 7절의 이메일 중복 검사 `@UniqueEmail`을 붙이고 Spring Data 리포지토리로 저장했다(H2 메모리 DB, `-Pscenario=jpa`).

**실험 준비**(`jpa/` 패키지): 엔티티는 셋이다. `PhoneEntity`는 `@Phone phone`에 id `@GeneratedValue` 기본(H2에서 SEQUENCE), `IdPhoneEntity`는 id만 `IDENTITY`로 바꾼 것, `EmailEntity`는 `@UniqueEmail email`을 단 것이다. 틀린 번호 `"abc"`와 `"lee@example.com"`을 저장한다.

**예측**: 엔티티의 `@UniqueEmail`(빈을 주입받는 검사기)은 저장할 때 주입될까?

<details>
<summary>답 펼치기 (요약)</summary>

| 저장 | 결과 | 행 |
| --- | --- | --- |
| `save` · id 기본(H2에서 SEQUENCE) | `TransactionSystemException` ← `RollbackException` ← `ConstraintViolationException` | 0 |
| `saveAndFlush` · 같은 엔티티 | `ConstraintViolationException`(바로) | 0 |
| `save` · id `IDENTITY` | `ConstraintViolationException`(바로) | 0 |
| `save` · `@UniqueEmail` 엔티티(SEQUENCE) | `TransactionSystemException` ← … ← HV000028 ← **NPE `this.repo` is null** | 0 |

</details>

- **Hibernate는 Validator가 있으면 저장 때도 검사한다**(설정 없이 켜져 있었다, [HV 8.0.3 레퍼런스 원본 11장 ORM integration](https://github.com/hibernate/hibernate-validator/blob/8.0.3.Final/documentation/src/main/asciidoc/ch11.asciidoc)). 검사는 INSERT 직전에 돈다. SEQUENCE면 INSERT가 커밋까지 미뤄져 커밋에서 싸여 나오고, `IDENTITY` · `saveAndFlush`면 그 줄에서 바로 나왔다.
- **빈을 주입받는 검사기는 여기서 NPE다.** 이 구성에서 Hibernate는 Spring의 Validator를 쓰지 않은 것으로 보인다(NPE에서 본 추론). 빈을 쓰는 제약은 요청 DTO에 둔다.
- error-response 4-1 advice와 만나면, 바로 나온 `ConstraintViolationException`은 `violation` 처리기가 **400**으로 바꿀 것이다(추론, 그 advice로는 재지 않았다). 서버 쪽 엔티티 상태가 틀린 것도 클라이언트 잘못처럼 나간다([error-response 3-3 @Validated를 붙이면](../error-response/concept.md#3-3-validated를-붙이면) 끝).

### 11-3. `@ModelAttribute`로 받으면

쿼리 파라미터를 `@Valid @ModelAttribute JoinReq`로 받아 `GET /model?phone=abc`를 보냈다(`-Pscenario=model`). 400이었고, 던지는 클래스는 `MethodArgumentNotValidException`(`BindException`의 하위, [Spring 6.2 문서](https://docs.spring.io/spring-framework/docs/6.2.x/javadoc-api/org/springframework/web/bind/MethodArgumentNotValidException.html))이다. 옛 `BindException` 처리기도 받는다. 다른 버전은 재지 않았다.

---

## 12. 검증이 안 먹을 때 · 할 수 있다 · PR에서 물어볼 것

### 12-1. 검증이 안 먹을 때 보는 순서

틀린 값이 그냥 들어온다(위반 0건, 오류 없음). 위에서부터 본다.

| 단계 | 질문 | 확인 하나 | 절 |
| --- | --- | --- | --- |
| 0 | 검증기(구현체)가 있나 | `./gradlew dependencies --configuration runtimeClasspath \| grep hibernate-validator` | 아래 |
| 1 | 검증을 켰나 | 매개변수에 `@Valid` · `@Validated`가 있나 | [error-response 3](../error-response/concept.md#3-valid-실패--본문--경로-변수--validated) |
| 2 | 제약이 보이나 | `@Retention(RUNTIME)` · `import jakarta.` | 2-2, 11-1 |
| 3 | 안까지 들어가나 | 안쪽 DTO · `List` 필드에 `@Valid` · 본문이 `List`면 예외가 다르다 | 9 |
| 4 | 그 그룹이 도나 | `@Validated(그룹)`이면 그룹이 `extends Default` | 5-1 |
| 5 | 서비스라면 프록시를 거치나 | `@Validated` 빈 · `this.` 호출이 아닌가 | 10-1 |
| 6 | 값이 `null`인가 | 필수면 `@NotNull` · `@NotBlank` | 3 |

0단계는 `hibernate-validator` jar만 뺀 클래스패스로 띄워 쟀다(`-Pscenario=nohv`, runbook ⑩ 구현체 없음). `jakarta.validation-api`만 남으면 컴파일도 앱 시작도 되고, `@Valid`가 붙은 `POST /join {"email":""}`이 **200으로 저장**됐다. 경고 로그는 없었다.

**시끄러운 쪽(500 · 이상한 400)**

| 증상 | 먼저 볼 것 | 절 |
| --- | --- | --- |
| 처음 검사할 때마다 500, `HV000074` | 제약의 `message` · `groups` · `payload` | 2-1 |
| 500, `HV000030 No validator could be found` | 검사기의 T와 필드 타입 | 2-3 |
| 500, `HV000151 … must not redefine` | 구현 메서드에만 단 매개변수 제약 → 인터페이스로 | 10-1 |
| 400인데 `errors`가 비었다 | 클래스 레벨 제약의 위반이 전역 오류인가 · 본문이 `List`라 `HandlerMethodValidationException`인가 | 4, 9-2 |
| 같은 문구가 두 번 | `disableDefaultConstraintViolation()`을 뺐나, `""`을 두 제약이 같이 잡나 | 4, 3 |
| 응답에 `{키}`가 그대로 · 덮어쓴 문구가 안 나온다 | 키 오타 · 번들 위치 · `javax.` 키 | 6-1 |
| 테스트에서만 `HV000028`(NPE) · `HV000064` | 검사기의 주입. 그 Validator를 누가 만들었나 · 저장소 빈이 컨텍스트에 있나 | 7 |
| 저장에서 `ConstraintViolationException` · 커밋에서 `TransactionSystemException` | JPA 저장 직전 검증. 원인 사슬 | 11-2 |

조용한 쪽은 **위반을 단언하는 테스트** 말고는 찾을 길이 없다. 제약을 만들면 틀린 값 하나로 위반 1건을 확인하는 테스트를 같이 둔다.

### 12-2. 할 수 있다

고친 뒤에는 되돌린다. 확인할 출력을 항목마다 적었다(직접 해 본 결과는 runbook 맨 끝).

- [ ] **노트를 닫고** `Phone.java` · `PhoneValidator.java`를 지운 뒤 빈 파일에 다시 쓴다. 힌트: 필수 요소 셋, `@Target`에 `TYPE_USE`(9-1의 원소 제약 `List<@Phone String>`이 쓴다), 속성 `allowHyphen`, 정규식은 `010-1234-5678`은 맞고 `02-123-4567`은 틀리면 된다. 확인: `define`의 (1)이 0건 · 1건, `nested`에 `phones[1].<list element>`, `share`가 3개 · 6개.
- [ ] `Pw.java`의 `MatchA`를 고친다. 확인: `classlevel`의 `/join-a` 응답 `errors`에 `passwordConfirm`, 그리고 `getGlobalErrors 0개`.
- [ ] `Groups.java`의 `OnCreate`를 고친다. 확인: `groups`의 `POST /posts`가 400, `errors`에 `title`.
- [ ] `ValidationMessages.properties`의 `Size` 키 한 줄을 고친다. 확인: `compose`의 `each`가 `길이는 2 ~ 10자다`.
- [ ] `Nested.java`에 한 단어를 더한다. 확인: `nested`의 위반이 6건(`items[1].name` · `items[1].qty`가 더해짐). 그리고 12-1 단계 표를 안 보고 순서대로 말한다.

### 12-3. PR에서 물어볼 것

| 코드 | 물어볼 것 |
| --- | --- |
| 새 제약 `@interface` | `@Retention(RUNTIME)`이 있나? 필수 요소 셋이 있나? 틀린 값으로 위반 1건을 확인하는 테스트가 있나?(2절) |
| 검사기의 `isValid` | `null`이면 `true`인가? `""`은 누가 잡나?(3절) |
| 검사기의 인스턴스 필드 | 요청 값을 담지 않나?(8절) |
| 클래스 레벨 제약 | 위반을 필드에 다나(`disable…` + `addPropertyNode`)? advice가 전역 오류를 버리지 않나?(4절) |
| `@Validated(그룹)` | 그룹이 `Default`를 상속하나? 그룹 없는 제약이 빠지지 않나?(5-1) |
| `buildConstraintViolationWithTemplate("…" + 값)` · `enableExpressionLanguage()` | 입력을 템플릿에 이어 붙이지 않나? EL을 켜지 않았나?(6-2) |
| 덮어쓴 메시지 키 · `${validatedValue}` | `jakarta.validation.constraints.*`인가? 민감한 값을 되돌리지 않나?(6-1) |
| 검사기 안의 `@Autowired` · DB 조회 | 엔티티에도 붙었나? 수정 DTO에도 붙었나? 유일 제약이 DB에 있나?(7절, 11-2) |
| 요청 DTO 안의 DTO · `List<DTO>` | `@Valid`가 있나? 상한 `@Size(max)` · `@NotEmpty`가 있나? 본문이 `List` 그 자체인가?(9절) |
| 서비스의 `@Validated` · 매개변수 제약 | 제약이 인터페이스에 있나? 자기 호출이 아닌가?(10-1) |

---

## 13. 핵심 정리 · 지금은 건너뛰어도 되는 것

<details>
<summary>핵심 정리 (복습용, 1-2 답 맞춰 보기)</summary>

1. **다** 컴파일 · 앱 시작은 되고, 그 DTO를 처음 검사할 때 `ConstraintDefinitionException`(HV000074). HTTP로는 500(`groups()`를 뺀 것으로 잼, `message()`도 같은 예외라 같다고 본다).
2. **0건.** 오류도 경고도 없다.
3. `null` 0건, `""` 1건(내 검사기가 `""`을 틀렸다고 봤다). `@NotBlank @Phone`에 `""`이면 2건.
4. **`[]`.** 위반이 전역 오류가 되고, advice는 필드 오류만 옮긴다.
5. **200, 빈 제목 저장.** 그룹 없는 `@NotBlank`가 빠진다. `extends Default`로 고친다.
6. **안 먹는다.** `jakarta.` 키를 쓴다. 없는 키는 `{키}` 그대로.
7. NPE(HV000028로 싸임). Spring의 Validator에서만 주입된다. 생성자 주입이면 HV000064.
8. 안 본다(0건). `List<@Phone String>`은 `@Valid` 없이도 돈다.

</details>

**지금은 건너뛰어도 되는 것**

| 지금은 건너뛰어도 되는 것 | 언제 볼까 |
| --- | --- |
| `@Valid`와 `@Validated` 전체 비교 · 실패 예외 표 | 어느 것을 쓸지 정할 때. [error-response 3절](../error-response/concept.md#3-valid-실패--본문--경로-변수--validated)이 실측. `@ModelAttribute`는 `MethodArgumentNotValidException`(`BindException`의 하위, 11-3) |
| JPA 엔티티에 제약을 붙일 때 | JPA로 저장하는 코드를 맡을 때. MyBatis만 쓰면 저장 직전 검증은 없다. 예외가 저장 줄 · 커밋 어디서 나오는지는 11-2 · runbook ⑩ |
| Kotlin DTO의 제약 | Kotlin으로 DTO를 쓸 때. `@field:NotBlank`처럼 붙일 자리를 적는다([Kotlin 문서](https://kotlinlang.org/docs/annotations.html#annotation-use-site-targets), 재지 않았다) |
| 컨트롤러의 `BindingResult` 매개변수 | 서버가 HTML 폼을 그릴 때. 예외 없이 메서드에 들어온다([Spring Framework 6.2.19 레퍼런스 원본 `@ModelAttribute`](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/web/webmvc/mvc-controller/ann-methods/modelattrib-method-args.adoc), 재지 않았다) |
| `payload` · `@OverridesAttribute` · `@GroupSequence` | 위반에 심각도를 달 때 · 합성 제약 속성을 바꿀 때 · 비싼 검사를 뒤로 미룰 때 |
| EL 의존성(`tomcat-embed-el` · `expressly`) | 스타터 없이 HV를 직접 넣을 때. Boot는 validation 스타터가 넣는다(runbook ⑥-2 의존성 그래프) |
| Java 8의 `.properties` 한글 | Java 8 프로젝트를 맡을 때(ISO-8859-1로 읽어 깨진다. Java 9부터 UTF-8, [JEP 226](https://openjdk.org/jeps/226)) |
| Spring `messages.properties`와 `ValidationMessages` | 검증 문구를 한 파일로 관리할 때. Boot는 `MessageSource`에서도 찾는다(바이트코드 확인, [Spring Boot 3.5 Validation 문서](https://docs.spring.io/spring-boot/3.5/reference/io/validation.html)) |

**이 노트가 확인하지 못한 것**

- **동시 요청**: DB 조회 검사기를 둘이 같이 통과하는 장면(7절), 검사기 필드의 상태가 섞이는 장면(8절).
- **다른 버전**: Hibernate Validator 8.0.3 · Spring 6.2.19 하나. 옛 Boot 2.4 이하(HV 6.2 미만. Boot 2.5.0부터 HV 6.2.0. [HV 6.2.0 변경 기록](https://github.com/hibernate/hibernate-validator/blob/6.2.0.Final/changelog.txt)의 HV-1816이 이 기본을 껐다)에서 검사기가 만든 위반의 EL이 기본으로 계산되는지는 확인하지 못했다.
- `-parameters` 없이 컴파일한 경로(`arg0`), Spring `messages.properties`와 섞인 메시지, Hibernate가 Spring의 Validator를 쓰게 하는 설정, MySQL 등 다른 DB에서의 JPA 검증, `@WebMvcTest` · `@MockitoBean`.

**더 보기**

- [runbook.md](runbook.md) — 명령 · 원본 출력 · 의존성 그래프 · 확인한 것과 추론
- 관련: [기초 12 어노테이션](../basics/12-annotations.md) · [내 어노테이션이 안 먹을 때 4절](../annotation-aop/concept.md#4-살아-있나--retention을-깜빡하면) — `@Retention`이 빠졌을 때 AOP 쪽 증상

**이전 / 다음**

- 이전: [예외가 HTTP 응답이 될 때](../error-response/concept.md) — 이 노트의 400이 그 노트의 advice를 지나간다
- 다음: [내 어노테이션이 안 먹을 때](../annotation-aop/concept.md) — 색인에서 바로 다음 실무 노트. 어노테이션을 읽는 쪽이 애스펙트일 때(2-2 `@Retention` · 10-1 자기 호출과 같은 뿌리)
