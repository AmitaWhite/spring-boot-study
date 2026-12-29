# 12. 어노테이션 — 붙이면 누가, 언제 읽나

`@Transactional`을 붙이면 트랜잭션이 걸리고, `@Component`를 붙이면 빈이 된다. 그러면 직접 만든 `@Audit`을 메서드에 붙이면 무슨 일이 일어날까.
이 장은 먼저 **어노테이션이 무엇인지, "어노테이션이 먹었다"고 말하려면 무엇이 갖춰져야 하는지**를 세운다(1절). 그다음 그 조건을 하나씩 직접 깨 본다. 선언하는 법(2절), 어디까지 살아남나(3절), 어디에 붙이나(4절), 읽으면 무엇이 돌아오나(5절), 물려받나 · 여러 번 붙이나(6절).

> 이 문서가 받쳐 주는 노트: [Spring 기초](../spring-fundamentals/concept.md) 3절(⑧ 프록시) · 6절(어노테이션 지도), [트랜잭션](../transactions/concept.md#8-spring-transactional은-어떻게-동작하나--프록시) 8절(`@Transactional`과 프록시), [캐시](../cache/concept.md#3-cacheable이-안-걸리는-호출) 3절(`@Cacheable`이 안 걸리는 호출), [예외가 HTTP 응답이 될 때](../error-response/concept.md#3-valid-실패--본문--경로-변수--validated) 3절(`@Valid`), [MyBatis](../mybatis/concept.md)(매퍼 인터페이스).
>
> 먼저 보면 좋은 것: [03. JVM](03-jvm.md#1-java-에서-실행까지) 1절(`.java` → `.class` → JVM, **가장 중요**). 2절(`javap`로 클래스 파일 열기)은 이 장의 `javap`에서 막히면 본다.
>
> 읽는 데 50분쯤 걸린다(3절의 "직접 해 보기"까지 하면 +15분). **예측 질문이 나오면 답을 펼치기 전에 먼저 적는다.**

## 목차

1. [어노테이션이란 무엇인가 — 메모와 읽는 쪽](#1-어노테이션이란-무엇인가--메모와-읽는-쪽)
2. [선언하기 — `@interface`와 요소 규칙](#2-선언하기--interface와-요소-규칙)
3. [보존 정책 — 어디까지 살아남나](#3-보존-정책--어디까지-살아남나)
4. [`@Target` — 어디에 붙일 수 있나](#4-target--어디에-붙일-수-있나)
5. [`getAnnotation`이 돌려주는 객체의 정체](#5-getannotation이-돌려주는-객체의-정체)
6. [물려받기와 반복 — `@Inherited` · `@Repeatable`](#6-물려받기와-반복--inherited--repeatable)
7. [다 했다면](#7-다-했다면)

실험은 `src/main/java/com/example/demo/notes/basics/AnnotationDemo.java` 하나이고, 인자가 절 번호다. 순수 자바라 서버도 Docker도 띄우지 않는다. 레포 루트(클론한 폴더, `build.gradle`이 있는 곳)에서 돌린다.

예제는 절마다 그 절에서 쓸 작은 어노테이션을 새로 만든다. 1절 `@Audit`, 2절 요소 셋짜리 `@Log`, 3절 보존 정책만 다른 빈 어노테이션 넷, 5절 `@Label`, 6절 `@Audited` · `@Schedule`이다. 모두 `AnnotationDemo` 안의 중첩 타입이다. 컴파일 실험의 조각(P, A ~ G, M · N · Q · O)은 javac에 문자열로 넘기는 짧은 소스라 레포에 클래스로는 없다.

```bash
# AnnotationDemo.java · main() — -Pargs=절 번호, runMain은 build.gradle
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.AnnotationDemo \
  -Pargs=1
```

컴파일이 되는지 묻는 실험(1 · 2 · 4 · 6절)은 `javac`를 코드 안에서 불러(`javax.tools.JavaCompiler`) 결과만 찍는다. [08장 3절 체크 예외와 언체크 예외](08-exceptions.md#3-체크-예외와-언체크-예외--컴파일러가-강제하느냐)와 같은 방식이다. 조각마다 따로 컴파일하고, 출력의 "n번 줄"은 그 조각의 첫 줄을 1번으로 센 번호다. 노트의 조각에 `// n번 줄`을 달아 두었다. 조각을 옮긴 코드 블록 첫 줄의 파일 주석(`// AnnotationDemo.java · …`)은 조각에 들어 있지 않으니 줄 번호에 세지 않는다.

> 측정: MacBook Pro 2018 · macOS 15 · JDK 21(21.0.10, Amazon Corretto) · Spring Boot 3.5.15. 2026-12-25. 절마다 세 번 돌렸고 세 번 출력이 같았다. 이 레포의 Gradle은 JDK 17로 떠도 컴파일 · 실행은 toolchain의 JDK 21로 한다. 첫 실행에는 컴파일 안내(`Note: …`)가 먼저 찍힐 수 있다(javac가 `@Deprecated`를 읽은 흔적이다. [3-3 셋을 누가 쓰나](#3-3-셋을-누가-쓰나)에서 다시 본다). `javap`도 JDK 21 것이다. 초안을 검토자 셋(초보 독자, 사실 · 실험, 실무)이 읽고 지적한 것을 반영했다.

---

## 1. 어노테이션이란 무엇인가 — 메모와 읽는 쪽

### 1-1. 붙이기만 하면

어노테이션(annotation)은 클래스 · 메서드 · 필드 같은 코드 조각에 붙이는 **꼬리표**다([JLS 9.7](https://docs.oracle.com/javase/specs/jls/se21/html/jls-9.html#jls-9.7)). `@이름(값)` 모양이다. 실험의 `@Audit`은 이렇게 선언하고 붙였다(선언 문법은 [2절 선언하기](#2-선언하기--interface와-요소-규칙)).

```java
// AnnotationDemo.java · Audit · OrderService (본문은 한 줄로 줄임)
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
// AnnotationDemo.java · callWithReader()
static void callWithReader(Object target, String name) throws Exception {
    Method m = target.getClass().getMethod(name);
    Audit audit = m.getAnnotation(Audit.class);   // 없으면 null
    if (audit != null) {
        System.out.println("    [감사] " + audit.value() + " 시작");
    }
    m.invoke(target);
    if (audit != null) {
        System.out.println("    [감사] " + audit.value() + " 끝");
    }
}
```

**예측**: (1)에서 `service.place()`를 부르면 `[감사]` 줄이 찍힐까? (2)에서 `place`와 `cancel`은 각각 `[감사]` 줄이 몇 줄씩 찍힐까?
힌트: `@Audit`의 선언에는 "무엇을 하라"는 코드가 한 줄도 없다.

```bash
# AnnotationDemo.java · main() → section1()
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.AnnotationDemo \
  -Pargs=1
```

출력의 `## (1)` · `## (2)`는 위의 (1) · (2) 부르기에 맞춘 소제목이다. 이 장에서 "같은 실행의 (3)"이라고 하면 이 번호를 가리킨다. 두 칸 들여 쓴 줄(`service.place()`)은 데모가 지금 무엇을 부르는지 적은 이름표이고, 네 칸 들여 쓴 줄은 그 호출 안에서 찍힌 것이다.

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

`@Transactional`도 같다. 트랜잭션 코드는 그 안에 없고, Spring이 메모를 읽고 메서드 앞뒤에 끼워 넣는다([트랜잭션 8-1 진짜 객체 대신 "대리인"이 주입된다](../transactions/concept.md#8-1-진짜-객체-대신-대리인이-주입된다)). `callWithReader`는 그 일의 아주 작은 흉내다.

### 1-2. 읽는 쪽 셋

그러면 누가 메모를 읽나. 읽는 쪽은 셋이고, **읽는 시점**이 다르다.

| 읽는 쪽             | 언제 읽나                          | 예                                                       | 하는 일                     |
| ------------------- | ---------------------------------- | -------------------------------------------------------- | --------------------------- |
| 컴파일러(`javac`)   | 컴파일 중                          | `@Override` · `@FunctionalInterface`                     | 어기면 컴파일 에러          |
| 어노테이션 프로세서 | 컴파일 중(javac에 끼우는 플러그인) | QueryDSL · MapStruct, Lombok의 `@Getter`                 | 코드를 만들어 넣는다        |
| 실행 중에 읽는 쪽   | 프로그램이 도는 중                 | `@Component` · `@Transactional` · `@NotNull` · `@Entity` | 빈 등록, 프록시, 검증, 매핑 |

- **리플렉션**(reflection)은 실행 중에 클래스 · 메서드 · 어노테이션을 객체로 꺼내 보는 자바 기능이다([`java.lang.reflect` 패키지 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/reflect/package-summary.html)). `getMethod` · `getAnnotation`이 그것이고, `callWithReader`가 셋째 줄의 작은 예다. Spring의 컴포넌트 스캔은 클래스 파일을 직접 읽지만, 그때도 "실행 중에 보이는 칸"([3절 보존 정책](#3-보존-정책--어디까지-살아남나)의 `RUNTIME`)만 본다([Spring 6.2.19 `MergedAnnotationReadingVisitor`](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-core/src/main/java/org/springframework/core/type/classreading/MergedAnnotationReadingVisitor.java#L130)).
- 표준 어노테이션 프로세서는 **새 파일**을 만든다([JDK 21 `Filer` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.compiler/javax/annotation/processing/Filer.html), QueryDSL의 Q클래스, MapStruct의 매퍼 구현). 이미 있는 클래스를 고치는 Lombok은 특수한 경우다.

첫째 줄도 직접 본다. `@Override`는 "이 메서드는 부모의 메서드를 덮어쓴다"는 메모이고, 컴파일러가 읽어서 확인한다([JDK 21 `Override` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/Override.html)). `toString`을 `tostring`으로 잘못 쓴 조각을 컴파일했다(같은 실행의 (3)).

```java
// AnnotationDemo.java · section1() — compile("P", …)에 넘긴 조각
class P {
    @Override                                    // 2번 줄
    public String tostring() { return "P"; }
}
```

출력의 `[P]`는 조각 이름이다. 실패하면 그 아래에 javac 에러를 `n번 줄: 메시지`(영어 그대로)로 하나씩 찍는다. 경고는 찍지 않는다.

```text
## (3) 컴파일러가 읽는 어노테이션 — @Override
  [P] 컴파일 실패
      2번 줄: method does not override or implement a method from a supertype
```

`@Override`를 빼면 조용히 컴파일되고 아무도 안 부르는 `tostring()`이 하나 늘 뿐이다. 메모 한 줄이 오타를 컴파일 에러로 바꿨다. 여러 메서드에 반복되는 일(트랜잭션 · 로그 · 검증)을 본문 밖의 짧은 선언으로 빼는 것이 어노테이션의 쓸모다.

### 1-3. "어노테이션이 먹었다"고 말할 수 있을 때

실무에서 "어노테이션이 안 먹는다"는 말을 자주 듣는다. 1-1(메모를 읽는 쪽이 있어야 일이 일어난다) · 1-2(읽는 쪽마다 읽는 시점이 다르다)를 거꾸로 읽으면, **먹었다**고 말하려면 세 가지가 다 맞아야 한다.

| 조건                                           | 묻는 것                                         | 깨지면                                        | 이 장   |
| ---------------------------------------------- | ----------------------------------------------- | --------------------------------------------- | ------- |
| ① 읽는 쪽이 있고, **호출이 그 쪽을 거친다**    | 읽고 행동하는 코드가 어디 있나, 호출이 지나가나 | 1-1의 (1), 5-2의 `this.` 호출. 아무 일도 없다 | 1 · 5절 |
| ② 읽는 쪽이 보는 시점까지 살아 있다(보존 정책) | 컴파일 중에 읽나, 실행 중에 읽나                | 실행 중에 `null`                              | 3절     |
| ③ 붙인 자리가 읽는 쪽이 찾는 자리다            | 클래스냐 메서드냐, 부모냐 자식이냐              | 컴파일 에러, 또는 읽는 쪽이 다른 곳을 본다    | 4 · 6절 |

Spring에서 조건 ①이 깨지는 가장 흔한 모양은 셋이다. 같은 클래스 안에서 `this.`로 부를 때, `new`로 직접 만든 객체를 부를 때, 빈이 아닌 객체를 부를 때. 셋 다 Spring이 세운 대리인(프록시. [5-2 프록시를 직접 만든다](#5-2-프록시를-직접-만든다--호출-가로채기)에서 직접 만들어 본다)을 거치지 않는다([Spring 6.2.19 트랜잭션 문서 원본 `@Transactional` 절의 NOTE](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/data-access/transaction/declarative/annotations.adoc)).

이 장의 절마다 머리에 "조건 ②" 같은 표시를 단다. 어노테이션이 안 먹으면 ① → ② → ③ 순서로 의심한다.

### 1-4. 선언에서 읽기까지 — 단계

어노테이션 하나가 만들어지고 읽히기까지의 길이다. 조건 ②가 어디서 갈리는지 같이 적었다.

```text
 1단계 선언       @interface Audit { String value(); }
                   └ @Retention(어디까지 남나) · @Target(어디에 붙나)
     │
 2단계 붙이기     @Audit("주문") public void place()
     │
     │ javac ── 컴파일러 · 어노테이션 프로세서가 여기서 읽는다
     │          · @Target에 없는 자리면 컴파일 에러(4절)
     ▼          · 보존 정책 SOURCE는 여기서 버려진다(3절)
 3단계 클래스 파일 OrderService의 .class 안에 "Audit(value=주문)"이 적힌다
     │
     │ 클래스 로더 ── .class를 읽어 JVM 메모리에 올린다
     ▼          · 보존 정책 CLASS는 적혀 있어도 getAnnotation에 안 보인다
 4단계 실행 중    m.getAnnotation(Audit.class) → 값을 담은 객체(5절)
     │
 5단계 행동       읽는 쪽(Spring · callWithReader)이 그 값을 보고 일한다
```

[03장 1절 `.java`에서 실행까지](03-jvm.md#1-java-에서-실행까지)의 `.java → .class → JVM` 그림에 어노테이션을 얹은 것이다. 2절부터 이 단계를 하나씩 직접 깬다.

---

## 2. 선언하기 — `@interface`와 요소 규칙

> 1-4의 1단계 선언 · 2단계 붙이기. 여기서 틀리면 컴파일이 안 된다.

어노테이션은 `@interface`로 선언한다. 2절의 실험은 요소 셋짜리 `@Log`를 쓴다.

```java
// AnnotationDemo.java · Log
@Retention(RUNTIME)
@interface Log {
    String value() default "";
    int level() default 1;
    String[] tags() default {};
}
```

- 안의 `value()` · `level()` · `tags()`를 **요소**(element)라 부른다. 매개변수 없는 메서드 모양이고, 붙이는 쪽이 `@Log(level = 2)`처럼 값을 넣는다.
- `default`가 있으면 붙일 때 빼도 된다. 없으면 반드시 넣어야 한다([JLS 9.7.1](https://docs.oracle.com/javase/specs/jls/se21/html/jls-9.html#jls-9.7.1)).
- `@Retention` · `@Target`처럼 **어노테이션 선언에 붙이는 어노테이션**을 메타 어노테이션(meta-annotation)이라 부른다. 3절(`@Retention`) · 4절(`@Target`) · 6절(`@Inherited` · `@Repeatable`)의 주제다. 하나 더 있는 `@Documented`는 "javadoc에 이 어노테이션을 보여 준다"는 뜻뿐이라([JDK 21 `Documented` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/annotation/Documented.html)) 이 장에서는 다루지 않는다.

`@interface`는 이름처럼 **인터페이스**다. 컴파일한 클래스 파일을 `javap`로 열면 보인다(`javap` 사용법은 [03장 2절 바이트코드 직접 보기](03-jvm.md#2-바이트코드-직접-보기)).

```bash
# 컴파일한 뒤 AnnotationDemo.java의 Log를 javap(JDK 도구)로 연다
./gradlew -q compileJava
javap -v -p -cp build/classes/java/main \
  'com.example.demo.notes.basics.AnnotationDemo$Log'
```

(`$`는 중첩 클래스의 파일 이름에 붙는 기호이고, 작은따옴표는 셸이 `$Log`를 변수로 읽지 않게 한다. fish · zsh 같다.)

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

(첫 줄은 한 줄인데 지면 때문에 접었다. `#13` 같은 번호는 클래스 파일 안 상수 표의 칸 번호라 코드가 바뀌면 달라진다. `major version: 65`는 Java 21로 컴파일했다는 뜻이다([JVMS 4.1](https://docs.oracle.com/javase/specs/jvms/se21/html/jvms-4.html#jvms-4.1) 표 4.1-A).)

`java.lang.annotation.Annotation`을 상속한 인터페이스이고, `ACC_ANNOTATION` 표시가 붙었다. 요소는 추상 메서드다. `level()` 옆의 `AnnotationDefault`는 기본값 `1`이 어노테이션 선언 쪽 클래스 파일에 적혀 있다는 표시다. [2-3 안 쓴 요소의 값은 어디에 있나](#2-3-안-쓴-요소의-값은-어디에-있나)에서 다시 본다.

### 2-1. 요소에 쓸 수 있는 타입

요소의 타입은 아무것이나 되지 않는다. 다섯 조각을 따로 컴파일했다.

```java
// AnnotationDemo.java · section2() — compile()에 넘긴 조각 A ~ E
@interface A {                           // 조각 A
    Integer level();                     // 2번 줄
}

import java.util.List;                   // 조각 B
@interface B {
    List<String> tags();                 // 3번 줄
}

@interface C {                           // 조각 C
    int[][] grid();                      // 2번 줄
}

@interface D {                           // 조각 D
    String name() default null;          // 2번 줄
}

@interface E {                           // 조각 E
    String[] tags() default {};
    Class<?> type() default Object.class;
}
```

**예측**: A ~ E 중 컴파일되는 것은? `Integer`는 `int`와 거의 같고, `List<String>`은 `String[]`과 거의 같은데 둘 다 될까?
힌트: 붙인 값은 1-4의 3단계에서 **클래스 파일에 적혀야** 한다. 클래스 파일에 적을 수 있는 값의 종류는 정해져 있다. 숫자 같은 기본형 값 · 문자열 · 클래스(`Object.class`) · enum 상수 · 다른 어노테이션, 그리고 이것들의 배열이다.

```bash
# AnnotationDemo.java · main() → section2()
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

- **E만 된다.** 요소에 쓸 수 있는 타입은 기본형(`int` · `long` · `boolean` …), `String`, `Class`, enum, 다른 어노테이션, 그리고 이것들의 **1차원** 배열이다([JLS 9.6.1](https://docs.oracle.com/javase/specs/jls/se21/html/jls-9.html#jls-9.6.1)). 힌트의 "클래스 파일에 적을 수 있는 값"([JVMS 4.7.16.1](https://docs.oracle.com/javase/specs/jvms/se21/html/jvms-4.html#jvms-4.7.16.1)의 `element_value`)과 같은 목록이다.
- `Integer` · `List`는 그 목록에 없다. 2차원 배열 `int[][]`도 안 된다.
- **`null`은 기본값이 될 수 없다.** 메시지가 "상수식이어야 한다"다([JLS 9.7.1](https://docs.oracle.com/javase/specs/jls/se21/html/jls-9.html#jls-9.7.1): `String` 요소의 값은 상수식이고 `null`이 아니어야 한다). 그래서 "값 없음"은 `""`, `{}` 같은 빈 값으로 나타내고, 읽는 쪽이 "빈 문자열이면 안 쓴 것"으로 해석한다. `@Log`의 `value() default ""`와 `tags() default {}`가 그 모양이다.

### 2-2. 쓰는 쪽의 축약 — `value`와 배열 하나

붙이는 쪽에도 규칙이 있다. 요소 이름이 `value`면 이름을 뺄 수 있다. 다만 언제나 되는 것은 아니다. 조각 둘을 컴파일했다(같은 실행의 (2)).

```java
// AnnotationDemo.java · section2() — compile("F", …)에 넘긴 조각
@interface F {
    String value();
    int level() default 1;
}
@F("x") class F1 {}                      // 5번 줄
@F(value = "x", level = 2) class F2 {}   // 6번 줄
@F("x", level = 2) class F3 {}           // 7번 줄
```

```java
// AnnotationDemo.java · section2() — compile("G", …)에 넘긴 조각
@interface G {
    String name();
    int level();
}
@G(name = "x") class G1 {}               // 5번 줄
```

```text
## (2) 쓰는 쪽 — 이름을 빼도 되나
  [F] 컴파일 실패
      7번 줄: annotation values must be of the form 'name=value'
      7번 줄: annotation @F is missing a default value for the element 'value'
  [G] 컴파일 실패
      5번 줄: annotation @G is missing a default value for the element 'level'
```

- **F3(7번 줄)만 틀렸다.** 이름을 빼는 축약은 **`value` 하나만 넣을 때**만 된다([JLS 9.7.3](https://docs.oracle.com/javase/specs/jls/se21/html/jls-9.html#jls-9.7.3)). 다른 요소와 같이 쓰면 `value = "x"`로 이름을 다 써야 한다. 에러가 둘인 것은 컴파일러가 이름 없는 `"x"`를 받아들이지 못해 `value`가 빠진 것으로도 본 것으로 보인다.
- **G1은 `level`이 빠져서 안 된다.** `default`가 없는 요소는 반드시 넣는다.
- 배열 요소에 값이 하나면 `{}`를 뺄 수 있다([JLS 9.7.1](https://docs.oracle.com/javase/specs/jls/se21/html/jls-9.html#jls-9.7.1)). `@Log(tags = "pay")`는 `@Log(tags = {"pay"})`와 같다. Spring의 `@RequestMapping("/posts")`는 두 축약을 한꺼번에 쓴 것이다. `value()`의 타입이 `String[]`이라서다([Spring 6.2 `RequestMapping` 문서](https://docs.spring.io/spring-framework/docs/6.2.x/javadoc-api/org/springframework/web/bind/annotation/RequestMapping.html#value()), 조합은 [Spring 기초 6절 어노테이션 지도](../spring-fundamentals/concept.md#6-어노테이션-지도--무엇--무엇--무엇)).

### 2-3. 안 쓴 요소의 값은 어디에 있나

`@Log`를 `LogUse` 클래스의 메서드 a ~ d에 네 모양으로 붙이고 실행 중에 값을 읽었다(같은 실행의 (3)).

```java
// AnnotationDemo.java · LogUse (메서드마다 한 줄로 줄임)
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
힌트: 2절 첫 `javap`에서 `level()` 옆에 무엇이 있었나.

```bash
# 위 LogUse의 클래스 파일을 연다 (compileJava 뒤)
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

**붙인 자리에는 직접 쓴 값만 적힌다.** `d()`에는 이름만 있고 값이 하나도 없다. `b()`에도 `tags`가 없다. **기본값은 어노테이션 선언 쪽 클래스 파일(`AnnotationDefault`)에 산다**([JVMS 4.7.22](https://docs.oracle.com/javase/specs/jvms/se21/html/jvms-4.html#jvms-4.7.22)). 실행 중에 읽을 때 둘을 합치고, 합친 표를 `getAnnotation`이 돌려주는 객체가 들고 있다(그 객체의 정체는 [5절](#5-getannotation이-돌려주는-객체의-정체)). 위의 `level=1 tags=[]`가 그 결과다.

그래서 여러 서비스가 함께 쓰는 공통 라이브러리가 어노테이션의 기본값을 바꾸면, 쓰는 쪽은 다시 컴파일하지 않아도 jar만 바뀌면 새 기본값을 읽는다(검토 중 따로 확인했다. 명세도 기본값은 읽을 때 적용된다고 적는다: [JLS 9.6.2](https://docs.oracle.com/javase/specs/jls/se21/html/jls-9.html#jls-9.6.2)). 버전을 올렸더니 동작이 바뀌었다면 기본값도 의심한다.

---

## 3. 보존 정책 — 어디까지 살아남나

> 1-3의 조건 ② 살아 있다. 1-4 그림의 2단계 붙이기 → 3단계 클래스 파일 → 4단계 실행 중에서 어디까지 가나.

`@Retention`은 어노테이션이 **어디까지 남는지**를 정한다. 이것을 보존 정책(retention policy)이라 부른다. 값은 셋이다([JDK 21 `RetentionPolicy` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/annotation/RetentionPolicy.html)).

| 값        | 뜻                                                       |
| --------- | -------------------------------------------------------- |
| `SOURCE`  | 소스 코드에만. 컴파일하면 버려진다                       |
| `CLASS`   | 클래스 파일까지. 리플렉션(`getAnnotation`)에는 안 보인다 |
| `RUNTIME` | 실행 중까지. 리플렉션으로 읽을 수 있다                   |

### 3-1. 넷을 붙이고 실행 중에 묻는다

모양이 똑같은 빈 어노테이션 넷을 만들었다. 셋은 보존 정책만 다르고, 넷째는 `@Retention`을 **아예 안 썼다.** 넷을 한 클래스에 붙였다.

```java
// AnnotationDemo.java · InSource ~ NoRetention · Shop (한 줄씩으로 줄임)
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
# AnnotationDemo.java · main() → section3()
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
- **`@Retention`을 안 쓰면 `CLASS`다**([JLS 9.6.4.2](https://docs.oracle.com/javase/specs/jls/se21/html/jls-9.html#jls-9.6.4.2)). 그래서 `NoRetention`도 `null`이다. 직접 만든 어노테이션을 리플렉션으로 읽는데 `null`이 나오면 **가장 먼저 볼 곳**이 여기다. 컴파일 에러도 경고도 없이 조용히 `null`이 나온다.

**직접 해 보기** — 1-1의 `@Audit`을 고쳐 본다. `AnnotationDemo.java`에서 `@interface Audit`을 찾으면 바로 위에 `@Retention(RUNTIME)` 줄이 있다.

1. 그 줄을 지우고 `-Pargs=1`을 다시 돌린다. **예측**: (2)의 `[감사]` 줄은 어떻게 될까? 컴파일 에러가 날까?
2. 지운 줄을 되살린다. 이번에는 `@Audit`에 요소 `int level() default 1;`을 더하고, `callWithReader`의 "시작" 줄이 `level`도 찍게 고쳐서(`+ " level=" + audit.level()`) 다시 돌린다.
3. 다 했으면 `git checkout -- src/main/java/com/example/demo/notes/basics/AnnotationDemo.java`로 원래대로 되돌린다.

<details>
<summary>답 펼치기</summary>

1번: 컴파일은 그대로 되고, (2)에서 `[감사]` 줄이 **모두 사라진다**.

```text
## (2) 읽는 쪽(callWithReader)을 거쳐 부른다
  callWithReader(service, "place")
    place() 본문
  callWithReader(service, "cancel")
    cancel() 본문
```

2번: `@Audit("주문")`은 그대로 두었으니 `level`은 기본값 1로 읽힌다.

```text
  callWithReader(service, "place")
    [감사] 주문 시작 level=1
    place() 본문
    [감사] 주문 끝
```

</details>

### 3-2. 클래스 파일에는 무엇이 남았나

`CLASS`와 `SOURCE`는 둘 다 `null`이었다. 차이는 클래스 파일에 있다.

```bash
# 위 Shop의 클래스 파일을 연다 (compileJava 뒤)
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

(출력 뒤쪽. 2-3의 `javap`처럼 메서드에 붙은 것은 그 메서드 아래에 나온다.)

| 보존 정책       | 클래스 파일                          | 실행 중 `getAnnotation` |
| --------------- | ------------------------------------ | ----------------------- |
| `SOURCE`        | 없다                                 | `null`                  |
| `CLASS`(기본값) | `RuntimeInvisibleAnnotations`에 있다 | `null`                  |
| `RUNTIME`       | `RuntimeVisibleAnnotations`에 있다   | 객체                    |

`RuntimeInvisible`은 이름 그대로 "적혀는 있지만 리플렉션에는 안 보인다"다([JVMS 4.7.17](https://docs.oracle.com/javase/specs/jvms/se21/html/jvms-4.html#jvms-4.7.17)).

### 3-3. 셋을 누가 쓰나

보존 정책은 읽는 쪽과 **포함 관계**다. `SOURCE`는 컴파일러 · 프로세서만 읽을 수 있고, `RUNTIME`은 컴파일러도 리플렉션도 읽을 수 있다. 아래 예의 보존 정책은 이 레포의 JDK 21과 의존성 jar를 `javap -v`로 열어 확인했다.

| 보존 정책 | 읽을 수 있는 쪽                     | 예                                                                                         |
| --------- | ----------------------------------- | ------------------------------------------------------------------------------------------ |
| `SOURCE`  | 컴파일러 · 어노테이션 프로세서      | `@Override` · `@SuppressWarnings`                                                          |
| `CLASS`   | 여기에 더해 클래스 파일을 읽는 도구 | Error Prone의 `@CanIgnoreReturnValue`                                                      |
| `RUNTIME` | 여기에 더해 실행 중 리플렉션        | `@Deprecated` · `@FunctionalInterface`, Spring `@Component` · `@Transactional`, `@NotNull` |

`CLASS`는 정적 분석 도구용 라이브러리 어노테이션 정도에서 본다. 직접 만든 것이 `CLASS`면 대개 `@Retention`을 깜빡한 결과다. `@Deprecated`는 `RUNTIME`이지만 javac도 읽는다. 첫 실행에 찍히는 `Note: Some input files use or override a deprecated API.`가 javac가 `@Deprecated`를 읽은 흔적이다.

**직접 만든 어노테이션을 Spring에서 읽게 하려면 `@Retention(RUNTIME)`을 반드시 쓴다.** 빠뜨리면 Spring에서 증상이 셋이다(검토 중 따로 확인했다. 실험은 [실무: 내 어노테이션이 안 먹을 때 4절](../annotation-aop/concept.md#4-살아-있나--retention을-깜빡하면)). `getAnnotation`이 `null`, 내 스테레오타입(`@Component`를 붙인 내 어노테이션)을 붙인 클래스가 빈이 안 됨, AOP `@annotation(…)` 어드바이스는 **도는데** 그 안에서 꺼내면 `null`. 마지막 것은 "도니까 괜찮다"는 착각을 부른다.

---

## 4. `@Target` — 어디에 붙일 수 있나

> 1-3의 조건 ③ 자리. 1-4 그림의 2단계 붙이기를 컴파일러가 검사한다.

`@Target`은 어노테이션을 **붙일 수 있는 자리**를 정한다. 자리의 종류는 `ElementType` enum에 있다([JDK 21 `ElementType` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/annotation/ElementType.html)). 1년 차가 자주 보는 것은 다섯이다.

| `ElementType` | 붙는 곳                    | 예                               |
| ------------- | -------------------------- | -------------------------------- |
| `TYPE`        | 클래스 · 인터페이스 · enum | `@Component` · `@Entity`         |
| `FIELD`       | 필드                       | `@Column` · `@Autowired`         |
| `METHOD`      | 메서드                     | `@GetMapping` · `@Transactional` |
| `PARAMETER`   | 메서드 · 생성자의 매개변수 | `@RequestParam` · `@Valid`       |
| `TYPE_USE`    | 타입이 쓰이는 곳           | `List<@NotBlank String>`         |

여러 자리를 허락하려면 배열로 쓴다. `@Transactional`은 `@Target({TYPE, METHOD})`다([Spring 6.2 `Transactional` 문서](https://docs.spring.io/spring-framework/docs/6.2.x/javadoc-api/org/springframework/transaction/annotation/Transactional.html)). 나머지 자리(생성자 · 지역 변수 · 패키지 등)와 `TYPE_USE`의 자세한 이야기는 "지금은 건너뛰어도 되는 것" 표에 두었다.

메서드에만 붙게 한 어노테이션 `@OnMethod`(조각 M)와, `@Target`을 **아예 안 쓴** 어노테이션 `@Any`(조각 N · Q · O)를 여러 자리에 붙여 컴파일했다. 조각 이름은 그 조각 안의 클래스 이름이고, 출력의 `[M]` 같은 이름표가 이것이다.

```java
// AnnotationDemo.java · section4() — compile("M", …)에 넘긴 조각
import java.lang.annotation.*;
@Target(ElementType.METHOD)
@interface OnMethod {}

@OnMethod                         // 5번 줄 — 클래스
class M {
    @OnMethod String name;        // 7번 줄 — 필드
    @OnMethod void run() {}       // 8번 줄 — 메서드
}
```

```java
// AnnotationDemo.java · section4() — compile("N", …)에 넘긴 조각
import java.util.List;
@interface Any {}

@Any                                         // 클래스
class N {
    @Any String name;                        // 필드
    @Any N(@Any int n) {}                    // 생성자, 매개변수
    @Any void run() { @Any int local = 0; }  // 메서드, 지역 변수
}
```

```java
// AnnotationDemo.java · section4() — compile("Q", …)에 넘긴 조각
@interface Any {}
class Q<@Any T> {}                // 2번 줄 — 타입 매개변수
```

```java
// AnnotationDemo.java · section4() — compile("O", …)에 넘긴 조각
import java.util.List;
@interface Any {}

class O {
    List<@Any String> names;      // 5번 줄 — 타입 인자 안
}
```

**예측**: M에서 에러가 나는 줄은? `@Target`을 안 쓴 `@Any`는 "아무 데나 다 붙는다"와 "어디에도 안 붙는다" 중 어느 쪽에 가까울까? N · Q · O는 각각 컴파일될까?
힌트: O의 `String`은 무언가를 **선언**하는 자리가 아니다.

```bash
# AnnotationDemo.java · main() → section4()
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

## (2) @Target을 안 쓴 어노테이션은 어디에 붙나
  [N] 컴파일 성공
  [Q] 컴파일 성공
  [O] 컴파일 실패
      5번 줄: annotation @Any not applicable in this type context
```

</details>

- **M은 클래스(5번 줄)와 필드(7번 줄)가 컴파일 에러다.** 메서드(8번 줄)는 된다. `@Target`은 컴파일러가 읽으니 실행하기도 전에 막힌다. 조용히 `null`이 되는 3절보다 알아채기 쉽다.
- **N · Q는 된다.** `@Target`을 안 쓰면 클래스 · 필드 · 생성자 · 매개변수 · 메서드 · 지역 변수 · 타입 매개변수처럼 무언가를 **선언하는** 자리에는 다 붙는다.
- **O는 안 된다.** `List<@Any String>`의 `String`은 **타입을 쓰는** 자리(type context)다. `@Target`을 안 쓰면 선언 자리에는 다 붙고 타입 자리에는 하나도 안 붙는다([JLS 9.6.4.1](https://docs.oracle.com/javase/specs/jls/se21/html/jls-9.html#jls-9.6.4.1)).
- **Q는 JDK 버전에 따라 다르다.** 같은 Q를 JDK 17의 javac로 컴파일하면 O와 같은 `not applicable in this type context`로 막힌다. JDK 21은 명세대로 받아 준다(JDK 21 이전 javac의 버그였다: [JDK 21 릴리스 노트 JDK-8303784](https://www.oracle.com/java/technologies/javase/21-relnote-issues.html#JDK-8303784)). 이 레포는 toolchain 21로 컴파일하므로 위 출력이 나온다.

다 붙으니 엉뚱한 자리에 붙여도 M처럼 막아 주지 않는다. 직접 만든 어노테이션에는 `@Target`을 쓴다.

---

## 5. `getAnnotation`이 돌려주는 객체의 정체

> 1-4 그림의 4단계 실행 중. `getAnnotation`이 돌려준 "값을 담은 객체"는 무엇인가.

2절에서 `@interface`는 인터페이스였다. 그런데 1-1의 `m.getAnnotation(Audit.class)`는 객체를 돌려줬고, `audit.value()`를 부르면 값이 나왔다. 인터페이스는 `new`할 수 없다. 그러면 그 객체의 클래스는 무엇일까.

5절의 실험은 요소 둘짜리 `@Label`을 클래스에 붙였다.

```java
// AnnotationDemo.java · Label · P1 · P3, 아래 두 줄은 section5() · 일부
@Retention(RUNTIME)
public @interface Label {
    String value();
    String[] tags() default {};
}

@Label(value = "a", tags = "x") static class P1 {}
@Label("b")                     static class P3 {}

Label a = P1.class.getAnnotation(Label.class);
Label c = P3.class.getAnnotation(Label.class);
```

### 5-1. 돌려받은 객체의 클래스

**예측**: `a.getClass().getName()`은 무엇을 찍을까?
(가) `…AnnotationDemo$Label` (나) `java.lang.annotation.Annotation` (다) 처음 보는 이름

```bash
# AnnotationDemo.java · main() → section5()
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.AnnotationDemo \
  -Pargs=5
```

출력은 물은 식을 한 줄 찍고, 그 아래 `→` 줄에 그 값을 찍는다(6절도 같다).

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

- **(다)다.** (가)와 (나)는 둘 다 인터페이스라 객체의 클래스가 될 수 없다. `jdk.proxy2.$Proxy1`은 JDK가 **실행 중에 만든** 클래스이고, `Label`을 구현했다(`getInterfaces()`). 실행 중에 인터페이스 구현 클래스를 만들어 내는 이 JDK 기능을 **동적 프록시**(dynamic proxy, `java.lang.reflect.Proxy`)라 부른다([JDK 21 `Proxy` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/reflect/Proxy.html)).
- 프록시의 메서드 호출은 모두 **호출 처리기**(`InvocationHandler`) 하나로 간다. 어노테이션의 처리기(`AnnotationInvocationHandler`, JDK 내부)가 `요소 이름 → 값` 표를 들고 있다가 `a.value()`에 `"a"`를 꺼내 준다. 2-3에서 본 "합친 표"(붙인 값 + 선언 쪽 기본값)가 이것이다.
- 프록시 이름과 `toString` 모양은 **JDK 버전마다 다르다**(문서도 둘 다 구현마다 다르다고 적는다: [JDK 21 `Annotation` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/annotation/Annotation.html#toString())). JDK 17은 `Outer$Label`처럼 `$`로 찍고, JDK 8은 따옴표 없이 찍고 프록시도 `com.sun.proxy.…`였다. 요소 순서도 선언 순서와 다를 수 있다. 이 글자들에 기대는 코드는 짜지 않는다.

### 5-2. 프록시를 직접 만든다 — 호출 가로채기

동적 프록시는 어노테이션 전용이 아니다. 인터페이스만 있으면 누구나 만들 수 있다. 인사하는 인터페이스와 진짜 구현을 두고, 그 앞에 프록시를 세웠다.

```java
// AnnotationDemo.java · Greeter · RealGreeter, 아래는 section5() · 일부
public interface Greeter {
    String hello(String name);
    String helloAll(String... names);
}

static class RealGreeter implements Greeter {
    public String hello(String name) { return "안녕, " + name; }
    public String helloAll(String... names) {
        StringJoiner sj = new StringJoiner(" / ");
        for (String n : names) sj.add(this.hello(n));  // 자기 메서드를 부른다
        return sj.toString();
    }
}

Greeter real = new RealGreeter();
// 처리기: 프록시(proxy)의 어떤 메서드(method)가 어떤 인자(args)로 불렸나
InvocationHandler handler = (proxy, method, args) -> {
    System.out.println("    → 가로챔: " + method.getName()
            + Arrays.deepToString(args));
    Object result = method.invoke(real, args);       // 진짜에게 넘긴다
    System.out.println("    ← 돌려줌: " + result);
    return result;
};
Greeter proxy = (Greeter) Proxy.newProxyInstance(
        Greeter.class.getClassLoader(),   // 프록시 클래스를 올릴 클래스 로더
        new Class<?>[] {Greeter.class},   // 구현할 인터페이스들
        handler);                         // 모든 호출이 갈 처리기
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

Spring의 `@Transactional` · `@Cacheable`이 이 모양이다. 빈 앞에 프록시를 세우고, 처리기가 메서드의 어노테이션을 읽어 일을 끼워 넣는다([Spring 기초 3절 ⑧이 왜 중요한가 — 프록시](../spring-fundamentals/concept.md#이-왜-중요한가--프록시)). Spring Boot는 기본 설정(`proxyTargetClass=true`, [Spring Boot 3.5 AOP 문서](https://docs.spring.io/spring-boot/3.5/reference/features/aop.html))에서 **클래스를 상속한** 프록시(CGLIB, [트랜잭션 8-1 진짜 객체 대신 "대리인"이 주입된다](../transactions/concept.md#8-1-진짜-객체-대신-대리인이-주입된다))를 만들지만 "바깥 호출만 가로챈다"는 같다. 같은 클래스 안의 `this.` 호출에 `@Transactional`이 안 걸리는 것([트랜잭션 8-2 자기 호출](../transactions/concept.md#8-2-자기-호출--프록시를-안-거치면-transactional은-없는-것) · [캐시 3절 `@Cacheable`이 안 걸리는 호출](../cache/concept.md#3-cacheable이-안-걸리는-호출))을 "가로챔 1번"이 Spring 없이 재현했다. 조건 ①이 깨진 모양이다.

MyBatis 매퍼는 JDK 동적 프록시를 그대로 쓴다(검토 중 따로 확인했다. [MyBatis 3.5.19 `MapperProxyFactory`](https://github.com/mybatis/mybatis-3/blob/mybatis-3.5.19/src/main/java/org/apache/ibatis/binding/MapperProxyFactory.java#L48)). `getMapper`가 돌려준 객체는 `jdk.proxy…`이고, 처리기 `MapperProxy`가 인터페이스 메서드의 `@Select`를 읽어 SQL을 돌린다. 구현 클래스 없이 매퍼가 도는 이유다.

---

## 6. 물려받기와 반복 — `@Inherited` · `@Repeatable`

> 1-3의 조건 ③ 자리. 부모에 붙였는데 자식에서 찾으면? 두 번 붙였는데 하나를 찾으면?

### 6-1. `@Inherited` — 클래스와 메서드

`@Inherited`를 어노테이션 선언에 붙이면, 부모 클래스에 붙인 그 어노테이션을 자식 클래스에서도 찾을 수 있다([JDK 21 `Inherited` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/annotation/Inherited.html)). 하나는 `@Inherited`를 붙이고, 하나는 안 붙였다.

```java
// AnnotationDemo.java · Audited · Plain · Base · Child · Marker · Impl(줄임)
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

`getDeclaredAnnotation`은 "그 클래스에 **직접** 붙은 것만" 보는 메서드다([JDK 21 `AnnotatedElement` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/reflect/AnnotatedElement.html)의 directly present · present 정의).

**예측**: 아래 일곱은 각각 객체일까, `null`일까?

- (가) `Child.class.getAnnotation(Audited.class)`
- (나) `Child.class.getDeclaredAnnotation(Audited.class)`
- (다) `Child.class.getAnnotation(Plain.class)`
- (라) `Impl.class.getAnnotation(Audited.class)` — 인터페이스 `Marker`에 `@Audited`가 있다
- (마) `Child.class.getMethod("save")`(재정의함)에 `getAnnotation(Audited.class)`
- (바) `Child.class.getMethod("load")`(재정의 안 함)에 `getAnnotation(Audited.class)`
- (사) `Impl.class.getMethod("run")`(인터페이스 메서드에 붙임)에 `getAnnotation(Audited.class)`

```bash
# AnnotationDemo.java · main() → section6()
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

- (가) **보인다.** `getAnnotation`은 자기 클래스에 없으면 `@Inherited`인 것에 한해 부모 클래스를 따라 올라간다. (나)는 직접 붙은 것만 보니 `null`, (다)는 `@Inherited`가 없으니 `null`이다.
- (라) **`null`.** `@Inherited`는 **부모 클래스**만 따라간다. 구현한 인터페이스는 안 본다.
- (마) **`null`.** `@Inherited`는 클래스에만 효과가 있다. 메서드를 재정의하면 부모 메서드의 어노테이션은 따라오지 않는다.
- (바) **보인다.** 물려받아서가 아니라, `getMethod("load")`가 준 것이 **`Base`의 `load()` 그 자체**라서다. 그래서 자식에서 재정의하는 순간 어노테이션이 "사라진" 것처럼 보인다.
- (사) **`null`.** JDK의 `getAnnotation`은 인터페이스 메서드를 찾아보지 않는다.

프레임워크는 부모 · 인터페이스까지 따로 찾아보기도 하고, 그 범위는 프레임워크마다 다르다. "인터페이스에 붙였더니 되던데?"는 그 프레임워크의 규칙이다. 헷갈리면 **실제로 실행되는 클래스의 그 메서드에 직접** 붙인다.

### 6-2. `@Repeatable` — 두 번 붙이면

같은 어노테이션을 한 자리에 두 번 붙이려면 `@Repeatable`이 필요하다. 여러 개를 담을 **컨테이너 어노테이션**도 같이 만든다.

```java
// AnnotationDemo.java · Schedule · Schedules · Job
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
힌트: 한 자리에 같은 어노테이션을 두 번 적을 수는 없다. 컴파일러는 두 번 붙인 `@Schedule`을 클래스 파일에 무엇으로 적어야 할까.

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

- **두 번 붙이면 `getAnnotation(Schedule.class)`가 `null`이다.** 컴파일러가 둘을 `@Schedules({…})` **하나로 감싸서** 적었다([JLS 9.7.5](https://docs.oracle.com/javase/specs/jls/se21/html/jls-9.html#jls-9.7.5)). 그 자리에 `@Schedule`은 없고 `@Schedules`만 있다.
- **한 번만 붙이면 감싸지 않는다.** 그래서 `once()`는 반대로 `@Schedules`가 `null`이다. 붙인 개수에 따라 찾아야 할 이름이 달라진다.
- **`getAnnotationsByType(Schedule.class)`는 둘 다에서 맞게 센다.** 감싼 것을 풀어서 돌려준다. 반복 가능한 어노테이션은 이것으로 읽는다. Bean Validation의 [`@Pattern.List`](https://jakarta.ee/specifications/bean-validation/3.0/apidocs/jakarta/validation/constraints/Pattern.List.html) 같은 이름이 이런 컨테이너다.

### 6-3. 어노테이션 위의 어노테이션

[Spring 기초 6절 어노테이션 지도의 스테레오타입 계층](../spring-fundamentals/concept.md#스테레오타입-계층)에서 `@Service`의 정의에는 `@Component`가 붙어 있다고 했다. 어노테이션 선언에 붙은 어노테이션이니 이것도 메타 어노테이션이다. `@Service`만 붙인 `PayService`에 JDK로 `@Component`를 물었다(같은 실행의 (5)).

```text
## (5) 어노테이션 위의 어노테이션 — @Service 정의에는 @Component가 있다
  Service.class.getAnnotation(Component.class)
  → @org.springframework.stereotype.Component("")
  PayService.class.getAnnotation(Service.class)
  → @org.springframework.stereotype.Service("")
  PayService.class.getAnnotation(Component.class)
  → null
```

- **마지막 줄이 `null`이다.** `@Component`는 `@Service`의 선언에 붙어 있고(첫 줄), `PayService`에 붙은 것은 `@Service`뿐이다(둘째 줄). **JDK의 `getAnnotation`은 메타 어노테이션을 따라 올라가지 않는다.**
- 그런데도 `@Service` 클래스가 빈이 되는 것은 Spring이 어노테이션의 어노테이션까지 **따로 찾아보기** 때문이다([Spring 6.2.19 문서 원본 "Using Meta-annotations and Composed Annotations"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/core/beans/classpath-scanning.adoc)). 읽는 쪽이 JDK와 다른 자기 규칙으로 찾는다. 6-1의 인터페이스 메서드(JDK는 안 찾고 프레임워크가 따로 찾는다)와 같은 이야기다.
- `toString`의 `("")`는 요소가 `value` 하나뿐일 때 2-2에서 본 `value` 이름 빼기 축약 모양으로 찍힌 것이다.

---

## 7. 다 했다면

### 할 수 있다

- [ ] "어노테이션이 먹었다"의 세 조건(읽는 쪽과 호출 경로 · 보존 정책 · 자리)을 **문서를 닫고** 적고, 1-1의 (1)과 5-2의 `this.` 호출이 왜 아무 일도 안 했는지 그 조건으로 설명할 수 있다
- [ ] 요소 셋(`value` · `level` · `tags`)짜리 어노테이션을 기본값까지 **보지 않고** 선언하고, `Integer` · `List` · `null` 기본값이 왜 안 되는지 말할 수 있다
- [ ] PR에서 직접 만든 어노테이션을 보면 `@Retention(RUNTIME)`이 있는지, `@Target`이 실제로 붙인 자리와 맞는지 확인하고, 없으면 무엇이 깨지는지(`getAnnotation`이 `null` · 엉뚱한 자리) 지적할 수 있다
- [ ] `javap -v`로 클래스 파일을 열어 `RuntimeVisibleAnnotations` · `RuntimeInvisibleAnnotations` 중 어디에 있는지 보고 보존 정책을 판정할 수 있다
- [ ] `getAnnotation`이 동적 프록시를 돌려준다는 것을 5-2의 `InvocationHandler`로 설명하고, 같은 클래스 안의 `this.` 호출이 왜 가로채지지 않는지 말할 수 있다
- [ ] 재정의한 메서드 · 인터페이스 메서드 · 두 번 붙인 어노테이션 · `@Service`의 `@Component`에서 `getAnnotation`이 `null`을 주는 이유를 각각 한 줄로 말할 수 있다

### 기억할 것 셋

| 무엇      | 한 줄                                                                                               |
| --------- | --------------------------------------------------------------------------------------------------- |
| 메모      | 어노테이션은 스스로 아무 일도 안 한다. 읽는 쪽이 일하고, 호출이 그 쪽을 거쳐야 한다                 |
| 보존 정책 | `@Retention`을 안 쓰면 `CLASS` — `getAnnotation`은 `null`. Spring에서 읽게 하려면 `RUNTIME`         |
| 자리      | `@Target`은 컴파일러가 막아 준다. 물려받기 · 인터페이스 · 메타 어노테이션은 읽는 쪽의 규칙을 따른다 |

### 지금은 건너뛰어도 되는 것

| 주제                                     | 이런 일이 생기면 펼친다                        | 어디서                                    |
| ---------------------------------------- | ---------------------------------------------- | ----------------------------------------- |
| 같은 값이면 같은 어노테이션인가          | 어노테이션을 비교하거나 `Set`에 넣을 때        | 아래 ㄱ · 데모 5                          |
| 타입 어노테이션(TYPE_USE)                | `List<@NotBlank String>`을 직접 읽을 때        | 아래 ㄴ · 데모 4                          |
| `@Repeatable` 컨테이너의 규칙            | 반복 가능한 어노테이션을 만들 때               | 아래 ㄷ · 데모 6                          |
| 어노테이션 클래스가 실행 중에 없으면     | 선택 의존성의 어노테이션이 무시될 때           | 아래 ㄹ                                   |
| 이 장 위에 올 노트 셋                    | 내 어노테이션을 Spring · Lombok과 쓰다 막힐 때 | 아래 ㅁ                                   |
| 나머지 `ElementType`(생성자 · 패키지 등) | 그런 자리에 붙은 어노테이션을 만날 때          | [`ElementType` javadoc](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/annotation/ElementType.html) |
| 어노테이션 프로세서 만들기               | 컴파일 중에 코드를 만드는 도구를 짤 때         | [`AbstractProcessor` javadoc](https://docs.oracle.com/en/java/javase/21/docs/api/java.compiler/javax/annotation/processing/AbstractProcessor.html) |
| `javap`의 값 표기(`s#18` · `I#21`)       | `javap` 출력을 칸 단위로 읽을 때               | [JVMS 4.7.16](https://docs.oracle.com/javase/specs/jvms/se21/html/jvms-4.html#jvms-4.7.16) |
| 리플렉션의 성능                          | 어노테이션 읽기가 프로파일에 보일 때           | [배치가 느릴 때](../profiling/concept.md) |

"데모 5"는 `-Pargs=5`다. 표에서 건너뛴 절의 출력은 데모에 남아 있다.

- ㄱ. `equals` · `hashCode`는 요소 값으로 비교한다([JDK 21 `Annotation` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/annotation/Annotation.html#equals(java.lang.Object))). 같은 자리를 다시 물으면 보통 같은 객체가 오지만 **보장되지 않는다**(메모리가 모자라면 다시 만든다). 비교는 `equals`로 한다. 돌려받은 배열은 매번 복사본이다([JDK 21 `AnnotationInvocationHandler`](https://github.com/openjdk/jdk/blob/jdk-21-ga/src/java.base/share/classes/sun/reflect/annotation/AnnotationInvocationHandler.java#L92)).
- ㄴ. 필드 앞에 붙여도 실제로는 타입에 붙는다. `field.getAnnotation`은 `null`이고 `field.getAnnotatedType()`에서 읽힌다([JLS 9.7.4](https://docs.oracle.com/javase/specs/jls/se21/html/jls-9.html#jls-9.7.4)).
- ㄷ. 컨테이너의 `@Target`은 원래 것의 자리 안쪽으로, `@Retention`은 같거나 길게. 어기면 컴파일 에러다([JLS 9.6.3](https://docs.oracle.com/javase/specs/jls/se21/html/jls-9.html#jls-9.6.3)). 가장 쉬운 건 원래 것과 똑같이 쓰기다.
- ㄹ. 실행 중 클래스패스에 그 어노테이션 클래스가 없으면 오류 없이 빠진다(검토 중 따로 확인했다. [JDK 21 `AnnotationParser`](https://github.com/openjdk/jdk/blob/jdk-21-ga/src/java.base/share/classes/sun/reflect/annotation/AnnotationParser.java#L242)).
- ㅁ. Spring에서 내 어노테이션이 안 먹을 때(AOP와 보존 정책)와 Spring의 메타 어노테이션 합성(`@AliasFor`)은 실무 노트 [내 어노테이션이 안 먹을 때](../annotation-aop/concept.md)의 4절(`@Retention`을 깜빡하면) · 6절(합성 어노테이션)에 있다. 직접 만든 검증 제약(`@Constraint`)이 조용히 빠지는 곳은 [검증 규칙을 직접 만들 때](../validation-custom/concept.md)에 있다. Lombok이 남기는 것(`@EqualsAndHashCode`는 `SOURCE`라 사라지고 생성된 메서드와 `CLASS`인 `@lombok.Generated`만 남는다)은 실무 노트 [같은 객체란 2-1 `.class`에는 무엇이 남나](../same-object/concept.md#2-1-class에는-무엇이-남나)에 있다.

다음: [Spring 기초](../spring-fundamentals/concept.md)의 3절(⑧ 프록시)과 6절(어노테이션 지도)을 이 장의 5절(동적 프록시) · 6절(물려받기와 반복)을 옆에 두고 다시 읽는다. "`@Service`가 곧 `@Component`"가 자바가 아니라 Spring의 규칙이라는 것이 보인다. 기초의 다음 장은 [13. 서버가 한 대가 아닐 때](13-scale.md)이다.

검토 기록: [review-12.md](review-12.md)

[기초 목차](README.md)
