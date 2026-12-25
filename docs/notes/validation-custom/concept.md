# 검증 규칙을 직접 만들 때 — `@Constraint` · null · 클래스 레벨 · 그룹 · 메시지 · 빈 주입 · 공유 인스턴스

> **실무 노트** — [예외가 HTTP 응답이 될 때 3절](../error-response/concept.md#3-valid-실패--본문--경로-변수--validated)이 `@NotBlank` · `@Email` 같은 **이미 있는** 제약으로 400을 만들었다. 이 노트는 제약을 **직접** 만든다. 휴대폰 번호 `@Phone`, 비밀번호 확인 `@PasswordMatch`, 이메일 중복 `@UniqueEmail`을 만들고, 컴파일은 되는데 조용히 빠지거나 500이 되는 곳을 하나씩 잰다.

`@Phone`을 만들어 붙였는데 틀린 번호가 그냥 들어온다. 또는 400이 와야 할 요청에 500이 나간다. 검증이 실패하는 길은 둘이다. **조용히 통과**(위반 0건)하거나, **검증 자체가 예외**로 터진다. 어느 쪽인지는 붙인 코드만 봐서는 안 보인다.

- `@Phone`만 붙인 필드에 `null`을 보내면 걸릴까?
- 클래스에 붙인 `@PasswordMatch`가 실패했다. 400 응답의 `errors` 목록에 무엇이 들어 있을까?
- `@Validated(OnCreate.class)`로 바꿨더니 `@NotBlank`가 안 걸린다. 왜?
- 검사기에 `@Autowired`한 리포지토리가 단위 테스트에서만 `null`이다. 왜?
- 검사기 객체는 요청마다 새로 만들어질까?

가져갈 것은 셋이다. 검증이 안 먹을 때 보는 **순서**([11-1 표](#11-1-검증이-안-먹을-때--이상하게-먹을-때)), 내 제약의 **관례**(null은 통과 · 위반은 필드에 · 상태 없는 검사기), 그리고 **누가 검사기를 만드느냐**(Spring · 직접 · JPA)에 따라 결과가 달라진다는 것이다.

절차 · 원본 출력은 [runbook.md](runbook.md), 코드는 [`src/valid`](../../../src/valid/java/com/example/demo/notes/valid/README.md), 용어는 [용어집 Spring](../basics/glossary.md#spring).

> **먼저 읽으면 좋은 것**
>
> - [예외가 HTTP 응답이 될 때 3절](../error-response/concept.md#3-valid-실패--본문--경로-변수--validated) · [4-1](../error-response/concept.md#4-1-responseentityexceptionhandler를-상속하고-업무--시스템-예외를-나눈다) **(가장 중요)** — `@Valid` 실패가 400이 되는 길과 `errors`를 만드는 advice. 이 노트는 그 흐름을 다시 설명하지 않는다
> - [기초 12 3절 보존 정책](../basics/12-annotations.md#3-보존-정책--어디까지-살아남나) — 2-2절이 기댄다
> - [Spring 기초 7절 싱글톤에 상태를 두면 안 되는 이유](../spring-fundamentals/concept.md#싱글톤에-상태를-두면-안-되는-이유) — 8절이 기댄다

환경: macOS 15.8.3(i5-8259U) · JDK 21.0.10 · Spring Boot 3.5.15 · Spring 6.2.19 · Hibernate Validator 8.0.3.Final(Jakarta Validation API 3.0.2) · EL은 tomcat-embed-el 10.1.55 · Hibernate ORM 6.6.53(10-3만) · Tomcat 10.1.55. 2026-12-25, 시나리오마다 3번 돌려 출력이 바이트 단위로 같았다. **로캘은 `Locale.ENGLISH`로 고정했다.** 내장 제약의 기본 메시지가 JVM 로캘(웹이면 요청의 `Accept-Language`)을 따르기 때문이다.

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
10. [그 밖에 잰 것 — javax · 경로 이름 · JPA · `@ModelAttribute`](#10-그-밖에-잰-것--javax--경로-이름--jpa--modelattribute)
11. [검증이 안 먹을 때 · 할 수 있다 · PR에서 물어볼 것](#11-검증이-안-먹을-때--할-수-있다--pr에서-물어볼-것)
12. [핵심 정리 · 지금은 건너뛰어도 되는 것](#12-핵심-정리--지금은-건너뛰어도-되는-것)

---

## 1. 제약 하나 만들기 — `@Phone`과 검사기

### 1-1. 어노테이션 하나, 검사기 하나

**제약**(constraint)은 "이 값은 이래야 한다"는 규칙을 단 어노테이션이다. `@NotBlank`도 제약이다. 표준 제약으로 못 쓰는 규칙(휴대폰 번호 모양, 두 필드가 같은가, 이미 있는 이메일인가)은 직접 만든다. 그러면 `if`문이 컨트롤러 · 서비스에서 빠져 DTO 선언으로 모인다.

만드는 것은 둘이다.

```java
@Constraint(validatedBy = PhoneValidator.class)   // 이 검사기로 검사하라
@Target({FIELD, PARAMETER, TYPE_USE})
@Retention(RUNTIME)
public @interface Phone {
    String message() default "{validation.phone}";       // 필수 요소 ①
    Class<?>[] groups() default {};                       // 필수 요소 ②
    Class<? extends Payload>[] payload() default {};      // 필수 요소 ③
    boolean allowHyphen() default true;                   // 내가 더한 속성
}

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

- `ConstraintValidator<A, T>`의 **A**는 읽을 어노테이션, **T**는 검사할 값의 타입이다. T가 필드 타입과 안 맞으면 2-3절이 된다.
- `initialize`는 붙은 어노테이션의 속성(`allowHyphen`)을 읽는 곳이다. `isValid`는 값 하나를 받아 맞으면 `true`다.
- 필수 요소 셋의 뜻: `message`는 위반 문구(6절), `groups`는 검증 그룹(5절), `payload`는 위반에 붙이는 꼬리표다(드물다, 12절 표).
- 검사기 클래스에 `@Component`는 없다. `validatedBy`가 등록이다.

**Hibernate Validator**(HV)가 Bean Validation의 구현체다. Spring 없이 직접 불러 본다.

```java
Validator v = Validation.buildDefaultValidatorFactory().getValidator();
// record JoinReq(@Phone String phone)
v.validate(new JoinReq("02-123-4567"));
```

명령을 치는 곳 · `JAVA_HOME`은 [runbook 준비](runbook.md#준비).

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
```

"전화번호 형식이 아니다"는 `src/valid/resources/ValidationMessages.properties`의 `validation.phone` 값이다(6절).

### 1-2. 어디서 깨질까

읽기 전에 답을 적는다. 답은 각 절과 [12절](#12-핵심-정리--지금은-건너뛰어도-되는-것)에 있다.

1. `message()`를 빠뜨린 제약. ① 컴파일 에러 ② 앱 시작 실패 ③ 그 DTO를 처음 검사할 때 예외 (2-1)
2. `@Retention`을 빠뜨린 제약에 틀린 값 `"abc"`. 위반 몇 건? (2-2)
3. `@Phone`을 `Long` 필드에 붙였다. HTTP 응답은 400일까 500일까? (2-3)
4. `@Phone`만 붙인 필드에 `null` · `""`. 각각 위반 몇 건? (3절)
5. `@NotBlank @Phone`에 `""`. 몇 건? (3절)
6. 클래스에 붙인 `@PasswordMatch`가 `return false`만 한다. [error-response 4-1](../error-response/concept.md#4-1-responseentityexceptionhandler를-상속하고-업무--시스템-예외를-나눈다)의 advice가 만든 `errors`에는 무엇이 있을까? (4절)
7. 위반을 필드로 옮기면서 기본 위반을 끄지 않았다. 몇 건? (4절)
8. `OnCreate`가 `Default`를 상속하지 않는다. `@Validated(OnCreate.class)`에 `title: ""`. 상태 코드는? (5-1)
9. `@ReportAsSingleViolation`을 단 합성 제약에 `""`. 몇 건? (5-2)
10. `ValidationMessages.properties`에 `javax.validation.constraints.Size.message`를 적었다. 먹을까? (6-1)
11. 입력 `"admin{validation.phone}"`을 메시지 템플릿에 이어 붙이면? (6-2)
12. 검사기의 `@Autowired` 필드. `buildDefaultValidatorFactory()`로 만든 Validator에서는? (7절)
13. 같은 속성의 `@Phone` 셋 + 속성이 다른 `@Phone` 둘을 1,000번 검사했다. 검사기 객체는 몇 개? (8절)
14. `List<Item>`에 `@Valid`가 없다. 안쪽 `Item`의 위반은? (9절)
15. 엔티티 필드에 `@UniqueEmail`(빈을 주입받는 검사기)을 붙이고 저장한다. (10-3)

---

## 2. 컴파일은 되는데 — 필수 요소 · `@Retention` · 타입

### 2-1. 필수 요소를 빠뜨리면

`message` · `groups` · `payload` 중 하나씩만 뺀 `@Phone` 셋을 만들었다(`Broken.java`). 셋 다 **컴파일은 된다.** 맞는 값 `"010-1234-5678"`로 검사하고, 같은 DTO를 받는 컨트롤러를 띄워 요청도 보냈다.

**예측**: 1-2 질문 1. 앱 시작은? 맞는 값이면 괜찮을까?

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
ERROR [[dispatcherServlet]] Servlet.service() … threw exception [Request
  processing failed: jakarta.validation.ConstraintDefinitionException:
  HV000074: …Broken$PhoneNoGroups contains Constraint annotation, but does
  not contain a groups parameter.] with root cause
  → 500
```

`groups` · `payload`도 같은 HV000074에 낱말만 다르다. 두 번째 요청도 똑같이 500이었다.

</details>

- **앱은 뜨고, 그 DTO를 처음 검사할 때 터진다.** Validator를 만들 때도, 앱을 띄울 때도 아니다. 값이 맞아도 터진다. HV가 그 클래스의 제약 정의를 처음 검사할 때 읽는 것으로 보인다(출력으로 본 시점).
- **HTTP로는 500 + ERROR다.** 400(`MethodArgumentNotValidException`)이 아니다. 검증 실패가 아니라 검증기의 **설정 오류**라서다. 매번 다시 터졌다.

### 2-2. `@Retention`을 빠뜨리면

`@Retention`을 안 쓰면 `CLASS`이고, 실행 중 리플렉션에 안 보인다([기초 12 3절](../basics/12-annotations.md#3-보존-정책--어디까지-살아남나)). Spring AOP에서의 증상은 [내 어노테이션이 안 먹을 때 4절](../annotation-aop/concept.md#4-살아-있나--retention을-깜빡하면)에 있다. 검증에서는 이렇다.

```text
## (3) @Retention 을 뺀 제약 (@PhoneNoRet) — 틀린 값 "abc"
  FormNoRet("abc")
    → 위반 0건
  phone 필드의 getAnnotations() → []
```

**오류도 경고도 없이 0건이다.** HV는 리플렉션으로 제약을 찾는데, 보이지 않으니 "제약 없는 필드"다. 2-1과 달리 아무 신호가 없다.

### 2-3. 타입이 안 맞을 때 — `@Phone Long`

`PhoneValidator`의 T는 `String`이다. 번호를 숫자로 받겠다고 `@Phone Long phone`을 썼다.

**예측**: 1-2 질문 3. 값이 `null`이면?

```bash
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

**500이다. 값이 `null`이어도 터진다.** HV는 값을 보기 전에 "이 필드 타입에 맞는 검사기"부터 고른다. 맞는 것이 없으면 설정 오류다. 한 제약을 여러 타입에 쓰려면 `validatedBy`에 타입별 검사기를 나열한다(`String`용 · `Long`용, 재지 않았다).

---

## 3. null은 통과시킨다 — `@NotBlank`와 나눠 맡기

`PhoneValidator`는 `null`이면 `true`다. 일부러다.

**예측**: 1-2 질문 4 · 5. 내장 제약 `@Size(min=2)` · `@Pattern` · `@Email`은 `null`과 `""`을 어떻게 볼까?

```bash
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
      경로 "phone" · @Phone · 전화번호 형식이 아니다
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

- **내장 제약도 모두 `null`은 통과다.** 이 관례를 따르면 `@Phone` 하나를 선택 입력(`@Phone`만)과 필수 입력(`@NotBlank @Phone`)에 같이 쓴다. `null`에서 `false`를 돌려주면 선택 입력 필드에 못 쓰고, `@NotNull`과 위반이 두 건 겹친다.
- **`""`은 제약마다 다르다.** `@Email`은 통과, `@Size(min=2)` · `@Pattern` · 내 `@Phone`은 위반이었다. 그래서 `@NotBlank @Phone`에 `""`을 보내면 같은 필드에 두 건이 나온다. 한 건만 원하면 검사기에서 빈 문자열도 `true`로 넘긴다(`@NotBlank`가 잡는다).

---

## 4. 필드 둘을 같이 보는 규칙 — 클래스 레벨 제약

"비밀번호 확인이 같은가"는 필드 하나만 봐서는 모른다. 제약을 **클래스**에 붙이고, 검사기의 T를 DTO로 한다. 같은 검사를 세 가지로 구현했다(`Pw.java`).

```java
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

**예측**: 1-2 질문 6 · 7. `password="secret1"` · `passwordConfirm="secret2"`를 보낸다. 각 구현에서 위반 몇 건, 경로는? advice의 `errors`는?

```bash
./gradlew -q validLab -Pscenario=classlevel
```

<details>
<summary>답 펼치기 (요약 표, 원본은 runbook ④)</summary>

| 구현 | 위반 · 경로                             | `getFieldErrors` | `getGlobalErrors` | 응답의 `errors`                    |
| ---- | --------------------------------------- | ---------------- | ----------------- | ---------------------------------- |
| A    | 1건 · `""`(빈 경로)                     | 0개              | 1개 `joinA`       | **`[]`**                           |
| B    | 1건 · `passwordConfirm`                 | 1개              | 0개               | `[{"field":"passwordConfirm",…}]`  |
| C    | **2건** · `""` + `passwordConfirm`      | 1개              | 1개 `joinC`       | `[{"field":"passwordConfirm",…}]`  |

세 요청 모두 400 `MethodArgumentNotValidException`이었다.

</details>

- **A는 400인데 `errors`가 빈 목록이다.** 경로가 빈 위반은 Spring에서 필드 오류가 아니라 **전역 오류**(`ObjectError`, 객체 전체에 대한 오류)가 된다. error-response 4-1의 advice는 `getFieldErrors()`만 옮긴다. 클라이언트는 "400인데 무엇이 틀렸는지 없음"을 받는다.
- **B가 기본 모양이다.** 위반이 그 입력칸에 붙는다.
- **C는 응답만 보면 B와 같다.** 그런데 전역 오류가 하나 더 숨어 있다. advice가 `getGlobalErrors()`도 옮기게 고치는 날 같은 문구가 두 번 나온다.

advice 쪽에서 막으려면 `getGlobalErrors()`도 `errors`에 넣는다(`field`는 `null` 또는 객체 이름). 검사기와 advice 중 어느 쪽을 고쳐도 되지만, **둘 다 안 고치면 A가 된다.**

---

## 5. 등록과 수정에서 다르게 — 검증 그룹 · 합성 제약

### 5-1. 그룹이 `Default`를 상속하지 않으면

등록에서는 `id`가 없어야 하고 수정에서는 있어야 한다. 같은 DTO에 **검증 그룹**(group, 제약을 골라 켜는 이름표)을 단다. 그룹을 쓰려면 컨트롤러에서 `@Valid` 대신 Spring의 `@Validated(그룹)`을 쓴다. `@Valid`는 그룹을 못 받는다.

```java
public interface OnCreate {}                 // Default 를 상속하지 않는다
public interface OnCreateD extends Default {}

public record PostReq(
    @Null(groups = OnCreate.class) @NotNull(groups = OnUpdate.class) Long id,
    @NotBlank @Size(max = 100) String title) {}       // groups 생략 = Default

@PostMapping("/posts")
String create(@RequestBody @Validated(OnCreate.class) PostReq p) { … }
```

**예측**: 1-2 질문 8. `{"id":null,"title":""}`을 `/posts`에 보내면? `OnCreateD`로 받는 `/posts-d`는?

```bash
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
  validate(p, OnCreate.class, Default.class)
    → 위반 1건
  …
POST /posts  본문 {"id":null,"title":""}
  → 200
  본문: 저장: id=null title=''

POST /posts-d  본문 {"id":null,"title":""}
  → 400
  본문: {…,"errors":[{"field":"title","message":"must not be blank"}]}
```

</details>

**200이다. 빈 제목이 저장됐다.** 그룹을 주면 **그 그룹에 속한 제약만** 돈다. `groups`를 안 쓴 `@NotBlank`는 `Default` 그룹이라 빠진다. 오류도 경고도 없다. 고치는 법은 둘이다. 그룹이 `Default`를 상속하게 하거나(`OnCreateD`), `@Validated({OnCreate.class, Default.class})`로 둘 다 적는다. 팀에서 하나로 정한다.

### 5-2. 합성 제약 — `@ReportAsSingleViolation`

닉네임 규칙(비지 않음 · 2 ~ 10자 · 한글 · 영문 · 숫자)을 매번 셋 붙이지 않고 하나로 묶었다.

```java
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

**예측**: 1-2 질문 9. `""`이면 `@Nickname`과 `Each`는 각각 몇 건?

```bash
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

로캘을 `KOREAN`으로 만든 Validator에서는 `each`의 `"가"`가 `크기가 2에서 10 사이여야 합니다`였다.

</details>

`""`은 `Each`에서 3건, `@Nickname`에서 1건이다. 묶은 메시지 한 줄이 화면에 붙이기 좋다. 대신 **무엇이 깨졌는지는 사라진다.** 메시지에 규칙을 다 적는다.

---

## 6. 메시지 — `{키}`와 `${식}`

### 6-1. 키와 덮어쓰기

`message`의 `{키}`는 클래스패스 루트의 `ValidationMessages.properties`에서 찾고, 없으면 HV 안의 기본 번들에서 찾는다(이 레포 `src/valid/resources`).

```properties
validation.phone=전화번호 형식이 아니다
jakarta.validation.constraints.Email.message=이메일 모양이 아니다
jakarta.validation.constraints.Max.message=최대 {value}개다. 받은 값: ${validatedValue}
javax.validation.constraints.Size.message=길이는 {min} ~ {max}자다
```

내장 제약의 문구는 그 제약의 기본 키로 덮어쓴다. 마지막 줄은 Boot 2 시절 글에서 옮겨 온 `javax` 키다.

**예측**: 1-2 질문 10. 그리고 번들에 없는 `{nope.key}`를 `message`로 쓰면 무엇이 찍힐까?

```bash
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

- **`javax` 키는 안 먹는다.** Boot 3의 제약은 `jakarta.validation.constraints.*`다. 기본 문구가 그대로 나오고 경고도 없다(5-2의 `each`도 같은 이유로 영어였다).
- **없는 키는 `{nope.key}`가 글자 그대로 나간다.** 예외가 아니다. 응답에 중괄호가 보이면 키 오타다.
- `{value}`는 어노테이션 속성, `${validatedValue}`는 검사한 값이다. `${…}`는 **EL**(Expression Language, 문자열 안의 작은 식 언어)로 계산한다. 이 레포의 EL 구현은 web 스타터가 가져온 `tomcat-embed-el`이다(runbook ⑥).

Boot는 검증 메시지를 Spring의 `MessageSource`(`messages.properties`)에서도 찾는다(바이트코드 확인, `MessageInterpolatorFactory`). 둘이 섞일 때의 순서는 재지 않았다.

### 6-2. 사용자 입력을 메시지에 넣을 때

"쓸 수 없는 이름: 입력값"을 만들고 싶다. 세 가지로 넣었다.

```java
// concat: 입력을 템플릿에 이어 붙인다
ctx.buildConstraintViolationWithTemplate("쓸 수 없는 이름: " + v)
// param: 메시지 매개변수로
hctx.addMessageParameter("input", v)
    .buildConstraintViolationWithTemplate("쓸 수 없는 이름: {input}")
// var: EL 변수로
hctx.addExpressionVariable("input", v)
    .buildConstraintViolationWithTemplate("쓸 수 없는 이름: ${input}")
```

(`hctx`는 `ctx.unwrap(HibernateConstraintValidatorContext.class)`, HV의 확장이다.) 기본 설정과, 검사기가 만든 위반에서 EL을 다 허용하는 설정(`hibernate.validator.custom_violation_expression_language_feature_level=bean-methods`)에서 돌렸다.

**예측**: 1-2 질문 11. 그리고 입력 `admin${1+1}`은?

<details>
<summary>답 펼치기 (출력의 (2) · (3)을 표로)</summary>

| 입력                      | 설정           | concat                     | param                     | var                       |
| ------------------------- | -------------- | -------------------------- | ------------------------- | ------------------------- |
| `admin{validation.phone}` | 기본           | `admin전화번호 형식이 아니다` | `admin{validation.phone}` | `${input}` + WARN         |
| `admin${1+1}`             | 기본           | `admin${1+1}`              | `admin${1+1}`             | `${input}` + WARN         |
| `admin${1+1}`             | `bean-methods` | **`admin2`**               | **`admin2`**              | `admin${1+1}`             |
| `admin${'x'.toUpperCase()}` | `bean-methods` | **`adminX`**             | **`adminX`**              | `admin${'x'.toUpperCase()}` |

WARN은 `HV000257: Expression variables have been defined … while Expression Language is not enabled.`였다.

</details>

- **기본 설정에서 이어 붙이면 `{키}`가 해석된다.** 사용자가 메시지 키를 넣어 다른 문구를 끌어올 수 있다. `${…}`는 그대로 남았다. HV 8은 검사기가 만든 위반의 EL을 기본으로 끈다.
- **EL을 켜면 이어 붙인 입력이 식으로 실행된다.** `toUpperCase()` 같은 메서드 호출이 됐다. 메서드를 부를 수 있으면 서버에서 코드를 돌리는 길이 된다([기초 11 2절 입력이 코드가 될 때](../basics/11-security.md#2-입력이-코드가-될-때--sql-주입과-로그-주입)와 같은 모양).
- **`addMessageParameter`도 EL을 켜면 실행됐다.** 매개변수를 끼운 **다음** EL을 계산하는 것으로 보인다(출력으로 본 순서, 소스는 따라가지 않았다). 어느 설정에서나 글자 그대로 남은 것은 없다. 기본 설정에서는 `param`, EL을 켠 설정에서는 `var`만 안전했다.

규칙: **입력을 템플릿 문자열에 이어 붙이지 않는다.** 기본 설정을 바꾸지 않고 `addMessageParameter`로 넘긴다. EL 설정을 바꾸는 PR이면 입력이 들어가는 메시지를 다 찾는다.

---

## 7. 검사기 안에서 빈을 쓰면

"이미 가입한 이메일인가"는 저장소에 물어야 한다. 검사기에 `@Autowired`를 단다(`Inject.java`, 저장소는 `kim@example.com` 하나를 가진 흉내다).

```java
public class UniqueEmailValidator
        implements ConstraintValidator<UniqueEmail, String> {
    @Autowired private MemberRepo repo;  // 검사기 클래스에 @Component 는 없다
    public boolean isValid(String email, ConstraintValidatorContext ctx) {
        return email == null || !repo.exists(email);
    }
}
```

같은 DTO를 (1) Boot 컨텍스트의 `jakarta.validation.Validator` 빈으로, (2) `Validation.buildDefaultValidatorFactory()`로 직접 만든 Validator로 검사했다. (2)는 Spring 없는 단위 테스트에서 흔히 쓰는 모양이다.

**예측**: 1-2 질문 12.

```bash
./gradlew -q validLab -Pscenario=inject
```

<details>
<summary>답 펼치기</summary>

```text
## (1) Spring 이 만든 Validator — Boot 컨텍스트의 jakarta.validation.Validator 빈
  Validator 빈의 클래스: LocalValidatorFactoryBean
  JoinForm("kim@example.com")
    → 위반 1건
      경로 "email" · @UniqueEmail · 이미 가입한 이메일이다
  …
  UniqueEmailValidator 빈 개수: 0 · 검사 세 번에 쓰인 인스턴스: 1개

## (2) Validation.buildDefaultValidatorFactory() 로 직접 만든 Validator — …
  JoinForm("lee@example.com")
    → 예외 ValidationException: HV000028: Unexpected exception during isValid call.
      원인 NullPointerException: Cannot invoke "Inject$MemberRepo.exists(String)"
        because "this.repo" is null
```

</details>

- **Spring이 만든 Validator에서는 주입된다.** `LocalValidatorFactoryBean`은 검사기를 만들 때 Spring의 빈 공장으로 만들어 `@Autowired`를 채운다. 검사기 자체는 빈으로 등록되지 않는다(빈 개수 0).
- **직접 만든 Validator는 `new`만 한다.** 필드가 `null`이고, NPE는 HV000028로 싸여 나온다. 검사기를 단위 테스트하려면 Spring 컨텍스트의 Validator를 쓰거나, 검사기를 `new`로 만들고 저장소를 직접 넣는다(생성자 주입으로 바꾸면 쉽다. 생성자 주입이 Spring Validator에서 되는지는 재지 않았다).
- 10-3절: JPA가 저장 직전에 하는 검증도 (2)와 같았다.

**DB를 보는 검사기는 최종 보장이 아니다.** 검사와 저장 사이에 다른 요청이 같은 이메일을 넣을 수 있다. 막는 것은 DB의 유일 제약이고, 깨지면 중복 키 예외가 난다([기초 08 7절](../basics/08-exceptions.md#7-예외-번역--sqlexception이-dataaccessexception이-되기까지)). 동시 요청으로 둘 다 통과하는 장면은 재지 않았다. 검사기는 "친절한 400 문구"를 위한 것이고, 요청마다 쿼리가 하나 는다.

---

## 8. 검사기는 하나를 같이 쓴다

`PhoneValidator`는 `isValid`를 부른 객체를 모아 센다(같은 객체는 하나로). `initialize` 호출 수도 센다.

```java
record ShareForm(@Phone String a, @Phone String b, @Phone String c,
                 @Phone(allowHyphen = false) String d,
                 @Phone(message = "다른 문구") String e) {}
```

**예측**: 1-2 질문 13. 한 번 검사하면 객체 몇 개? 스레드 8개로 1,000개를 더 검사하면? `ValidatorFactory`를 하나 더 만들면?

```bash
./gradlew -q validLab -Pscenario=share
```

<details>
<summary>답 펼치기</summary>

```text
  (1) 한 객체를 한 번 검사
    PhoneValidator 인스턴스 3개 · initialize 호출 3번
  (2) 같은 Validator 로 1,000개를 스레드 8개에서 더 검사
    PhoneValidator 인스턴스 3개 · initialize 호출 3번
  (3) 다른 DTO OtherForm(@Phone x) 를 검사
    PhoneValidator 인스턴스 3개 · initialize 호출 3번
  (4) ValidatorFactory 를 하나 더 만들어 ShareForm 을 검사
    PhoneValidator 인스턴스 6개 · initialize 호출 6번
```

</details>

- **속성값이 같으면 한 객체다.** `a` · `b` · `c`와 다른 DTO의 `x`가 한 객체를 썼다. `d`(속성이 다름) · `e`(`message`만 다름)는 따로였다. 묶는 단위는 "어노테이션의 속성값 전부"이고, 팩토리마다 따로다.
- **요청이 늘어도 늘지 않는다.** 1,001번째 검사도, 스레드 8개도 같은 셋을 썼다. 7절의 Spring Validator에서도 세 번 검사에 하나였다.

그래서 검사기는 **싱글톤 빈처럼** 다룬다. `initialize`에서 정한 필드는 읽기만 하고, `isValid` 안에서 인스턴스 필드에 요청 값을 담지 않는다. 여러 스레드가 같은 객체의 `isValid`를 동시에 부른다. 이유는 [Spring 기초 7절](../spring-fundamentals/concept.md#싱글톤에-상태를-두면-안-되는-이유)과 같다. 필드에 `SimpleDateFormat`처럼 스레드에 안전하지 않은 객체를 두지 않는다(`DateTimeFormatter`는 안전하다). 상태를 담았을 때 실제로 값이 섞이는 장면은 재지 않았다.

---

## 9. 안쪽 객체와 목록 — `@Valid`가 있어야 본다

```java
record OrderForm(
    Address home,                    // @Valid 없음
    @Valid Address office,
    List<Item> items,                // @Valid 없음
    @Valid List<Item> checkedItems,
    List<@Phone String> phones) {}   // 원소에 제약
```

주소는 둘 다 `city=""`, 품목 목록은 둘 다 `[펜 1개, 이름 "" 0개]`, 전화는 `["010-1234-5678", "abc"]`.

**예측**: 1-2 질문 14. 위반은 몇 건이고, JSON의 `field`는 어떻게 찍힐까?

```bash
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

- **`@Valid`가 없는 `home` · `items`는 안을 안 봤다.** 조용히 0건이다. 요청 DTO 안의 DTO · 목록에는 `@Valid`를 단다(`List<@Valid Item>`으로 원소에 달아도 된다).
- **`List<@Phone String>`은 `@Valid` 없이도 원소마다 돈다.** 원소 자리에 붙인 제약이라서다(`TYPE_USE`, [기초 12 4절](../basics/12-annotations.md#4-target--어디에-붙일-수-있나)). 그래서 `@Phone`의 `@Target`에 `TYPE_USE`를 넣었다.
- 경로는 HV에서 `phones[1].<list element>`, Spring 필드 오류에서 `phones[1]`이다. 프런트가 입력칸을 찾을 때 이 모양을 쓴다.

---

## 10. 그 밖에 잰 것 — javax · 경로 이름 · JPA · `@ModelAttribute`

각 시나리오의 원본은 runbook ⑩.

### 10-1. javax 어노테이션 + jakarta 검증기

Boot 2 시절 코드를 옮기다 `import javax.validation.constraints.NotBlank`가 남았다. 이 실험만을 위해 `javax.validation:validation-api:2.0.1.Final`을 받아 소스 세트 `valid`에만 넣었다(새로 받음).

```text
## javaxName · jakartaName 둘 다 ""
  JavaxForm("", "")
    → 위반 1건
      경로 "jakartaName" · @NotBlank · must not be blank
  javaxName 필드의 getAnnotations() → [@javax.validation.constraints.NotBlank]
```

어노테이션은 실행 중에 **보이는데** 검사는 안 됐다. HV 8은 `jakarta.validation` 패키지의 제약만 안다. 이름이 같아도 다른 타입이다. javax jar가 클래스패스에 없으면 그 `import`는 컴파일 에러라, Boot 3에서는 javax jar가 딸려 들어온 경우에만 이렇게 조용해진다.

### 10-2. 메서드 검증의 경로 — `join.req.phone`

`@Validated` 빈의 `join(@Valid JoinReq req)`에 틀린 번호를 넣었다. `ConstraintViolationException`의 경로는 Spring 메서드 검증에서도, HV를 직접 불러도 `join.req.phone`이었다. 매개변수 이름 `req`가 남은 것은 Boot Gradle 플러그인이 `-parameters`로 컴파일해서다(`isNamePresent=true`). 이름이 없으면 `arg0`이 된다(재지 않았다). 이 예외가 500이 되는 것과 처리법은 [error-response 3-3](../error-response/concept.md#3-3-validated를-붙이면)에 있다.

### 10-3. JPA 저장 직전에도 검사한다

엔티티 필드에 `@Phone`과 7절의 `@UniqueEmail`을 붙이고 Spring Data 리포지토리로 `save`했다(H2 메모리 DB).

```text
## (1) PhoneRepo.save(new PhoneEntity("abc"))  — 엔티티 필드에 @Phone
    → 예외 TransactionSystemException: Could not commit JPA transaction
      원인 RollbackException: Error while committing the transaction
      원인 ConstraintViolationException: Validation failed for classes
        [jpa.PhoneEntity] during persist time for groups
        [jakarta.validation.groups.Default, ]
    저장된 행: 0
…
## (3) EmailRepo.save(new EmailEntity("lee@example.com"))  — …@UniqueEmail …
    → 예외 TransactionSystemException: Could not commit JPA transaction
      …
      원인 NullPointerException: Cannot invoke "Inject$MemberRepo.exists(String)"
        because "this.repo" is null
```

- **Hibernate는 Validator가 클래스패스에 있으면 저장 때도 검사한다.** 설정 없이 켜져 있었다.
- **예외는 커밋에서 `TransactionSystemException`으로 싸여 나왔다.** `ConstraintViolationException`을 잡는 advice는 이것을 못 잡는다. 원인 사슬을 따라가야 한다.
- **빈을 주입받는 검사기는 여기서 NPE다.** 이 구성에서 Hibernate는 Spring의 Validator를 쓰지 않았다(7절 (2)와 같은 증상). 빈을 쓰는 제약은 엔티티가 아니라 요청 DTO에 둔다.

### 10-4. `@ModelAttribute`로 받으면

쿼리 파라미터를 `@Valid @ModelAttribute JoinReq`로 받아 `GET /model?phone=abc`를 보냈다. 400, `MethodArgumentNotValidException`이었다(`@RequestBody`와 같다). Spring 6.2에서는 `BindException`이 아니다. error-response 4-1의 advice가 그대로 받는다.

---

## 11. 검증이 안 먹을 때 · 할 수 있다 · PR에서 물어볼 것

### 11-1. 검증이 안 먹을 때 · 이상하게 먹을 때

| 증상                                          | 먼저 볼 것                                                                                 | 절         |
| --------------------------------------------- | ------------------------------------------------------------------------------------------ | ---------- |
| 틀린 값이 그냥 들어온다(위반 0건)              | 컨트롤러 매개변수에 `@Valid` · `@Validated`가 있나 → 제약의 `@Retention(RUNTIME)` → `import`가 `jakarta`인가 → 안쪽 객체에 `@Valid` → 그룹이 `Default`를 상속하나 → 값이 `null`인가(필수면 `@NotBlank`) | 2-2, 10-1, 9, 5-1, 3 |
| 처음 검사할 때마다 500, `HV000074`             | 제약의 `message` · `groups` · `payload`                                                     | 2-1        |
| 500, `HV000030 No validator could be found`    | 검사기의 T와 필드 타입                                                                     | 2-3        |
| 400인데 `errors`가 비었다                       | 클래스 레벨 제약이 위반을 필드에 달았나, advice가 `getGlobalErrors()`를 보나                | 4          |
| 같은 문구가 두 번                              | `disableDefaultConstraintViolation()`을 뺐나, `""`을 두 제약이 같이 잡나                    | 4, 3       |
| 응답에 `{키}`가 그대로 · 덮어쓴 문구가 안 나온다 | 키 오타 · 번들 위치 · `javax.` 키                                                          | 6-1        |
| 테스트에서만 NPE, `HV000028`                   | 검사기의 `@Autowired`. 그 Validator를 누가 만들었나                                         | 7          |
| `save`가 아니라 커밋에서 `TransactionSystemException` | JPA 저장 직전 검증. 원인 사슬의 `ConstraintViolationException`                      | 10-3       |

조용한 쪽(첫 줄)은 증상이 0건뿐이라 **위반을 단언하는 테스트** 말고는 찾을 길이 없다. 제약을 만들면 틀린 값 하나로 위반 1건을 확인하는 테스트를 같이 둔다.

### 11-2. 할 수 있다

명령과 출력은 [runbook.md](runbook.md)에 있다. 고친 뒤에는 되돌린다.

- [ ] **노트를 닫고**, `@Phone` 어노테이션(필수 요소 셋)과 `PhoneValidator`를 빈 파일에 쓴다. `Phone.java` · `PhoneValidator.java`를 지우고 다시 쓴 뒤 `define`의 (1)이 0건 · 1건이면 끝이다.
- [ ] `Pw.java`의 `MatchA`를 고쳐 `classlevel`의 `/join-a` 응답 `errors`에 `passwordConfirm`이 나오게 한다(직접 해 봤다).
- [ ] `Groups.java`의 `OnCreate`를 고쳐 `groups`의 `POST /posts`가 400이 되게 한다(직접 해 봤다).
- [ ] `ValidationMessages.properties`의 `Size` 키 한 줄을 고쳐 `compose`의 `each`가 `길이는 2 ~ 10자다`를 찍게 한다(직접 해 봤다).
- [ ] `Nested.java`에 한 단어를 더해 `nested`의 위반이 6건이 되게 한다(직접 해 봤다). 그리고 11-1 표의 첫 줄을 안 보고 순서대로 말한다.

### 11-3. PR에서 물어볼 것

| 코드                                                     | 물어볼 것                                                                                          |
| -------------------------------------------------------- | -------------------------------------------------------------------------------------------------- |
| 새 제약 `@interface`                                     | `@Retention(RUNTIME)`이 있나? 필수 요소 셋이 있나? 틀린 값으로 위반 1건을 확인하는 테스트가 있나?(2절) |
| 검사기의 `isValid`                                       | `null`이면 `true`인가? `""`은 누가 잡나?(3절)                                                       |
| 검사기의 인스턴스 필드                                   | `initialize`에서만 쓰나? 요청 값을 담지 않나?(8절)                                                  |
| 클래스 레벨 제약                                         | 위반을 필드에 다나(`disable…` + `addPropertyNode`)? advice가 전역 오류를 버리지 않나?(4절)          |
| `@Validated(그룹)`                                       | 그룹이 `Default`를 상속하나? 그룹 없는 제약이 빠지지 않나?(5-1)                                    |
| `buildConstraintViolationWithTemplate("…" + 값)`         | 입력을 템플릿에 이어 붙이지 않나? EL 설정을 바꾸지 않았나?(6-2)                                     |
| 덮어쓴 메시지 키                                         | `jakarta.validation.constraints.*`인가?(6-1)                                                       |
| 검사기 안의 `@Autowired` · DB 조회                       | 엔티티에도 붙었나? 유일 제약이 DB에 있나? 요청마다 쿼리가 괜찮나?(7절, 10-3)                       |
| 요청 DTO 안의 DTO · `List<DTO>`                          | `@Valid`가 있나?(9절)                                                                              |
| `@Phone Long` 같은 새 타입 조합                          | 그 타입의 검사기가 있나? 없으면 `null`이어도 500이다(2-3)                                         |

---

## 12. 핵심 정리 · 지금은 건너뛰어도 되는 것

<details>
<summary>핵심 정리 (복습용, 1-2 답 맞춰 보기)</summary>

1. **③** 컴파일 · 앱 시작은 되고, 그 DTO를 처음 검사할 때 `ConstraintDefinitionException`(HV000074). HTTP로는 500.
2. **0건.** 오류도 경고도 없다.
3. **500**(`UnexpectedTypeException`, HV000030). 값이 `null`이어도.
4. `null` 0건, `""` 1건(내 검사기가 `""`을 틀렸다고 봤다).
5. **2건**(`@NotBlank` + `@Phone`).
6. **`[]`.** 위반이 전역 오류가 되고, advice는 필드 오류만 옮긴다.
7. 2건(빈 경로 + 필드). 응답은 1건처럼 보인다.
8. **200, 빈 제목 저장.** 그룹 없는 `@NotBlank`가 빠진다. `extends Default`로 고친다.
9. `@Nickname` 1건, 묶음만 쓰면 3건.
10. **안 먹는다.** `jakarta.` 키를 쓴다. 없는 키는 `{키}` 그대로.
11. `admin전화번호 형식이 아니다` — 키가 해석된다. EL을 켜면 `${…}`도 실행된다.
12. NPE(HV000028로 싸임). Spring의 Validator에서만 주입된다.
13. **3개.** 속성값이 같은 셋이 하나, 나머지 둘이 하나씩. 요청이 늘어도 그대로.
14. 안 본다(0건). `List<@Phone String>`은 `@Valid` 없이도 돈다.
15. 커밋에서 `TransactionSystemException` ← NPE. Hibernate가 만든 검사기라 주입이 안 된다.

</details>

**지금은 건너뛰어도 되는 것**

| 지금은 건너뛰어도 되는 것                                    | 언제 볼까                                                                                                       |
| ------------------------------------------------------------ | --------------------------------------------------------------------------------------------------------------- |
| `@Valid`와 `@Validated` 전체 비교 · 실패 예외 표               | 컨트롤러 · 서비스에서 어느 것을 쓸지 정할 때. [error-response 3절 · 3-3](../error-response/concept.md#3-valid-실패--본문--경로-변수--validated)이 실측(본문 `MethodArgumentNotValidException`, 경로 변수 `HandlerMethodValidationException`, 클래스 `@Validated`면 `ConstraintViolationException` 500). `@ModelAttribute`도 6.2에서 `MethodArgumentNotValidException`(10-4) |
| 컨트롤러에 `BindingResult` 매개변수를 두는 폼 방식             | 서버가 화면(HTML 폼)을 그리고 오류를 입력칸 옆에 다시 보여 줄 때. 바로 뒤에 두면 예외 없이 메서드에 들어온다(재지 않았다) |
| 깨진 JSON(`HttpMessageNotReadableException`)                  | 검증 전에 400이 난다. [error-response 4-1](../error-response/concept.md#4-1-responseentityexceptionhandler를-상속하고-업무--시스템-예외를-나눈다)의 표 |
| `payload` · `@OverridesAttribute` · `@GroupSequence`           | 위반에 심각도를 달 때 · 합성 제약의 속성을 쓰는 곳에서 바꿀 때 · 비싼 검사(DB)를 싼 검사 뒤로 미룰 때                 |
| EL 의존성(`tomcat-embed-el` · `expressly`)                     | 스타터 없이 HV를 직접 넣을 때. Boot는 validation 스타터가 넣는다(runbook ⑥)                                     |
| Java 8의 `.properties` 한글                                    | Java 8은 번들을 ISO-8859-1로 읽어 한글이 깨진다. Java 9부터 UTF-8. 이 레포는 21                                   |
| Spring `messages.properties`와 `ValidationMessages`의 순서       | 검증 문구를 다국어 · 한 파일로 관리할 때                                                                         |
| 한 제약에 타입별 검사기 여럿(`validatedBy = {A, B}`)            | `@Phone`을 `String`과 `Long`에 다 쓰고 싶을 때(2-3)                                                               |

**이 노트가 확인하지 못한 것**

- **동시 요청**: DB 조회 검사기를 둘이 같이 통과하는 장면(7절), 검사기 필드에 상태를 담았을 때 값이 섞이는 장면(8절).
- **다른 버전**: Hibernate Validator 8.0.3 하나. EL 기본값이 다른 옛 버전(HV 6.2 이전)은 돌리지 않았다.
- `-parameters` 없이 컴파일한 경로(`arg0`), 생성자 주입 검사기, Spring `messages.properties`와 섞인 메시지, MySQL 등 다른 DB에서의 JPA 검증.

**더 보기**

- [runbook.md](runbook.md) — 명령 · 원본 출력 · 의존성 그래프 · 확인한 것과 추론
- 관련: [기초 12 어노테이션](../basics/12-annotations.md) · [내 어노테이션이 안 먹을 때 4절](../annotation-aop/concept.md#4-살아-있나--retention을-깜빡하면) — `@Retention`이 빠졌을 때 AOP 쪽 증상

**이전 / 다음**

- 이전: [예외가 HTTP 응답이 될 때](../error-response/concept.md) — 이 노트의 400이 그 노트의 advice를 지나간다
- 다음: [내 어노테이션이 안 먹을 때](../annotation-aop/concept.md) — 같은 부모(Spring 기초)의 실무 노트. 읽는 쪽이 Bean Validation이 아니라 애스펙트일 때
