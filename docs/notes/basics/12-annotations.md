# 12. 어노테이션 — 붙이면 누가, 언제 읽나

`@Transactional`을 붙이면 트랜잭션이 걸리고, `@Component`를 붙이면 빈이 된다. 그래서 어노테이션이 무슨 일을 **하는** 것처럼 보인다. 그런데 직접 만든 `@Audit`을 메서드에 붙이고 돌려 보면 아무 일도 안 일어난다.
이 장은 먼저 **어노테이션이 무엇인지, "어노테이션이 먹었다"고 말하려면 무엇이 갖춰져야 하는지**를 세운다(1절). 그다음 그 조건을 하나씩 직접 깨 본다. 선언하는 법(2절), 어디까지 살아남나(3절), 어디에 붙이나(4절), 읽으면 무엇이 돌아오나(5절), 물려받나 · 여러 번 붙이나(6절).

> 이 문서가 받쳐 주는 노트: [Spring 기초](../spring-fundamentals/concept.md) 3절(⑧ 프록시) · 6절(어노테이션 지도), [트랜잭션](../transactions/concept.md#8-spring-transactional은-어떻게-동작하나--프록시) 8절(`@Transactional`과 프록시), [캐시](../cache/concept.md#3-cacheable이-안-걸리는-호출) 3절(`@Cacheable`이 안 걸리는 호출), [예외가 HTTP 응답이 될 때](../error-response/concept.md#3-valid-실패--본문--경로-변수--validated) 3절(`@Valid`).
>
> 먼저 보면 좋은 것: [03. JVM](03-jvm.md#1-java-에서-실행까지) 1절(`.java` → `.class` → JVM, **가장 중요**). 2절(`javap`로 클래스 파일 열기)은 3절의 `javap`에서 막히면 본다.
>
> 읽는 데 35분쯤 걸린다. **예측 질문이 나오면 답을 펼치기 전에 먼저 적는다.**

## 목차

1. [어노테이션이란 무엇인가 — 메모와 읽는 쪽](#1-어노테이션이란-무엇인가--메모와-읽는-쪽)
2. [선언하기 — `@interface`와 요소 규칙](#2-선언하기--interface와-요소-규칙)
3. [보존 정책 — 어디까지 살아남나](#3-보존-정책--어디까지-살아남나)
4. [`@Target` — 어디에 붙일 수 있나](#4-target--어디에-붙일-수-있나)
5. [`getAnnotation`이 돌려주는 것 — 동적 프록시](#5-getannotation이-돌려주는-것--동적-프록시)
6. [물려받기와 반복 — `@Inherited` · `@Repeatable`](#6-물려받기와-반복--inherited--repeatable)
7. [다 했다면](#7-다-했다면)

실험은 `src/main/java/com/example/demo/notes/basics/AnnotationDemo.java` 하나이고, 인자가 절 번호다. 순수 자바라 서버도 Docker도 띄우지 않는다. 레포 루트(클론한 폴더, `build.gradle`이 있는 곳)에서 돌린다.

```bash
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.AnnotationDemo \
  -Pargs=1
```

컴파일이 되는지 묻는 실험(1 · 2 · 4 · 6절)은 `javac`를 코드 안에서 불러(`javax.tools.JavaCompiler`) 결과만 찍는다. [08장 3절](08-exceptions.md#3-체크-예외와-언체크-예외--컴파일러가-강제하느냐)과 같은 방식이다. 출력의 줄 번호는 조각 안에서 센 번호다. 컴파일된 조각은 임시 폴더에 두었다가 지운다.

> 측정: MacBook Pro 2018 · macOS 15 · JDK 21(21.0.10, Amazon Corretto) · Spring Boot 3.5.15. 2026-12-25. 절마다 세 번 돌렸고 세 번 출력이 같았다. 첫 실행에는 Gradle의 컴파일 안내(`Note: …`)가 먼저 찍힐 수 있다. `javap`도 JDK 21 것이다.

---

## 1. 어노테이션이란 무엇인가 — 메모와 읽는 쪽

### 1-1. 붙이기만 하면

어노테이션(annotation)은 클래스 · 메서드 · 필드 같은 코드 조각에 붙이는 **꼬리표**다. `@이름(값)` 모양이다. 실험의 `@Audit`은 이렇게 선언하고 붙였다(선언 문법은 2절).

```java
@Retention(RUNTIME)       // 3절
@Target(METHOD)           // 4절
@interface Audit {
    String value();
}

static class OrderService {
    @Audit("주문")
    public void place()  { System.out.println("    place() 본문"); }
    public void cancel() { System.out.println("    cancel() 본문"); }
}
```

두 가지로 부른다. (1)은 평범하게 `service.place()`. (2)는 `callWithReader`를 거친다. 이 메서드는 부를 메서드에 `@Audit`이 붙어 있는지 실행 중에 확인하고, 있으면 앞뒤로 `[감사]` 줄을 찍는다.

```java
static void callWithReader(Object target, String name) throws Exception {
    Method m = target.getClass().getMethod(name);
    Audit audit = m.getAnnotation(Audit.class);  // 없으면 null
    if (audit != null) print("[감사] " + audit.value() + " 시작");
    m.invoke(target);
    if (audit != null) print("[감사] " + audit.value() + " 끝");
}
```

**예측**: (1)에서 `service.place()`를 부르면 `[감사]` 줄이 찍힐까? (2)에서 `place`와 `cancel`은 각각 `[감사]` 줄이 몇 줄씩 찍힐까?
힌트: `@Audit`의 선언에는 "무엇을 하라"는 코드가 한 줄도 없다.

```bash
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.AnnotationDemo \
  -Pargs=1
```

<details>
<summary>답 펼치기</summary>

```text
## (1) 그냥 부른다
  service.place()
    place() 본문
  service.cancel()
    cancel() 본문

## (2) 읽는 쪽(callWithReader)을 거쳐 부른다
  callWithReader(service, "place")
    [감사] 주문 시작
    place() 본문
    [감사] 주문 끝
  callWithReader(service, "cancel")
    cancel() 본문
```

</details>

- **(1)에서는 한 줄도 안 찍힌다.** `@Audit("주문")`을 붙였는데도 `place()`는 붙이기 전과 똑같이 돈다. 어노테이션은 코드에 붙인 **메모**일 뿐, 스스로 아무 일도 하지 않는다.
- **(2)에서는 `place`만 두 줄.** 일을 한 것은 `callWithReader`다. 메모를 **읽고**, 메모에 따라 행동했다. `cancel`에는 메모가 없으니 그냥 불렀다.

`@Transactional`도 같다. 트랜잭션을 거는 코드는 `@Transactional` 안에 있지 않다. Spring이 그 메모를 읽고 메서드 앞뒤에 트랜잭션 코드를 끼워 넣는다([트랜잭션 8-1](../transactions/concept.md#8-1-진짜-객체-대신-대리인이-주입된다)). `callWithReader`는 그 일을 아주 작게 흉내 낸 것이다.

### 1-2. 읽는 쪽 셋

그러면 누가 메모를 읽나. 읽는 쪽은 셋이고, **읽는 시점**이 다르다.

| 읽는 쪽             | 언제 읽나                          | 예                                                       | 하는 일                     |
| ------------------- | ---------------------------------- | -------------------------------------------------------- | --------------------------- |
| 컴파일러(`javac`)   | 컴파일 중                          | `@Override` · `@FunctionalInterface`                     | 어기면 컴파일 에러          |
| 어노테이션 프로세서 | 컴파일 중(javac에 끼우는 플러그인) | Lombok의 `@Getter`                                       | 코드를 만들어 넣는다        |
| 실행 중 리플렉션    | 프로그램이 도는 중                 | `@Component` · `@Transactional` · `@NotNull` · `@Entity` | 빈 등록, 프록시, 검증, 매핑 |

**리플렉션**(reflection)은 실행 중에 클래스 · 메서드 · 필드 · 어노테이션을 객체로 꺼내 보는 자바 기능이다. `getMethod(name)`과 `getAnnotation(Audit.class)`가 리플렉션이다. 1-1의 `callWithReader`가 셋째 줄의 아주 작은 예다.

첫째 줄도 직접 본다. `@Override`는 "이 메서드는 부모의 메서드를 덮어쓴다"는 메모이고, 컴파일러가 읽어서 확인한다. `toString`을 `tostring`으로 잘못 쓴 조각을 컴파일했다(같은 실행의 (3)).

```java
class P {
    @Override
    public String tostring() { return "P"; }
}
```

```text
## (3) 컴파일러가 읽는 어노테이션 — @Override
  [P] 컴파일 실패
      2번 줄: method does not override or implement a method from a supertype
```

`@Override`를 빼면 이 코드는 조용히 컴파일되고, 아무도 안 부르는 `tostring()`이 하나 늘 뿐이다. 메모 한 줄이 오타를 컴파일 에러로 바꿨다. 트랜잭션 · 로그 · 검증처럼 여러 메서드에 반복되는 일을 본문 밖의 짧은 선언으로 빼는 것, 그것이 어노테이션의 쓸모다.

### 1-3. "어노테이션이 먹었다"고 말할 수 있을 때

실무에서 "어노테이션이 안 먹는다"는 말을 자주 듣는다. 1-1 · 1-2를 거꾸로 읽으면, **먹었다**고 말하려면 세 가지가 다 맞아야 한다.

| 조건                                           | 묻는 것                            | 깨지면                                     | 이 장       |
| ---------------------------------------------- | ---------------------------------- | ------------------------------------------ | ----------- |
| ① 읽는 쪽이 있다                               | 읽고 행동하는 코드가 어디 있나     | 1-1의 (1). 아무 일도 없다                  | 1절         |
| ② 읽는 쪽이 보는 시점까지 살아 있다(보존 정책) | 컴파일 중에 읽나, 실행 중에 읽나   | 실행 중에 `null`                           | 3절         |
| ③ 붙인 자리가 읽는 쪽이 찾는 자리다            | 클래스냐 메서드냐, 부모냐 자식이냐 | 컴파일 에러, 또는 읽는 쪽이 다른 곳을 본다 | 4 · 5 · 6절 |

이 장의 절마다 머리에 "조건 ②" 같은 표시를 단다. 어노테이션이 안 먹으면 ① → ② → ③ 순서로 의심한다.

### 1-4. 선언에서 읽기까지 — 단계

어노테이션 하나가 만들어지고 읽히기까지의 길이다. 조건 ②가 어디서 갈리는지 같이 적었다.

```text
 ① 선언       @interface Audit { String value(); }
               └ @Retention(어디까지 남나) · @Target(어디에 붙나)
     │
 ② 붙이기     @Audit("주문") public void place()
     │
     │ javac ── 컴파일러 · 어노테이션 프로세서가 여기서 읽는다
     │          · @Target에 없는 자리면 컴파일 에러(4절)
     ▼          · 보존 정책 SOURCE는 여기서 버려진다(3절)
 ③ 클래스 파일 OrderService의 .class 안에 "Audit(value=주문)"이 적힌다
     │
     │ 클래스 로더 ── .class를 읽어 JVM 메모리에 올린다
     ▼          · 보존 정책 CLASS는 기록은 됐지만 리플렉션에 안 보인다
 ④ 실행 중    m.getAnnotation(Audit.class) → 값을 담은 객체(5절)
     │
 ⑤ 행동       읽는 쪽(Spring · callWithReader)이 그 값을 보고 일한다
```

[03장 1절](03-jvm.md#1-java-에서-실행까지)의 `.java → .class → JVM` 그림에 어노테이션을 얹은 것이다. 2절부터 이 단계를 하나씩 직접 깬다.

---

## 2. 선언하기 — `@interface`와 요소 규칙

> 1-4의 단계 ① 선언 · ② 붙이기. 여기서 틀리면 컴파일이 안 된다.

어노테이션은 `@interface`로 선언한다. 2절의 실험은 요소 셋짜리 `@Log`를 쓴다.

```java
@Retention(RUNTIME)
@interface Log {
    String value() default "";
    int level() default 1;
    String[] tags() default {};
}
```

- 안의 `value()` · `level()` · `tags()`를 **요소**(element)라 부른다. 매개변수 없는 메서드 모양이고, 붙이는 쪽이 `@Log(level = 2)`처럼 값을 넣는다.
- `default`가 있으면 붙일 때 빼도 된다. 없으면 반드시 넣어야 한다.
- `@Retention` · `@Target`처럼 **어노테이션 선언에 붙이는 어노테이션**을 메타 어노테이션(meta-annotation)이라 부른다. 3 · 4 · 6절의 주제다. 하나 더 있는 `@Documented`는 "javadoc에 이 어노테이션을 보여 준다"는 뜻뿐이라 이 장에서는 다루지 않는다.

`@interface`는 이름처럼 **인터페이스**다. 컴파일한 클래스 파일을 `javap`로 열면 보인다(`javap` 사용법은 [03장 2절](03-jvm.md#2-바이트코드-직접-보기)).

```bash
./gradlew -q compileJava
javap -v -p -cp build/classes/java/main \
  'com.example.demo.notes.basics.AnnotationDemo$Log'
```

(작은따옴표는 `$Log`를 셸이 변수로 읽지 않게 한다. fish · zsh 둘 다 같다. `$`는 중첩 클래스의 클래스 파일 이름에 붙는 기호다.)

```text
interface com.example.demo.notes.basics.AnnotationDemo$Log
    extends java.lang.annotation.Annotation
  minor version: 0
  major version: 65
  flags: (0x2600) ACC_INTERFACE, ACC_ABSTRACT, ACC_ANNOTATION
  …
  public abstract int level();
    descriptor: ()I
    flags: (0x0401) ACC_PUBLIC, ACC_ABSTRACT
    AnnotationDefault:
      default_value: I#13
        1
```

(첫 줄은 한 줄인데 지면 때문에 접었다. `#13` 같은 번호는 클래스 파일 안 상수 표의 칸 번호라 코드가 바뀌면 달라진다. `major version: 65`는 Java 21로 컴파일했다는 뜻이다.)

- `java.lang.annotation.Annotation`을 상속한 인터페이스이고, `ACC_ANNOTATION` 표시가 붙었다. 요소는 추상 메서드다.
- `default 1`은 `level()` 메서드 옆에 `AnnotationDefault`로 적혔다. **기본값은 어노테이션 선언 쪽 클래스 파일에 산다.** 2-3에서 다시 쓴다.

### 2-1. 요소에 쓸 수 있는 타입

요소의 타입은 아무것이나 되지 않는다. 다섯 조각을 컴파일했다.

```java
@interface A { Integer level(); }
@interface B { List<String> tags(); }
@interface C { int[][] grid(); }
@interface D { String name() default null; }
@interface E {
    String[] tags() default {};
    Class<?> type() default Object.class;
}
```

**예측**: A ~ E 중 컴파일되는 것은? `Integer`는 `int`와 거의 같고, `List<String>`은 `String[]`과 거의 같은데 둘 다 될까?
힌트: 붙인 값은 1-4의 단계 ③에서 **클래스 파일에 적혀야** 한다. 클래스 파일에는 숫자 · 문자열 같은 상수만 적을 수 있다.

```bash
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.AnnotationDemo \
  -Pargs=2
```

<details>
<summary>답 펼치기</summary>

```text
## (1) 요소 선언 — 컴파일되나
  [A] 컴파일 실패
      2번 줄: invalid type for annotation interface element
  [B] 컴파일 실패
      3번 줄: invalid type for annotation interface element
  [C] 컴파일 실패
      2번 줄: invalid type for annotation interface element
  [D] 컴파일 실패
      2번 줄: element value must be a constant expression
  [E] 컴파일 성공
```

</details>

- **E만 된다.** 요소에 쓸 수 있는 타입은 기본형(`int` · `long` · `boolean` …), `String`, `Class`, enum, 다른 어노테이션, 그리고 이것들의 **1차원** 배열이다([JLS 9.6.1](https://docs.oracle.com/javase/specs/jls/se21/html/jls-9.html#jls-9.6.1)). 모두 클래스 파일에 상수로 적을 수 있는 것이다.
- `Integer` · `List`는 실행 중에 만들어지는 **객체**라 클래스 파일에 적을 수 없다. 2차원 배열 `int[][]`도 안 된다.
- **`null`은 기본값이 될 수 없다.** 메시지가 "상수식이어야 한다"다. 그래서 "값 없음"은 `""`, `{}` 같은 빈 값으로 나타내고, 읽는 쪽이 "빈 문자열이면 안 쓴 것"으로 해석한다. `@Log`의 `value() default ""`와 `tags() default {}`가 그 모양이다.

### 2-2. 쓰는 쪽의 축약 — `value`와 배열 하나

붙이는 쪽에도 규칙이 있다. 요소 이름이 `value`면 이름을 뺄 수 있다. 조각 둘을 컴파일했다.

```java
@interface F { String value(); int level() default 1; }
@F("x") class F1 {}
@F(value = "x", level = 2) class F2 {}
@F("x", level = 2) class F3 {}

@interface G { String name(); int level(); }
@G(name = "x") class G1 {}
```

**예측**: F1 · F2 · F3 중 컴파일 에러가 나는 줄은? G1은 될까?
힌트: F3은 F1과 F2를 합친 모양이다.

<details>
<summary>답 펼치기(같은 실행의 (2))</summary>

```text
## (2) 쓰는 쪽 — 이름을 빼도 되나
  [F] 컴파일 실패
      7번 줄: annotation values must be of the form 'name=value'
      7번 줄: annotation @F is missing a default value for the element 'value'
  [G] 컴파일 실패
      5번 줄: annotation @G is missing a default value for the element 'level'
```

</details>

- **F3(7번 줄)만 틀렸다.** 이름을 빼는 축약은 **`value` 하나만 넣을 때**만 된다. 다른 요소와 같이 쓰면 `value = "x"`로 이름을 다 써야 한다. 에러가 둘인 것은, 컴파일러가 이름 없는 `"x"`를 버린 뒤 `value`가 빠졌다고 한 번 더 말해서다.
- **G1은 `level`이 빠져서 안 된다.** `default`가 없는 요소는 반드시 넣는다.
- 배열 요소에 값이 하나면 `{}`를 뺄 수 있다. `@Log(tags = "pay")`는 `@Log(tags = {"pay"})`와 같다. Spring의 `@RequestMapping("/posts")`는 두 축약을 한꺼번에 쓴 것이다. `value()`의 타입이 `String[]`이라서다(조합은 [Spring 기초 6절](../spring-fundamentals/concept.md#6-어노테이션-지도--무엇--무엇--무엇)).

### 2-3. 안 쓴 요소의 값은 어디에 있나

`@Log`를 네 모양으로 붙이고 실행 중에 값을 읽었다(같은 실행의 (3)).

```java
@Log("order")                    public void a() {}
@Log(value = "order", level = 2) public void b() {}
@Log(tags = "pay")               public void c() {}
@Log                             public void d() {}
```

```text
## (3) 실행 중에 읽은 값 — 안 쓴 요소는?
  a(): value="order" level=1 tags=[]
  b(): value="order" level=2 tags=[]
  c(): value="" level=1 tags=[pay]
  d(): value="" level=1 tags=[]
```

안 쓴 요소는 기본값으로 나온다. 여기까지는 짐작대로다.

**예측**: 그러면 `d()`의 클래스 파일에는 `level=1`, `tags={}`가 적혀 있을까? `b()`에는 `tags={}`가 적혀 있을까?
힌트: 2절 첫 `javap`에서 기본값이 어느 클래스 파일에 있었나.

```bash
javap -v -p -cp build/classes/java/main \
  'com.example.demo.notes.basics.AnnotationDemo$LogUse'
```

<details>
<summary>답 펼치기(메서드 b · d 부분)</summary>

```text
  public void b();
  …
    RuntimeVisibleAnnotations:
      0: #16(#17=s#18,#20=I#21)
        com.example.demo.notes.basics.AnnotationDemo$Log(
          value="order"
          level=2
        )
  …
  public void d();
  …
    RuntimeVisibleAnnotations:
      0: #16()
        com.example.demo.notes.basics.AnnotationDemo$Log
```

</details>

**붙인 자리에는 직접 쓴 값만 적힌다.** `d()`에는 이름만 있고 값이 하나도 없다. `b()`에도 `tags`가 없다. 기본값은 `@Log` 선언 쪽(`AnnotationDefault`)에만 있고, 실행 중에 읽을 때 둘을 합친다. 합친 결과가 위의 `level=1 tags=[]`다. 합치는 일은 5절의 객체가 한다.

---

## 3. 보존 정책 — 어디까지 살아남나

> 1-3의 조건 ② 살아 있다. 1-4 그림의 단계 ② → ③ → ④에서 어디까지 가나.

`@Retention`은 어노테이션이 **어디까지 남는지**를 정한다. 이것을 보존 정책(retention policy)이라 부른다. 값은 셋이다.

| 값        | 뜻                                     |
| --------- | -------------------------------------- |
| `SOURCE`  | 소스 코드에만. 컴파일하면 버려진다     |
| `CLASS`   | 클래스 파일까지. 실행 중에는 안 보인다 |
| `RUNTIME` | 실행 중까지. 리플렉션으로 읽을 수 있다 |

### 3-1. 넷을 붙이고 실행 중에 묻는다

모양이 똑같은 빈 어노테이션 넷을 만들었다. 셋은 보존 정책만 다르고, 넷째는 `@Retention`을 **아예 안 썼다.** 넷을 한 클래스에 붙였다.

```java
@Retention(SOURCE)  @interface InSource {}
@Retention(CLASS)   @interface InClass {}
@Retention(RUNTIME) @interface InRuntime {}
                    @interface NoRetention {}   // @Retention을 안 썼다

@InSource @InClass @InRuntime @NoRetention
static class Shop {}
```

실행 중에 `Shop.class.getAnnotation(…)`으로 하나씩 묻고, 붙은 어노테이션 전부를 돌려주는 `getAnnotations()`의 개수도 찍었다.

**예측**: 넷 중 `null`이 아닌 것은? `getAnnotations().length`는 1 · 2 · 3 · 4 중 무엇일까?
힌트: `NoRetention`이 가장 궁금하다. 아무것도 안 쓰면 가장 넓은 `RUNTIME`일까, 가장 좁은 `SOURCE`일까, 그 사이일까?

```bash
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.AnnotationDemo \
  -Pargs=3
```

<details>
<summary>답 펼치기</summary>

```text
## Shop.class.getAnnotation(…)
  (이름 앞의 com.example.demo.notes.basics.AnnotationDemo. 는 줄여 찍는다)
  InSource     → null
  InClass      → null
  InRuntime    → @InRuntime()
  NoRetention  → null
  getAnnotations().length → 1
```

</details>

- **실행 중에 보이는 것은 `RUNTIME` 하나뿐이다.** `CLASS`도 `null`이다.
- **`@Retention`을 안 쓰면 `CLASS`다**([JLS 9.6.4.2](https://docs.oracle.com/javase/specs/jls/se21/html/jls-9.html#jls-9.6.4.2)). 그래서 `NoRetention`도 `null`이다. 직접 만든 어노테이션이 안 먹을 때 **가장 먼저 볼 곳**이 여기다. 1-1의 `callWithReader`도 `@Audit`에서 `@Retention(RUNTIME)`을 지우면 `[감사]`를 한 줄도 못 찍는다. 컴파일 에러도 경고도 없이 조용히 `null`이 나온다.

### 3-2. 클래스 파일에는 무엇이 남았나

`CLASS`와 `SOURCE`는 둘 다 `null`이었다. 차이는 클래스 파일에 있다.

```bash
javap -v -p -cp build/classes/java/main \
  'com.example.demo.notes.basics.AnnotationDemo$Shop'
```

```text
RuntimeVisibleAnnotations:
  0: #17()
    com.example.demo.notes.basics.AnnotationDemo$InRuntime
RuntimeInvisibleAnnotations:
  0: #19()
    com.example.demo.notes.basics.AnnotationDemo$InClass
  1: #20()
    com.example.demo.notes.basics.AnnotationDemo$NoRetention
```

(출력 끝부분. 2-3의 `javap`처럼 메서드에 붙은 것은 그 메서드 아래에 나온다.)

| 보존 정책       | 클래스 파일                          | 실행 중 `getAnnotation` |
| --------------- | ------------------------------------ | ----------------------- |
| `SOURCE`        | 없다                                 | `null`                  |
| `CLASS`(기본값) | `RuntimeInvisibleAnnotations`에 있다 | `null`                  |
| `RUNTIME`       | `RuntimeVisibleAnnotations`에 있다   | 객체                    |

`RuntimeInvisible`은 이름 그대로 "기록은 했지만 실행 중에는 안 보인다"다.

### 3-3. 셋을 누가 쓰나

1-2의 읽는 쪽과 짝이 맞는다. 아래 예의 보존 정책은 이 레포의 JDK 21과 의존성 jar를 `javap -v`로 열어 확인했다.

| 보존 정책 | 읽는 쪽                        | 예                                                                |
| --------- | ------------------------------ | ----------------------------------------------------------------- |
| `SOURCE`  | 컴파일러 · 어노테이션 프로세서 | `@Override` · `@SuppressWarnings`                                 |
| `CLASS`   | 클래스 파일을 읽는 도구        | 직접 볼 일이 드물다. 대부분 `@Retention`을 깜빡한 결과다          |
| `RUNTIME` | 실행 중 리플렉션               | `@Deprecated`, Spring `@Component` · `@Transactional`, `@NotNull` |

Lombok의 `@Getter`가 어느 칸이고 컴파일 뒤에 무엇이 남는지는 따로 다룰 예정이다. **직접 만든 어노테이션을 Spring에서 읽게 하려면 `@Retention(RUNTIME)`을 반드시 쓴다.**

---

## 4. `@Target` — 어디에 붙일 수 있나

> 1-3의 조건 ③ 자리. 1-4 그림의 단계 ② 붙이기를 컴파일러가 검사한다.

`@Target`은 어노테이션을 **붙일 수 있는 자리**를 정한다. 자리의 종류는 `ElementType` enum에 있다. 1년 차가 자주 보는 것은 다섯이다.

| `ElementType` | 붙는 곳                    | 예                               |
| ------------- | -------------------------- | -------------------------------- |
| `TYPE`        | 클래스 · 인터페이스 · enum | `@Component` · `@Entity`         |
| `FIELD`       | 필드                       | `@Column` · `@Autowired`         |
| `METHOD`      | 메서드                     | `@GetMapping` · `@Transactional` |
| `PARAMETER`   | 메서드 · 생성자의 매개변수 | `@RequestParam` · `@Valid`       |
| `TYPE_USE`    | 타입이 쓰이는 곳(4-3)      | `List<@NotBlank String>`         |

여러 자리를 허락하려면 배열로 쓴다. `@Transactional`은 `@Target({TYPE, METHOD})`다. 그래서 클래스와 메서드에는 붙고 필드에는 안 붙는다. 나머지 자리(생성자 · 지역 변수 · 패키지 등)는 "지금은 건너뛰어도 되는 것" 표에 두었다.

### 4-1. 자리를 어기면

메서드에만 붙게 한 어노테이션을 클래스 · 필드 · 메서드에 붙여 컴파일했다.

```java
import java.lang.annotation.*;
@Target(ElementType.METHOD)
@interface OnMethod {}

@OnMethod                         // 5번 줄
class M {
    @OnMethod String name;        // 7번 줄
    @OnMethod void run() {}       // 8번 줄
}
```

**예측**: 몇 번 줄에서 에러가 날까? 에러가 나는 것은 컴파일할 때일까, 실행할 때일까?

```bash
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.AnnotationDemo \
  -Pargs=4
```

<details>
<summary>답 펼치기</summary>

```text
## (1) @Target(METHOD)인 어노테이션을 다른 자리에
  [M] 컴파일 실패
      5번 줄: annotation interface not applicable to this kind of declaration
      7번 줄: annotation interface not applicable to this kind of declaration
```

</details>

**클래스(5번 줄)와 필드(7번 줄)가 컴파일 에러다.** 메서드(8번 줄)는 된다. `@Target`은 컴파일러가 읽으니 실행하기도 전에 막힌다. 조용히 `null`이 되는 3절보다 알아채기 쉽다.

### 4-2. `@Target`을 안 쓰면

`@Retention`을 안 쓰면 `CLASS`였다. `@Target`을 안 쓰면 어떨까. `@Target` 없는 `@Any`를 여러 자리에 붙였다.

```java
@interface Any {}

@Any
class N<@Any T> {                              // 클래스, 타입 매개변수
    @Any String name;                          // 필드
    @Any N(@Any int n) {}                      // 생성자, 매개변수
    @Any void run() { @Any int local = 0; }    // 메서드, 지역 변수
}

class O {
    List<@Any String> names;                   // 타입 인자 안
}
```

**예측**: N과 O는 각각 컴파일될까? "아무 데나 다 된다"와 "어디에도 안 된다" 중 어느 쪽에 가까울까?

<details>
<summary>답 펼치기(같은 실행의 (2))</summary>

```text
## (2) @Target을 안 쓴 어노테이션은 어디에 붙나
  [N] 컴파일 성공
  [O] 컴파일 실패
      5번 줄: annotation @Any not applicable in this type context
```

</details>

- **N은 된다.** 클래스 · 필드 · 생성자 · 매개변수 · 메서드 · 지역 변수 · 타입 매개변수, 무언가를 **선언하는** 자리에는 다 붙는다.
- **O는 안 된다.** `List<@Any String>`의 `String`은 선언이 아니라 **타입을 쓰는** 자리(type context)다. `@Target`을 안 쓰면 선언 자리에는 다 붙고 타입 자리에는 하나도 안 붙는다([JLS 9.6.4.1](https://docs.oracle.com/javase/specs/jls/se21/html/jls-9.html#jls-9.6.4.1). 이 장은 javac 21로만 확인했다).

다 붙으니 엉뚱한 자리에 붙여도 4-1처럼 막아 주지 않는다. 직접 만든 어노테이션에는 `@Target`을 쓴다.

### 4-3. 타입에 붙는 어노테이션(TYPE_USE) 맛보기

`@Target(TYPE_USE)`인 어노테이션은 4-2의 O처럼 타입 자리에 붙는다. 필드 앞에 붙이면 필드에 붙은 것처럼 보이지만 실제로는 `String`이라는 **타입**에 붙는다.

```java
@Retention(RUNTIME) @Target(TYPE_USE) @interface Elem {}

static class Member {
    @Elem String name;
}
```

```text
## (3) TYPE_USE 전용 어노테이션은 어디서 읽나
  f.getAnnotation(Elem.class)
  → null
  f.getAnnotatedType().getAnnotation(Elem.class)
  → @Elem()
```

(`f`는 `Member.class.getDeclaredField("name")`이다.)

필드에 물으면 `null`이고, 필드의 **타입**에 물어야(`getAnnotatedType()`) 나온다. 붙일 수 있는 것과 읽는 쪽이 찾는 것은 다르다 — 조건 ③이다. 나머지는 건너뛰기 표에 두었다.

---

## 5. `getAnnotation`이 돌려주는 것 — 동적 프록시

> 1-4 그림의 단계 ④ 실행 중. `getAnnotation`이 돌려준 "값을 담은 객체"의 정체.

2절에서 `@interface`는 인터페이스였다. 그런데 `getAnnotation(Label.class)`는 객체를 돌려줬고, `value()`를 부르면 값이 나왔다. 인터페이스는 `new`할 수 없다. 그러면 그 객체의 클래스는 무엇일까.

5절의 실험은 요소 둘짜리 `@Label`을 클래스 셋에 붙였다.

```java
@Retention(RUNTIME)
public @interface Label {
    String value();
    String[] tags() default {};
}

@Label(value = "a", tags = "x") static class P1 {}
@Label(value = "a", tags = "x") static class P2 {}   // P1과 같은 값
@Label("b")                     static class P3 {}

Label a = P1.class.getAnnotation(Label.class);
Label b = P2.class.getAnnotation(Label.class);
Label c = P3.class.getAnnotation(Label.class);
```

### 5-1. 돌려받은 객체의 정체

**예측**: `a.getClass().getName()`은 무엇을 찍을까?
(가) `…AnnotationDemo$Label` (나) `java.lang.annotation.Annotation` (다) 처음 보는 이름
힌트: (가)와 (나)는 둘 다 인터페이스다.

```bash
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.AnnotationDemo \
  -Pargs=5
```

<details>
<summary>답 펼치기</summary>

```text
## (1) getAnnotation이 돌려준 객체
  a.getClass().getName()
  → jdk.proxy2.$Proxy1
  Proxy.isProxyClass(a.getClass())
  → true
  a.getClass().getInterfaces()
  → [interface com.example.demo.notes.basics.AnnotationDemo$Label]
  a.annotationType()
  → interface com.example.demo.notes.basics.AnnotationDemo$Label
  a.toString()
  → @com.example.demo.notes.basics.AnnotationDemo.Label(tags={"x"}, value="a")
  c.toString()
  → @com.example.demo.notes.basics.AnnotationDemo.Label(tags={}, value="b")
  Proxy.getInvocationHandler(a).getClass().getName()
  → sun.reflect.annotation.AnnotationInvocationHandler
```

</details>

- **(다)다.** `jdk.proxy2.$Proxy1`은 JDK가 **실행 중에 만든** 클래스이고, `Label`을 구현했다. 실행 중에 인터페이스 구현 클래스를 만들어 내는 이 JDK 기능을 **동적 프록시**(dynamic proxy, `java.lang.reflect.Proxy`)라 부른다.
- 이름의 숫자는 몇 번째로 만든 프록시인지라 **바뀐다**(같은 실행의 5-3은 `$Proxy3`). 어노테이션이 `public`이 아니면 프록시도 그 패키지에 생긴다(`public`을 뺐을 때 `com.example.demo.notes.basics.$Proxy1`).
- 프록시의 메서드 호출은 모두 **호출 처리기**(`InvocationHandler`) 하나로 간다. 어노테이션의 처리기(`AnnotationInvocationHandler`, JDK 내부라 이름은 바뀔 수 있다)가 `요소 이름 → 값` 표를 들고 있다가 `a.value()`에 `"a"`를 꺼내 준다. 2-3의 "합친 값"이 이 표다.
- `toString`은 소스 모양(따옴표 · `{}`)이고, 요소 순서는 선언 순서와 다를 수 있다.

### 5-2. 같은 값이면 같은 어노테이션인가

P1과 P2에는 똑같은 `@Label(value = "a", tags = "x")`를 붙였다.

**예측**: `a == b`는? `a.equals(b)`는? `P1.class.getAnnotation(Label.class)`를 한 번 더 부르면 `a`와 같은 객체(`==`)일까? 그리고 `a.tags() == a.tags()`는?
힌트: `==`는 같은 객체인지, `equals`는 같은 값인지 묻는다([03장 5절](03-jvm.md#5-객체와-참조---와-equals)).

<details>
<summary>답 펼치기(같은 실행의 (2) · (3))</summary>

```text
## (2) 같은 값을 붙인 두 클래스(P1 · P2)
  a == b       → false
  a.equals(b)  → true
  a.equals(c)  → false
  a.hashCode() == b.hashCode() → true
  a == P1.class.getAnnotation(Label.class) → true

  같은 메서드를 getMethod로 두 번 꺼낸 m1 · m2
    m1 == m2 → false
    m1.getAnnotation(Log.class) == m2.getAnnotation(Log.class) → true

## (3) 돌려받은 배열을 바꾸면
  a.tags() == a.tags() → false
  tags[0] = "바꿈" 뒤 a.tags() → [x]
```

</details>

- **다른 객체지만 `equals`는 `true`다.** 어노테이션의 `equals` · `hashCode`는 "같은 타입이고 요소 값이 다 같은가"로 정해져 있다.
- **같은 자리를 다시 물으면 같은 객체가 온다.** 만든 프록시를 저장해 두고(캐시) 돌려준다. `Method` 객체는 꺼낼 때마다 새것이어도(`m1 == m2`가 `false`) 어노테이션은 같은 객체다.
- **배열 요소는 부를 때마다 복사본이다.** 모두가 나눠 쓰는 캐시 객체의 값을 한 곳에서 고쳐 번지지 않게 막은 것이다.

### 5-3. 프록시를 직접 만든다 — 호출 가로채기

동적 프록시는 어노테이션 전용이 아니다. 인터페이스만 있으면 누구나 만들 수 있다. 인사하는 인터페이스와 진짜 구현을 두고, 그 앞에 프록시를 세웠다.

```java
public interface Greeter {
    String hello(String name);
    String helloAll(String... names);
}

static class RealGreeter implements Greeter {
    public String hello(String name) { return "안녕, " + name; }
    public String helloAll(String... names) {
        StringJoiner sj = new StringJoiner(" / ");
        for (String n : names) sj.add(this.hello(n));   // 자기 메서드를 부른다
        return sj.toString();
    }
}

Greeter real = new RealGreeter();
InvocationHandler handler = (proxy, method, args) -> {
    System.out.println("    → 가로챔: " + method.getName()
            + Arrays.deepToString(args));
    Object result = method.invoke(real, args);       // 진짜에게 넘긴다
    System.out.println("    ← 돌려줌: " + result);
    return result;
};
Greeter proxy = (Greeter) Proxy.newProxyInstance(
        Greeter.class.getClassLoader(),
        new Class<?>[] {Greeter.class}, handler);
```

`proxy.hello("kim")`을 부르면 처리기가 먼저 받아 "가로챔"을 찍고, 진짜 `RealGreeter`에게 넘기고, 결과를 찍고 돌려준다.

**예측**: `proxy.helloAll("kim", "lee")`를 부르면 "→ 가로챔" 줄은 몇 번 찍힐까? 1번 · 2번 · 3번 중 고른다.
힌트: `helloAll` 안의 `this.hello(n)`에서 `this`는 프록시일까, `RealGreeter`일까.

<details>
<summary>답 펼치기(같은 실행의 (4))</summary>

```text
## (4) 직접 만드는 프록시 — InvocationHandler
  proxy.getClass().getName()
  → jdk.proxy2.$Proxy3
  proxy instanceof RealGreeter
  → false
  proxy.hello("kim")
    → 가로챔: hello[kim]
    ← 돌려줌: 안녕, kim
  proxy.helloAll("kim", "lee")
    → 가로챔: helloAll[[kim, lee]]
    ← 돌려줌: 안녕, kim / 안녕, lee
```

</details>

- **1번이다.** 프록시는 **바깥에서 프록시로 들어온 호출**만 가로챈다. 처리기가 진짜 객체에게 넘긴 뒤, `helloAll` 안의 `this`는 `RealGreeter` 자신이다. 그 안의 `this.hello(n)` 두 번은 프록시를 거치지 않는다. (`helloAll[[kim, lee]]`의 겹괄호는 가변 인자 `String...`가 배열 하나로 넘어왔다는 뜻이다.)
- **프록시는 진짜 클래스의 자식이 아니다.** `proxy instanceof RealGreeter`가 `false`다. JDK 동적 프록시는 **인터페이스**를 구현할 뿐이다.

Spring의 `@Transactional` · `@Cacheable`이 이 모양이다. 빈 앞에 프록시를 세우고, 처리기가 메서드의 어노테이션을 읽어 일을 끼워 넣는다([Spring 기초 3절 ⑧](../spring-fundamentals/concept.md#이-왜-중요한가--프록시)). Spring은 보통 인터페이스 대신 **클래스를 상속한** 프록시(CGLIB, `…$$SpringCGLIB$$0`)를 만든다([트랜잭션 8-1](../transactions/concept.md#8-1-진짜-객체-대신-대리인이-주입된다)). 만드는 법은 달라도 "바깥 호출만 가로챈다"는 같다. 같은 클래스 안의 `this.` 호출에 `@Transactional`이 안 걸리는 것([트랜잭션 8-2](../transactions/concept.md#8-2-자기-호출--프록시를-안-거치면-transactional은-없는-것) · [캐시 3절](../cache/concept.md#3-cacheable이-안-걸리는-호출))을 위의 "가로챔 1번"이 Spring 없이 재현했다.

예고: 이 장의 1 · 3 · 5절 위에, Spring에서 직접 만든 어노테이션이 안 먹을 때를 따라가는 노트가 선다.

---

## 6. 물려받기와 반복 — `@Inherited` · `@Repeatable`

> 1-3의 조건 ③ 자리. 부모에 붙였는데 자식에서 찾으면? 두 번 붙였는데 하나를 찾으면?

### 6-1. `@Inherited` — 클래스

`@Inherited`를 어노테이션 선언에 붙이면, 부모 클래스에 붙인 그 어노테이션을 자식 클래스에서도 찾을 수 있다. 하나는 `@Inherited`를 붙이고, 하나는 안 붙였다.

```java
@Inherited @Retention(RUNTIME) @Target({TYPE, METHOD}) @interface Audited {}
           @Retention(RUNTIME) @Target(TYPE)           @interface Plain {}

@Audited @Plain
static class Base {
    @Audited public void save() {}
    @Audited public void load() {}
}
static class Child extends Base {
    @Override public void save() {}   // 재정의했다. load()는 재정의하지 않았다
}

@Audited
interface Marker { @Audited void run(); }
static class Impl implements Marker { public void run() {} }
```

`getDeclaredAnnotation`은 "그 클래스에 **직접** 붙은 것만" 보는 메서드다.

**예측**: 아래 넷은 각각 객체일까, `null`일까?

- (가) `Child.class.getAnnotation(Audited.class)`
- (나) `Child.class.getDeclaredAnnotation(Audited.class)`
- (다) `Child.class.getAnnotation(Plain.class)`
- (라) `Impl.class.getAnnotation(Audited.class)` — 인터페이스 `Marker`에 `@Audited`가 있다

```bash
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.AnnotationDemo \
  -Pargs=6
```

<details>
<summary>답 펼치기</summary>

```text
## (1) @Inherited — 클래스
  (이름 앞의 com.example.demo.notes.basics.AnnotationDemo. 는 줄여 찍는다)
  Child.class.getAnnotation(Audited.class)
  → @Audited()
  Child.class.getDeclaredAnnotation(Audited.class)
  → null
  Child.class.getAnnotation(Plain.class)
  → null
  Impl.class.getAnnotation(Audited.class)
  → null
```

</details>

- (가) **보인다.** `getAnnotation`은 자기 클래스에 없으면 `@Inherited`인 것에 한해 부모 클래스를 따라 올라간다.
- (나) **`null`.** 직접 붙은 것만 보기 때문이다.
- (다) **`null`.** `@Inherited`가 없으면 부모 클래스에 붙은 것도 자식에서 안 보인다.
- (라) **`null`.** `@Inherited`는 **부모 클래스**만 따라간다. 구현한 인터페이스는 안 본다.

### 6-2. 메서드는 물려받나

**예측**: 이번에는 메서드다. `Child.class.getMethod("save")`(재정의함), `Child.class.getMethod("load")`(재정의 안 함), `Impl.class.getMethod("run")`(인터페이스 메서드에 붙임)에 `getAnnotation(Audited.class)`를 물으면? 셋 다 `@Audited`는 `@Inherited`다.

<details>
<summary>답 펼치기(같은 실행의 (2))</summary>

```text
## (2) @Inherited — 메서드
  Child의 save() (재정의함)
  → null
  Child의 load() (재정의 안 함)
  → @Audited()
    (getMethod("load")가 준 메서드를 선언한 클래스: Base)
  Impl의 run() (인터페이스 메서드에 붙임)
  → null
```

</details>

- **재정의한 `save()`는 `null`.** `@Inherited`는 클래스에만 효과가 있다.
- **재정의 안 한 `load()`는 보인다.** 물려받아서가 아니라, `getMethod("load")`가 준 것이 **`Base`의 `load()` 그 자체**라서다. 그래서 자식에서 재정의하는 순간 어노테이션이 "사라진" 것처럼 보인다.
- **인터페이스 메서드에 붙인 것은 구현 메서드에서 안 보인다.**

프레임워크는 부모 · 인터페이스까지 따로 찾아보기도 하고, 어디까지 찾는지는 프레임워크마다 다르다. "인터페이스에 붙였더니 되던데?"는 그 프레임워크의 규칙이지 자바의 규칙이 아니다. 헷갈리면 **실제로 실행되는 클래스의 그 메서드에 직접** 붙인다.

### 6-3. `@Repeatable` — 두 번 붙이면

같은 어노테이션을 한 자리에 두 번 붙이려면 `@Repeatable`이 필요하다. 여러 개를 담을 **컨테이너 어노테이션**도 같이 만든다.

```java
@Retention(RUNTIME) @Target(METHOD)
@Repeatable(Schedules.class)
@interface Schedule { String at(); }

@Retention(RUNTIME) @Target(METHOD)
@interface Schedules { Schedule[] value(); }     // 컨테이너

static class Job {
    @Schedule(at = "09:00")
    @Schedule(at = "18:00")
    public void twice() {}

    @Schedule(at = "12:00")
    public void once() {}
}
```

**예측**: `twice()`에 `getAnnotation(Schedule.class)`를 물으면? 두 개 중 첫 번째가 올까, `null`일까, 예외일까? `once()`에 `getAnnotation(Schedules.class)`를 물으면?
힌트: 컴파일러는 두 번 붙인 `@Schedule`을 클래스 파일에 무엇으로 적어야 할까. 요소는 한 자리에 한 번만 적을 수 있다.

<details>
<summary>답 펼치기(같은 실행의 (3))</summary>

```text
## (3) @Repeatable
  twice(): getAnnotation(Schedule.class)
  → null
  twice(): getAnnotation(Schedules.class)
  → @Schedules({@Schedule(at="09:00"), @Schedule(at="18:00")})
  twice(): getAnnotationsByType(Schedule.class)
  → 2개
  once(): getAnnotation(Schedule.class)
  → @Schedule(at="12:00")
  once(): getAnnotation(Schedules.class)
  → null
  once(): getAnnotationsByType(Schedule.class)
  → 1개
```

</details>

- **두 번 붙이면 `getAnnotation(Schedule.class)`가 `null`이다.** 컴파일러가 둘을 `@Schedules({…})` **하나로 감싸서** 적었다. 그 자리에 `@Schedule`은 없고 `@Schedules`만 있다.
- **한 번만 붙이면 감싸지 않는다.** 그래서 `once()`는 반대로 `@Schedules`가 `null`이다. 붙인 개수에 따라 찾아야 할 이름이 달라진다.
- **`getAnnotationsByType(Schedule.class)`는 둘 다에서 맞게 센다.** 감싼 것을 풀어서 돌려준다. 반복 가능한 어노테이션은 이것으로 읽는다. Bean Validation의 `@Pattern.List` 같은 이름이 이런 컨테이너다.

컨테이너는 아무렇게나 만들 수 없다. 컨테이너의 `@Target` · `@Retention`을 원래 어노테이션과 다르게 하면 어떻게 되는지 셋을 컴파일했다(같은 실행의 (4)).

```text
## (4) 컨테이너의 @Target · @Retention을 다르게 하면
  [J] 컴파일 실패
      3번 줄: containing annotation interface (Js) is applicable to
              more targets than repeatable annotation interface (J)
  [K] 컴파일 성공
  [L] 컴파일 실패
      3번 줄: retention of containing annotation interface (Ls) is
              shorter than the retention of repeatable annotation
              interface (L)
```

(J · L의 메시지는 한 줄인데 지면 때문에 접었다.)

J는 컨테이너의 `@Target`이 원래 것보다 넓고(`{METHOD, TYPE}` 대 `METHOD`), K는 거꾸로 좁다. L은 컨테이너의 `@Retention`이 더 짧다(`CLASS` 대 `RUNTIME`).

- **컨테이너가 붙는 자리는 원래 것의 자리 안에 있어야 하고, 컨테이너는 원래 것만큼 오래 살아야 한다**([JLS 9.6.3](https://docs.oracle.com/javase/specs/jls/se21/html/jls-9.html#jls-9.6.3)). 감싼 상자가 먼저 버려지면 3절처럼 실행 중에 아무것도 안 보이기 때문이다.
- 가장 쉬운 방법은 컨테이너의 `@Target` · `@Retention`을 원래 것과 **똑같이** 쓰는 것이다.

### 6-4. 어노테이션 위의 어노테이션

[Spring 기초 6절](../spring-fundamentals/concept.md#스테레오타입-계층)에서 `@Service`의 정의에는 `@Component`가 붙어 있다고 했다. 어노테이션 선언에 붙은 어노테이션이니 이것도 메타 어노테이션이다.

```java
@Service
static class PayService {}
```

**예측**: `PayService.class.getAnnotation(Component.class)`는 무엇을 돌려줄까? `@Service`가 곧 `@Component`라면 객체가 와야 한다.

<details>
<summary>답 펼치기(같은 실행의 (5))</summary>

```text
## (5) 어노테이션 위의 어노테이션 — @Service 정의에는 @Component가 있다
  Service.class.getAnnotation(Component.class)
  → @org.springframework.stereotype.Component("")
  PayService.class.getAnnotation(Service.class)
  → @org.springframework.stereotype.Service("")
  PayService.class.getAnnotation(Component.class)
  → null
```

</details>

- **`null`이다.** `@Component`는 `@Service`의 선언에 붙어 있다(첫 줄). `PayService`에 붙은 것은 `@Service`뿐이다(둘째 줄). **JDK의 `getAnnotation`은 메타 어노테이션을 따라 올라가지 않는다.**
- 그런데도 `@Service` 클래스가 빈이 되는 것은 Spring이 어노테이션의 어노테이션까지 **따로 찾아보기** 때문이다. 읽는 쪽이 JDK의 규칙과 다른 자기 규칙으로 찾는다. 6-2의 인터페이스 메서드와 같은 이야기다. Spring이 어떻게 찾고 합치는지는 예고한 다음 노트의 몫이다.
- `toString`의 `("")`는 요소가 `value` 하나뿐일 때 2-2의 축약 모양으로 찍힌 것이다.

---

## 7. 다 했다면

### 할 수 있다

- [ ] "어노테이션이 먹었다"의 세 조건(읽는 쪽 · 보존 정책 · 자리)을 **문서를 닫고** 적고, 1-1의 `@Audit`이 (1)에서 아무 일도 안 한 이유를 그 조건으로 설명할 수 있다
- [ ] 요소 셋(`value` · `level` · `tags`)짜리 어노테이션을 기본값까지 **보지 않고** 선언하고, `Integer` · `List` · `null` 기본값이 왜 안 되는지 말할 수 있다
- [ ] PR에서 직접 만든 어노테이션을 보면 `@Retention(RUNTIME)`이 있는지, `@Target`이 실제로 붙인 자리와 맞는지 확인하고, 없으면 무엇이 깨지는지(실행 중 `null` · 엉뚱한 자리) 지적할 수 있다
- [ ] `javap -v`로 클래스 파일을 열어 `RuntimeVisibleAnnotations` · `RuntimeInvisibleAnnotations` 중 어디에 있는지 보고 보존 정책을 판정할 수 있다
- [ ] `getAnnotation`이 동적 프록시를 돌려준다는 것을 5-3의 `InvocationHandler`로 설명하고, 같은 클래스 안의 `this.` 호출이 왜 가로채지지 않는지 말할 수 있다
- [ ] 재정의한 메서드 · 인터페이스 메서드 · 두 번 붙인 어노테이션 · `@Service`의 `@Component`에서 `getAnnotation`이 `null`을 주는 이유를 각각 한 줄로 말할 수 있다

### 기억할 것 셋

| 무엇      | 한 줄                                                                                               |
| --------- | --------------------------------------------------------------------------------------------------- |
| 메모      | 어노테이션은 스스로 아무 일도 안 한다. 읽는 쪽(컴파일러 · 프로세서 · 실행 중 리플렉션)이 일한다     |
| 보존 정책 | `@Retention`을 안 쓰면 `CLASS` — 실행 중엔 `null`. Spring에서 읽게 하려면 `RUNTIME`                 |
| 자리      | `@Target`은 컴파일러가 막아 준다. 물려받기 · 인터페이스 · 메타 어노테이션은 읽는 쪽의 규칙을 따른다 |

### 지금은 건너뛰어도 되는 것

| 주제                                                                      | 이런 일이 생기면 펼친다                                      | 어디서                                                                               |
| ------------------------------------------------------------------------- | ------------------------------------------------------------ | ------------------------------------------------------------------------------------ |
| 어노테이션 프로세서 만들기                                                | 컴파일 중에 코드를 만들어 넣는 도구를 직접 짤 때             | `AbstractProcessor` javadoc                                                          |
| 타입 어노테이션(TYPE_USE) 깊이                                            | `List<@NotBlank String>` 같은 원소 검증을 직접 읽을 때       | [JLS 9.7.4](https://docs.oracle.com/javase/specs/jls/se21/html/jls-9.html#jls-9.7.4) |
| 나머지 `ElementType`(생성자 · 지역 변수 · 패키지 · record 등)과 도입 버전 | 그런 자리에 붙은 어노테이션을 만날 때                        | `ElementType` javadoc                                                                |
| `javap`의 값 표기(`s#18` · `I#21`)                                        | `javap` 출력을 칸 단위로 읽어야 할 때                        | JVM 명세 4.7.16                                                                      |
| 기본값을 바꾸고 jar만 바꿔 끼우면                                         | 어노테이션이 든 라이브러리를 만들 때(2-3의 "선언 쪽에 산다") | JLS 13장(바이너리 호환성)                                                            |
| Spring이 메타 어노테이션을 찾고 합치는 법(`MergedAnnotations`)            | `@AliasFor`로 합성 어노테이션을 만들 때                      | Spring 문서 "Annotation Programming Model"                                           |
| 리플렉션의 성능                                                           | 어노테이션을 읽는 코드가 프로파일에 보일 때                  | [배치가 느릴 때 노트](../profiling/concept.md), 5-2의 캐시                           |

다음: [Spring 기초](../spring-fundamentals/concept.md)의 3절(⑧ 프록시)과 6절(어노테이션 지도)을 이 장의 5 · 6절을 옆에 두고 다시 읽는다. "`@Service`가 곧 `@Component`"가 자바가 아니라 Spring의 규칙이라는 것이 보인다.

[기초 목차](README.md)
