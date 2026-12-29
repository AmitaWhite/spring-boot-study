# 08. 자바 예외 — 흐름을 끊고 위로 올라가는 신호

메서드가 실패를 알리는 방법은 두 가지다. 값을 돌려주거나(`false`, `null`, `-1`), 예외를 던지거나.
값은 부른 쪽이 확인하지 않으면 그냥 지나간다. 예외는 누군가 잡을 때까지 호출한 쪽으로 계속 올라간다([JLS 21 11.3절](https://docs.oracle.com/javase/specs/jls/se21/html/jls-11.html#jls-11.3)).
이 문서는 그 "올라가는" 모양을 직접 돌려 본다. 스택 트레이스를 읽고, 체크 예외와 언체크 예외를 컴파일러로 확인하고, 감싸기 · 삼키기 · 번역을 출력으로 비교한다.

> 이 문서가 받쳐 주는 노트: [트랜잭션](../transactions/concept.md) (9절 "체크 예외는 커밋된다"), [실패 신호](../failure-signals/concept.md) (통합 저장에서 실패가 어디서 사라지나).
>
> 먼저 보면 좋은 것: [03. JVM](03-jvm.md) (스택 · 프레임), [05. 데이터베이스](05-database.md) (8절 JDBC).
>
> 읽는 데 30분쯤 걸린다. **예측 질문이 나오면 답을 펼치기 전에 먼저 적는다.**

## 목차

1. [예외는 흐름을 끊고 위로 올라간다](#1-예외는-흐름을-끊고-위로-올라간다)
2. [예외의 족보 — Throwable 아래 두 갈래](#2-예외의-족보--throwable-아래-두-갈래)
3. [체크 예외와 언체크 예외 — 컴파일러가 강제하느냐](#3-체크-예외와-언체크-예외--컴파일러가-강제하느냐)
4. [try · catch · finally — 무엇이 언제 도나](#4-try--catch--finally--무엇이-언제-도나)
5. [감쌀 때 cause를 넘긴다](#5-감쌀-때-cause를-넘긴다)
6. [삼키면 엉뚱한 곳에서 터진다](#6-삼키면-엉뚱한-곳에서-터진다)
7. [예외 번역 — SQLException이 DataAccessException이 되기까지](#7-예외-번역--sqlexception이-dataaccessexception이-되기까지)
8. [다 했다면](#8-다-했다면)

실험은 파일 하나 `src/main/java/com/example/demo/notes/basics/ExceptionDemo.java`에 절마다 메서드 하나(`section1()`, `section3()` …)로 들어 있다. 예제는 절마다 따로다. 1절은 주문 → 결제 → 청구로 이어지는 호출, 3절은 컴파일만 해 보는 짧은 조각, 4절은 `try` · `finally`만 있는 작은 메서드, 5절은 설정 파일 읽기, 6절은 회원 이름 조회, 7절은 H2 인메모리 DB의 `member` 테이블이다. 레포 루트(클론한 폴더, `build.gradle`이 있는 곳)에서 절 번호를 넘겨 돌린다.

```bash
# ExceptionDemo.java · main() — 1절이면 section1()을 부른다
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.ExceptionDemo -Pargs=1
```

`-Pargs`를 빼면 전부 차례로 돈다. 2절은 그림만 있어서 실험이 없다. 출력의 `## N절`이 문서 절 번호다.
아래 출력에서 스택 트레이스의 패키지 이름 `com.example.demo.notes.basics.`는 지면 때문에 줄였다.

---

## 1. 예외는 흐름을 끊고 위로 올라간다

주문(`order`)이 결제(`pay`)를, 결제가 청구(`charge`)를 부른다. 청구 금액이 음수면 예외를 던지는데, 결제가 `-500`을 넘긴다.

```java
// ExceptionDemo.java · order() · pay() · charge()
static void order() {
    System.out.println("  order: 시작");
    pay();
    System.out.println("  order: 끝");      // 찍힐까?
}

static void pay() {
    System.out.println("  pay: 시작");
    charge(-500);
    System.out.println("  pay: 끝");        // 찍힐까?
}

static void charge(int amount) {
    if (amount < 0) {
        throw new IllegalStateException("금액이 음수다: " + amount);
    }
}
```

`main`이 `order()`를 부르고, `IllegalStateException`을 잡아서 스택 트레이스를 찍는다.

**예측**: "pay: 끝"과 "order: 끝"은 찍힐까? 스택 트레이스의 **첫 `at` 줄**은 어느 메서드일까?

적었으면 돌린다.

```bash
# ExceptionDemo.java · section1()
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.ExceptionDemo -Pargs=1
```

<details>
<summary>답 펼치기</summary>

```text
## 1절 · order → pay → charge, charge 에서 예외
  order: 시작
  pay: 시작
  main 이 받았다. 스택 트레이스:
java.lang.IllegalStateException: 금액이 음수다: -500
	at ExceptionDemo.charge(ExceptionDemo.java:76)
	at ExceptionDemo.pay(ExceptionDemo.java:70)
	at ExceptionDemo.order(ExceptionDemo.java:64)
	at ExceptionDemo.section1(ExceptionDemo.java:54)
	at ExceptionDemo.main(ExceptionDemo.java:39)
```

출력 읽는 법: 두 칸 들여 쓴 줄은 데모 코드의 `println`이 찍은 것이다. 들여쓰기 없이 시작하는 `java.lang.…` 줄부터 아래는 `printStackTrace`가 찍은 스택 트레이스이고, `at` 줄 끝의 `(ExceptionDemo.java:76)`은 그 메서드가 멈춘 소스 줄 번호다(`ExceptionDemo.java` 76번 줄이 `throw new IllegalStateException(…)`이다). 뒤 절의 스택 트레이스도 같은 모양이다.

- **"끝"은 둘 다 안 찍혔다.** `throw`를 만나면 그 메서드는 거기서 멈추고, 부른 쪽도 그 줄에서 멈춘다. 잡는 곳(`main`의 `catch`)이 나올 때까지 스택을 한 칸씩 거슬러 올라간다.
- **첫 `at` 줄이 던진 곳**이다. 아래로 갈수록 "누가 불렀나"다. [03 JVM](03-jvm.md)의 스택 프레임이 그대로 찍힌 것이다.
- 읽는 순서: 첫 줄(예외 이름 · 메시지)로 **무엇이** 났는지 보고, 그 아래 첫 `at` 줄로 **어디서** 났는지 본다. 남이 만든 라이브러리 줄이 위에 잔뜩 있으면, 내 패키지(`com.example…`)가 처음 나오는 줄을 찾는다.
- 실제 Spring 앱의 트레이스는 이보다 훨씬 길고, `Caused by:`가 두세 번 이어지기도 한다. 그런 트레이스를 읽는 연습은 [실패 신호 6-3 PostgreSQL에서 Java로](../failure-signals/concept.md#6-3-postgresql에서-java로--삼킨-실패가-다음-단계에서-터진다)의 원인 사슬(예외 셋이 cause로 이어진 것)로 해 본다.

</details>

---

## 2. 예외의 족보 — Throwable 아래 두 갈래

던질 수 있는 것은 전부 `Throwable`의 자식이다. [7절 예외 번역](#7-예외-번역--sqlexception이-dataaccessexception이-되기까지) 실험이 실제 클래스의 부모를 따라 올라가 찍는데(중복 키 예외 둘의 부모가 `Throwable`까지 한 줄로 나온다), 그 결과를 이 그림에 맞춰 볼 수 있다.

```text
Throwable
├─ Error                  JVM이 더는 못 버틸 때. 보통 잡지 않는다
│    OutOfMemoryError, StackOverflowError
└─ Exception              ← 이 아래 RuntimeException 쪽이 아니면 "체크 예외"
   ├─ IOException
   ├─ SQLException
   └─ RuntimeException    ← 이 아래는 전부 "언체크 예외"
        NullPointerException, IllegalArgumentException,
        IllegalStateException
        DataAccessException (Spring) ─ … ─ DuplicateKeyException
```

(이 그림은 위가 부모, 아래가 자식이다. 7절 예외 번역 출력의 `부모 = A → B → …`는 반대로 자식에서 부모 쪽으로 올라가며 찍는다.)

- **언체크 예외** = `RuntimeException`과 그 자식, 그리고 `Error`와 그 자식([JLS 21 11.1.1절](https://docs.oracle.com/javase/specs/jls/se21/html/jls-11.html#jls-11.1.1)).
- **체크 예외** = 나머지 `Exception` 자식 전부. `IOException`, `SQLException`, 그리고 `new Exception("…")`처럼 `Exception`을 그대로 쓴 것.

이름이 "Runtime"이라 헷갈리지만, 둘 다 **실행 중에** 던져진다. 차이는 컴파일할 때 나온다. 다음 절이다.

**직접 판정해 보기.** 아래 다섯은 체크일까, 언체크일까? 위 그림만 보고 먼저 적는다. 그다음 IDE에서 클래스 이름을 Go to Definition으로 열어 `extends`를 따라 올라가며 맞춰 본다.

1. `java.io.FileNotFoundException`
2. `java.lang.NumberFormatException` — `Integer.parseInt("abc")`가 던진다
3. `java.lang.InterruptedException` — `Thread.sleep`이 던진다
4. `org.springframework.dao.DuplicateKeyException`
5. `class PaymentException extends Exception { }` — 직접 만든 결제 실패 예외

<details>
<summary>답 펼치기</summary>

1. **체크.** `FileNotFoundException` → `IOException` → `Exception`. `RuntimeException`을 지나지 않는다.
2. **언체크.** `NumberFormatException` → `IllegalArgumentException` → `RuntimeException`.
3. **체크.** `InterruptedException` → `Exception`. 그래서 `Thread.sleep`은 `try-catch`나 `throws` 없이 부를 수 없다.
4. **언체크.** [7절 예외 번역](#7-예외-번역--sqlexception이-dataaccessexception이-되기까지) 출력의 부모 줄에 `RuntimeException`이 있다.
5. **체크.** `Exception`을 바로 상속했고 `RuntimeException` 쪽이 아니다. `@Transactional` 기본 설정에서는 이 예외로 실패해도 커밋된다 → [트랜잭션 학습판 장면 4 예외가 났는데 커밋된다?](../transactions/study.md#장면-4-예외가-났는데-커밋된다).

</details>

---

## 3. 체크 예외와 언체크 예외 — 컴파일러가 강제하느냐

네 코드를 컴파일해 본다. 실험은 `javac`를 코드 안에서 불러(`javax.tools.JavaCompiler`) 결과만 찍는다.

```java
// ExceptionDemo.java · section3()의 문자열 조각 넷 (import · class 줄 뺌)
// A
void unchecked() { throw new IllegalStateException("언체크"); }
void checked()   { throw new IOException("체크"); }

// B
void read() throws IOException { throw new IOException("체크"); }
void caller() { read(); }

// C
void read() throws IOException { throw new IOException("체크"); }
void caller() throws IOException { read(); }
void top() { caller(); }

// D
void read() throws IOException { throw new IOException("체크"); }
void caller() throws IOException { read(); }
void top() {
    try { caller(); } catch (IOException e) { /* 처리 */ }
}
```

**예측**: A ~ D 중 컴파일되는 것은? 안 되는 것은 어느 메서드에서 막힐까? (실험은 각 조각을 `import java.io.IOException;` + `class A {` 두 줄 아래에 넣어 컴파일한다. 그래서 출력의 줄 번호는 조각의 첫 메서드가 3번 줄이다.)

적었으면 돌린다.

```bash
# ExceptionDemo.java · section3()
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.ExceptionDemo -Pargs=3
```

<details>
<summary>답 펼치기</summary>

```text
## 3절 · 네 코드를 컴파일해 본다 (javac 를 코드에서 부른다)
  [A] 컴파일 실패
      4번 줄: unreported exception java.io.IOException; must be caught
              or declared to be thrown
  [B] 컴파일 실패
      4번 줄: unreported exception java.io.IOException; must be caught
              or declared to be thrown
  [C] 컴파일 실패
      5번 줄: unreported exception java.io.IOException; must be caught
              or declared to be thrown
  [D] 컴파일 성공
```

(메시지는 한 줄인데 지면 때문에 접었다.)

- **A**: 4번 줄(`checked()`)만 막혔다. 3번 줄의 언체크 예외는 아무것도 안 해도 통과한다.
- **체크 예외는 컴파일러가 "잡든지(catch), 선언하든지(throws)" 둘 중 하나를 강제한다**([JLS 21 11.2절](https://docs.oracle.com/javase/specs/jls/se21/html/jls-11.html#jls-11.2)). 메시지 그대로 "must be caught or declared to be thrown"이다. 차이는 이것뿐이다.
- **B · C**: `throws`로 선언하면 그 메서드는 통과하지만, **부르는 쪽에 같은 의무가 넘어간다.** C는 한 칸 올렸는데 `top()`에서 또 막혔다. 끝까지 올라가거나(D처럼) 누군가 잡아야 끝난다.

**그래서 실제 코드에서 생기는 일.** 서비스 하나가 `throws Exception`이면 그걸 부르는 메서드도 전부 `throws Exception`이 되거나, 귀찮아서 `catch (Exception e) { log… }`로 덮게 된다. 후자가 [6절](#6-삼키면-엉뚱한-곳에서-터진다)의 "삼키기"다(실패를 잡아 로그만 남기고 지나가면 원인이 사라진 채 엉뚱한 곳에서 터진다).
Spring이 자기 예외(`DataAccessException` 등)를 전부 언체크로 만든 이유가 이것이다([Spring Framework 6.2.19 레퍼런스 원본 "Consistent Exception Hierarchy"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/data-access/dao.adoc)). 대부분의 DB 오류는 그 자리에서 할 수 있는 게 없는데, 체크 예외면 모든 층이 선언하거나 잡아야 한다.

**트랜잭션과 이어지는 곳.** Spring의 `@Transactional`은 이 분류를 그대로 빌려 쓴다. 기본으로 **언체크 예외에서만 롤백**하고, 체크 예외는 커밋한다([Spring Framework 6.2.19 레퍼런스 원본 "Rolling Back a Declarative Transaction"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/data-access/transaction/declarative/rolling-back.adoc)). [트랜잭션 9절 롤백 규칙](../transactions/concept.md#9-롤백-규칙--체크-예외가-나도-롤백될까)이 그 실험이다.

</details>

**직접 해 보기 — 조각 E: try-with-resources에는 무엇을 넣을 수 있나.** `try (Res r = new Res()) { … }`처럼 `try` 뒤 괄호에 자원을 만들어 두면, 블록이 끝날 때 `close()`가 저절로 불린다([JDK 21 `AutoCloseable` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/AutoCloseable.html), [4절 try · catch · finally](#4-try--catch--finally--무엇이-언제-도나)의 (d)에서 다시 나온다). 그럼 `close()` 메서드만 있으면 아무 클래스나 넣을 수 있을까? 이번에는 직접 `javac`에게 묻는다.

아래를 `E.java`로 저장한다(레포 밖의 빈 폴더가 좋다). 그 폴더에서 컴파일한다.

```java
// E — 설명용 예시(레포에 없음). close()만 있고 AutoCloseable은 없다
class Conn {
    public void close() { System.out.println("close"); }
}

class E {
    void use() {
        try (Conn c = new Conn()) {
            System.out.println("use");
        }
    }
}
```

```bash
javac E.java
```

**예측**: 컴파일될까? 안 된다면 컴파일러는 `Conn`에 무엇이 없다고 할까?

<details>
<summary>답 펼치기</summary>

```text
E.java:8: error: incompatible types: try-with-resources not applicable
          to variable type
        try (Conn c = new Conn()) {
                  ^
    (Conn cannot be converted to AutoCloseable)
1 error
```

(JDK 17 · 21의 `javac`로 확인했다. 첫 줄은 한 줄인데 지면 때문에 접었다.)

- **안 된다.** `close()`라는 이름의 메서드가 있는 것으로는 모자란다. 괄호 안에는 **`AutoCloseable`을 구현한 클래스**만 들어간다([JLS 21 14.20.3절](https://docs.oracle.com/javase/specs/jls/se21/html/jls-14.html#jls-14.20.3)). 컴파일러는 메서드 이름이 아니라 타입을 본다.
- `class Conn implements AutoCloseable {`로 고치고 다시 `javac E.java`를 돌리면 아무것도 안 찍히고 끝난다. 성공이다. [4절 try · catch · finally](#4-try--catch--finally--무엇이-언제-도나) (d)에 나오는 자원 클래스 `Res`도 `implements AutoCloseable`이다. `InputStream` · JDBC `Connection`이 try-with-resources에 들어가는 것도 이 인터페이스를 구현해서다(`java.io.Closeable`은 `AutoCloseable`의 자식이다 — [JDK 21 `Closeable` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/io/Closeable.html)).
- 한 걸음 더: 고친 `Conn`의 `close()`를 `public void close() throws Exception {`으로 바꿔 다시 컴파일한다. 이번에는 A ~ C와 같은 `unreported exception Exception; must be caught or declared to be thrown`이 8번 줄에 나온다. 블록 끝에서 저절로 불리는 `close()`도 체크 예외 규칙을 따른다([JLS 21 11.2.2절](https://docs.oracle.com/javase/specs/jls/se21/html/jls-11.html#jls-11.2.2)).

</details>

---

## 4. try · catch · finally — 무엇이 언제 도나

```java
// ExceptionDemo.java · returnInTry() · throwWithoutCatch() · 그리고
// returnInFinally() (@SuppressWarnings 줄 뺌)
static String returnInTry() {            // (a)
    try {
        System.out.println("      try");
        return "try 의 값";
    } finally {
        System.out.println("      finally");
    }
}

static void throwWithoutCatch() {        // (b) catch 없음
    try {
        System.out.println("      try");
        throw new IllegalStateException("try 에서 던짐");
    } finally {
        System.out.println("      finally");
    }
}

static String returnInFinally() {        // (c)
    try {
        System.out.println("      try");
        throw new IllegalStateException("try 에서 던짐");
    } finally {
        System.out.println("      finally");
        return "finally 의 값";
    }
}
```

(d)는 try-with-resources다. 자원의 `close()`도 예외를 던지고, 본문도 예외를 던진다. `Res`는 `AutoCloseable`을 구현한 작은 자원 클래스로, `close()`에서 `"close 에서 던짐"` 메시지의 `IllegalStateException`을 던진다.

실험 준비: `section4()`가 (a) ~ (c) 메서드를 차례로 부르고 (b)는 `catch`로 받아 메시지를 찍는다. (d)는 `section4()` 안에 그대로 있다.

```java
// ExceptionDemo.java · section4() · 일부 (catch 안은 줄임)
try (Res r = new Res()) {                // close() 가 "close 에서 던짐"
    System.out.println("      본문");
    throw new IllegalStateException("본문에서 던짐");
} catch (IllegalStateException e) {
    // e 는 어느 쪽일까?
}
```

**예측**:

1. (a)에서 `finally`는 `return` 전에 찍힐까, 안 찍힐까?
2. (b)에서 `finally`는 찍힐까? 바깥은 예외를 받을까?
3. (c)를 부른 쪽은 예외를 받을까, `"finally 의 값"`을 받을까?
4. (d)에서 잡힌 예외는 본문 것일까, `close()` 것일까? 다른 하나는 어디로 갈까?

적었으면 돌린다.

```bash
# ExceptionDemo.java · section4()
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.ExceptionDemo -Pargs=4
```

<details>
<summary>답 펼치기</summary>

```text
## 4절 · finally 는 언제 도나
  (a) try 안에서 return
      try
      finally
      돌려받은 값 = try 의 값
  (b) try 안에서 예외, catch 없음
      try
      finally
      바깥이 받은 예외 = try 에서 던짐
  (c) finally 안에서 return
      try
      finally
      돌려받은 값 = finally 의 값
  (d) try-with-resources — 본문도 close 도 예외
      본문
      close
      잡은 예외   = 본문에서 던짐
      suppressed = close 에서 던짐
```

`try` · `finally` · `본문` · `close` 줄은 위 코드의 `println`이 찍은 것이고, `돌려받은 값` · `바깥이 받은 예외` · `잡은 예외` · `suppressed` 줄은 `section4()`가 결과를 찍은 것이다.

1. **`finally`는 `return`으로 나가도 돈다**([JLS 21 14.20.2절](https://docs.oracle.com/javase/specs/jls/se21/html/jls-14.html#jls-14.20.2)). 값은 이미 정해 두고, `finally`를 돈 다음 돌려준다.
2. **예외로 나가도 돈다.** `finally`를 돈 다음 예외가 그대로 위로 올라간다. 자원 정리를 `finally`에 두는 이유다.
3. **예외가 사라졌다.** `finally` 안의 `return`이 던져지던 예외를 덮어쓴다. 컴파일러는 막지 않는다. 기본 설정의 `javac`는 경고도 안 하고, `-Xlint:finally`를 줘야 `finally clause cannot complete normally` 경고가 나온다([JDK 21 `javac` 문서](https://docs.oracle.com/en/java/javase/21/docs/specs/man/javac.html#examples-of-using--xlint-keys) `finally` 항목. JDK 17로 확인. 데모 코드의 `@SuppressWarnings("finally")`는 그 경고를 끄는 표시다). IDE는 대개 기본으로 경고한다. `finally`에는 `return`을 쓰지 않는다.
4. **본문 예외가 주인공이고, `close()` 예외는 그 안에 `suppressed`로 붙는다**([JDK 21 `Throwable.addSuppressed` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/Throwable.html#addSuppressed%28java.lang.Throwable%29)). 원인(본문)이 정리 단계 예외에 덮이지 않게 한 장치다. 직접 `try-finally`로 닫으면 `close()` 예외가 본문 예외를 덮어쓴다. try-with-resources를 쓰는 이유 중 하나다.

</details>

---

## 5. 감쌀 때 cause를 넘긴다

예외를 다른 예외로 바꿔 던지는 일은 흔하다. 체크 예외를 언체크로 바꾸거나, 아래층 예외에 "무슨 일을 하다가"를 붙이고 싶을 때다.

```java
// ExceptionDemo.java · startApp()
static void startApp(int way) {
    try {
        loadConfig();                 // → readFile("app.yml") 이 IOException
    } catch (IOException e) {
        switch (way) {
            case 0 -> throw new IllegalStateException("설정을 못 읽었다");
            case 1 -> throw new IllegalStateException(
                    "설정을 못 읽었다: " + e.getMessage());
            default -> throw new IllegalStateException("설정을 못 읽었다", e);
        }
    }
}
```

실험 준비: `loadConfig()`는 `readFile("app.yml")`을 부르고, `readFile`은 언제나 `IOException("app.yml 이 없다")`를 던진다. `section5()`가 `way`를 0 · 1 · 2로 바꿔 `startApp`을 세 번 부르고, 받은 예외의 스택 트레이스를 찍는다. 출력에서는 `case 0`이 (a), `case 1`이 (b), `default`(2)가 (c)로 찍힌다.

**예측**: 세 방법 중 스택 트레이스에 `readFile`(진짜 원인이 난 곳)이 나오는 것은 몇 개일까?

적었으면 돌린다.

```bash
# ExceptionDemo.java · section5()
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.ExceptionDemo -Pargs=5
```

<details>
<summary>답 펼치기</summary>

```text
## 5절 · IOException 을 감싸는 세 가지 방법
  --- (a) cause 없이
java.lang.IllegalStateException: 설정을 못 읽었다
	at ExceptionDemo.startApp(ExceptionDemo.java:240)
	at ExceptionDemo.section5(ExceptionDemo.java:227)
	at ExceptionDemo.main(ExceptionDemo.java:42)
  --- (b) 메시지만 붙여서
java.lang.IllegalStateException: 설정을 못 읽었다: app.yml 이 없다
	at ExceptionDemo.startApp(ExceptionDemo.java:241)
	at ExceptionDemo.section5(ExceptionDemo.java:227)
	at ExceptionDemo.main(ExceptionDemo.java:42)
  --- (c) cause 를 넘겨서
java.lang.IllegalStateException: 설정을 못 읽었다
	at ExceptionDemo.startApp(ExceptionDemo.java:242)
	at ExceptionDemo.section5(ExceptionDemo.java:227)
	at ExceptionDemo.main(ExceptionDemo.java:42)
Caused by: java.io.IOException: app.yml 이 없다
	at ExceptionDemo.readFile(ExceptionDemo.java:252)
	at ExceptionDemo.loadConfig(ExceptionDemo.java:248)
	at ExceptionDemo.startApp(ExceptionDemo.java:237)
	... 2 more
```

**하나뿐이다. (c)만.**

- (a)는 원인이 통째로 사라졌다. 로그만 보고는 왜 못 읽었는지 알 수 없다.
- (b)는 메시지("app.yml 이 없다")는 남았지만 **어디서**가 사라졌다. 스택은 `startApp`에서 시작한다. 원인 예외의 종류(`IOException`)도 사라졌다.
- (c)는 `Caused by:` 아래에 원래 예외가 **원래 스택 그대로** 붙었다. `readFile`의 252번 줄까지 보인다.

**`Caused by`와 `... 2 more` 읽기.** 감싼 예외가 위에, 원인이 아래에 온다. 원인이 여러 겹이면 `Caused by`가 여러 번 나오고, **맨 아래 `Caused by`가 뿌리 원인**이다. `... 2 more`는 "위 예외와 겹치는 아래쪽 2줄(`section5`, `main`)은 생략했다"는 뜻이다([JDK 21 `Throwable.printStackTrace` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/Throwable.html#printStackTrace%28%29)).

규칙은 하나다. **바꿔 던질 때는 생성자의 두 번째 인자로 원래 예외를 넘긴다.** 원인이 있을 법한 예외 클래스에는 관례로 `(String message, Throwable cause)` 생성자가 있다([JDK 21 `Throwable` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/Throwable.html) 클래스 설명). 직접 만드는 예외에도 이 생성자를 꼭 둔다.

</details>

**직접 고쳐 보기.** `src/main/java/com/example/demo/notes/basics/ExceptionDemo.java`를 열어 `startApp`의 `case 0` 줄을 cause를 넘기도록 고친다. 위 코드를 보지 않고 쳐 본다. 저장하고 같은 명령을 다시 돌린다.

```bash
# ExceptionDemo.java · section5()
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.ExceptionDemo -Pargs=5
```

(a)의 트레이스 아래에도 `Caused by: java.io.IOException: app.yml 이 없다`가 붙으면 맞게 고친 것이다. 다 봤으면 원래대로 되돌린다.

```bash
git restore src/main/java/com/example/demo/notes/basics/ExceptionDemo.java
```

---

## 6. 삼키면 엉뚱한 곳에서 터진다

회원 번호로 이름을 찾아 인사하는 코드다. 이름을 찾는 `lookup`은 없는 회원이면 `IllegalArgumentException`을 던지는데, `findName`이 그것을 잡아 로그 한 줄만 찍고 `null`을 돌려준다.

```java
// ExceptionDemo.java · greet() · findName()
static void greet(int userId) {
    String name = findName(userId);
    System.out.println("  안녕하세요, " + name.toUpperCase());
}

static String findName(int userId) {
    try {
        return lookup(userId);     // "없는 회원: 42" IllegalArgumentException
    } catch (RuntimeException e) {
        System.out.println("  [로그] 이름 조회 실패: " + e.getMessage());
        return null;
    }
}
```

실험 준비: `section6()`이 `greet(42)`를 부르고, 올라온 예외의 스택 트레이스를 찍는다. 42번 회원은 없다(`lookup`은 어떤 번호든 `"없는 회원: " + userId`로 던진다).

**예측**: 결국 어떤 예외가 날까? 스택 트레이스에 `lookup`이 나올까?

적었으면 돌린다.

```bash
# ExceptionDemo.java · section6()
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.ExceptionDemo -Pargs=6
```

<details>
<summary>답 펼치기</summary>

```text
## 6절 · 조회 실패를 삼키고 null 을 돌려준다
  [로그] 이름 조회 실패: 없는 회원: 42
java.lang.NullPointerException: Cannot invoke "String.toUpperCase()"
    because "name" is null
	at ExceptionDemo.greet(ExceptionDemo.java:271)
	at ExceptionDemo.section6(ExceptionDemo.java:262)
	at ExceptionDemo.main(ExceptionDemo.java:43)
```

(NPE 메시지는 한 줄인데 접었다.)

- 진짜 원인은 "없는 회원: 42"인데, 예외로 남은 건 **`greet`의 NPE**다. `lookup`도 `IllegalArgumentException`도 스택에 없다. 로그에 메시지는 남았지만(`e.getMessage()`), 어느 줄에서 왜 났는지(스택)와 예외 종류는 사라졌다. 로그가 수천 줄이면 이 한 줄과 NPE를 이어 붙이기도 어렵다.
- 실패를 `null`(또는 `false`, 빈 리스트)로 바꿔 돌려주면, 실패는 **값처럼 위로 흘러가다가 엉뚱한 곳에서** 터진다. 터지는 곳이 멀수록 원인을 찾기 어렵다.
- 터지지 않으면 더 나쁘다. `false`를 아무도 확인하지 않으면 실패한 줄 모르고 다음 단계가 진행된다. 트랜잭션 안이라면 **실패한 몫만 빠진 채 나머지가 커밋된다.** [실패 신호 노트](../failure-signals/concept.md)가 그 장면을 MyBatis로 재현한다.

삼켜도 되는 경우는 "이 실패는 정말 없던 일로 해도 된다"고 말할 수 있을 때뿐이다. 그때도 로그에는 예외 객체를 통째로 남긴다(`log.warn("…", e)`, 마지막 인자가 예외면 스택까지 찍힌다 — [SLF4J FAQ](https://www.slf4j.org/faq.html#paramException)). 메시지만 남기면 5절 감싸기의 (b)(메시지만 붙여서 바꿔 던진 경우)와 같아진다.

</details>

---

## 7. 예외 번역 — SQLException이 DataAccessException이 되기까지

JDBC의 `SQLException`은 체크 예외다. 그런데 Spring(`JdbcTemplate`, MyBatis, JPA)으로 DB를 쓰면 `try-catch` 없이도 컴파일된다. 같은 실패를 두 길로 내 본다. H2 인메모리 DB에 `id = 1`을 넣어 두고, 또 `1`을 넣는다(중복 키).

실험 준비: `section7()`이 먼저 H2 인메모리 DB(`jdbc:h2:mem:ex7`, 사용자 `sa`, 비밀번호 없음)에 `member(id INT PRIMARY KEY)` 테이블을 만들고 `1`을 넣어 둔다. 그다음 (a) JDBC로 한 번, (b) `JdbcTemplate`으로 한 번 `1`을 또 넣고, 잡은 예외의 이름 · 부모 · cause를 찍는다. 출력의 `부모` 줄은 바로 위 부모부터 `Throwable`까지(`Object` 바로 앞까지) 찍는다.

```java
// ExceptionDemo.java · section7() · 일부 (catch 안은 줄임)
// (a) JDBC 그대로
try (Connection c = DriverManager.getConnection(url, "sa", "");
     Statement s = c.createStatement()) {
    s.execute("INSERT INTO member VALUES (1)");
} catch (SQLException e) { … }

// (b) Spring JdbcTemplate
try {
    jdbc.update("INSERT INTO member VALUES (1)");
} catch (DataAccessException e) { … }
```

**예측**: (b)에서 잡히는 예외의 이름은 무엇일까? 체크일까, 언체크일까? 원래의 `SQLException`은 어디로 갔을까?

적었으면 돌린다.

```bash
# ExceptionDemo.java · section7()
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.ExceptionDemo -Pargs=7
```

<details>
<summary>답 펼치기</summary>

```text
## 7절 · 같은 중복 키 INSERT, JDBC 로 한 번 · Spring 으로 한 번
  (a) JDBC 그대로
      잡은 예외   = JdbcSQLIntegrityConstraintViolationException
      SQLState    = 23505, 벤더 코드 = 23505
      언체크인가? = false
      부모        = SQLIntegrityConstraintViolationException
                    → SQLNonTransientException → SQLException
                    → Exception → Throwable
  (b) Spring JdbcTemplate
      잡은 예외   = DuplicateKeyException
      언체크인가? = true
      부모        = DataIntegrityViolationException
                    → NonTransientDataAccessException
                    → DataAccessException → NestedRuntimeException
                    → RuntimeException → Exception → Throwable
      cause       = JdbcSQLIntegrityConstraintViolationException
```

(부모 줄은 한 줄인데 접었다.)

- (a)는 H2 드라이버의 예외다. 부모를 따라가면 `SQLException` → `Exception`이라 **체크 예외**다. 무슨 실패인지는 `SQLState`(표준 규칙을 따르는 다섯 글자 코드. 앞 두 글자 23 = 무결성 제약 위반, H2는 유일 제약 위반에 23505를 준다)와 벤더 코드로 알아내야 한다([JDK 21 `SQLException` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.sql/java/sql/SQLException.html), [PostgreSQL 17 부록 A](https://www.postgresql.org/docs/17/errcodes-appendix.html)). 벤더 코드는 DB마다 다르고, SQLState도 DB마다 다를 수 있다(MySQL의 중복 키는 벤더 코드 1062, SQLState 23000 — [MySQL 8.4 오류 목록](https://dev.mysql.com/doc/mysql-errors/8.4/en/server-error-reference.html#error_er_dup_entry)).
- (b)는 **`DuplicateKeyException`**이다. 부모에 `RuntimeException`이 있어 **언체크**다. Spring이 `SQLException`을 받아 "무슨 실패인가"를 보고 알맞은 `DataAccessException` 자식으로 바꿨다. 이걸 **예외 번역**이라 한다([Spring Framework 6.2.19 레퍼런스 원본 "Using `SQLExceptionTranslator`"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/data-access/jdbc/core.adoc)).
- 원래 예외는 **cause로 붙어 있다.** 5절의 "바꿔 던질 때 cause를 넘긴다" 규칙을 Spring도 지킨다.

얻는 것은 셋이다.

1. **언체크라서** 모든 층이 `throws SQLException`을 달지 않아도 된다(3절 체크 예외와 언체크 예외).
2. **DB를 바꿔도 같은 이름이다.** H2의 23505도, MySQL의 1062도 `DuplicateKeyException`이 된다([Spring 6.2.19 `SQLStateSQLExceptionTranslator`](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-jdbc/src/main/java/org/springframework/jdbc/support/SQLStateSQLExceptionTranslator.java)의 `indicatesDuplicateKey`). MySQL로도 같은 결과가 나오는 걸 [실패 신호 노트](../failure-signals/concept.md)에서 확인한다.
3. **언체크라서 `@Transactional`이 롤백한다.** 서비스가 DB 오류를 잡지 않고 두기만 하면 롤백된다. 반대로 잡아서 삼키면 롤백되지 않는다. 예외가 하나 있다 → [실패 신호 5절 바깥에서 catch하면](../failure-signals/concept.md#5-바깥에서-catch하면--안쪽의-transactional이-가른다).

MyBatis(mybatis-spring)도 Spring의 예외 번역을 쓴다. 번역기 종류는 다르지만(`JdbcTemplate`은 SQLState · 예외 클래스로, MyBatis는 DB 오류 코드로 가른다 — [mybatis-spring 3.0.5 `MyBatisExceptionTranslator`](https://github.com/mybatis/spring/blob/mybatis-spring-3.0.5/src/main/java/org/mybatis/spring/MyBatisExceptionTranslator.java), [Spring 6.2.19 `sql-error-codes.xml`](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-jdbc/src/main/resources/org/springframework/jdbc/support/sql-error-codes.xml)) 중복 키는 똑같이 `DuplicateKeyException`이 된다. mapper 호출이 실패하면 `SQLException`이 아니라 `DataAccessException` 자식이 올라온다.

</details>

---

## 8. 다 했다면

### 할 수 있다

- [ ] 스택 트레이스에서 "무엇이"(첫 줄)와 "어디서"(첫 `at` · 내 패키지 첫 줄), 뿌리 원인(맨 아래 `Caused by`)을 찾을 수 있다
- [ ] 예외 이름을 보고 체크인지 언체크인지 2절 그림으로 가를 수 있다
- [ ] 체크 예외를 던지는 메서드를 부를 때 컴파일러가 무엇을 요구하는지, `throws`가 왜 위로 번지는지 3절 B · C로 설명할 수 있다
- [ ] try-with-resources 괄호에 무엇을 넣을 수 있는지(`AutoCloseable`) 말하고, 아닌 클래스를 넣었을 때 나는 컴파일 오류를 알아볼 수 있다(3절 조각 E)
- [ ] `finally` 안의 `return`이 왜 위험한지 말할 수 있다
- [ ] 예외를 바꿔 던질 때 cause를 넘기는 코드를 안 보고 쓸 수 있고, 안 넘기면 무엇이 사라지는지 5절 출력으로 보여 줄 수 있다
- [ ] 코드 리뷰에서 `catch (Exception e) { log.error(e.getMessage()); return null; }`을 보면 무엇이 문제인지 세 가지(위치 · 예외 종류가 사라짐, 엉뚱한 곳에서 터짐, 트랜잭션은 성공으로 앎)로 짚을 수 있다
- [ ] Spring으로 DB를 쓸 때 `SQLException`을 잡지 않아도 되는 이유를 한 문장으로 말할 수 있다

### 기억할 것 셋

- **체크 · 언체크** — 언어 차원에서는 컴파일러가 처리를 강제하느냐뿐이다. 둘 다 똑같이 올라간다. 다만 Spring 트랜잭션은 둘을 다르게 다룬다(아래 줄).
- **cause** — 바꿔 던질 때 두 번째 인자로 넘긴다. 안 넘기면 원인과 위치가 사라진다.
- **`@Transactional`** — 기본으로 언체크 예외에서만 롤백한다. 체크 예외 · `false` · 삼킨 예외는 커밋된다. 예외가 하나 있다 → [실패 신호 5절 바깥에서 catch하면](../failure-signals/concept.md#5-바깥에서-catch하면--안쪽의-transactional이-가른다).

### 지금은 건너뛰어도 되는 것

| 주제                                       | 이런 일이 생기면 펼친다                                                                                                                                   | 어디서                                                                                                                                                                                   |
| ------------------------------------------ | --------------------------------------------------------------------------------------------------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| 내 예외 계층 설계                          | 프로젝트에 비즈니스 예외를 새로 만들 때                                                                                                                   | Effective Java 10장                                                                                                                                                                      |
| `@ControllerAdvice` · 예외를 HTTP 응답으로 | API 에러 응답 형식을 정할 때 → [예외가 HTTP 응답이 될 때](../error-response/concept.md)                                                                   | Spring MVC 문서                                                                                                                                                                          |
| `InterruptedException` 처리                | 스레드를 기다리는 코드에서 이 예외를 잡을 때                                                                                                              | [06. 동시성](06-concurrency.md)                                                                                                                                                          |
| `Error`를 잡아도 되나                      | `OutOfMemoryError` 뒤에 앱을 살려 두고 싶을 때 (대개 안 된다)                                                                                             | [03. JVM](03-jvm.md)                                                                                                                                                                     |
| 예외 생성 비용                             | 예외를 흐름 제어에 쓰다가 느려졌을 때. 비용은 대부분 스택 트레이스 채우기다                                                                               | [`Throwable` 생성자 javadoc](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/Throwable.html#%3Cinit%3E%28java.lang.String,java.lang.Throwable,boolean,boolean%29) |
| 미리 만들어 둔 예외 재사용                 | 스택 트레이스가 던진 줄이 아니라 엉뚱한 줄을 가리킬 때. 트레이스는 `new` 한 줄을 가리킨다                                                                 | [`Throwable.fillInStackTrace`](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/Throwable.html#fillInStackTrace%28%29)                                             |
| 체크 예외에도 전역 롤백                    | 체크 예외를 많이 쓰는 코드라 `rollbackFor`를 매번 달기 번거로울 때. Spring 6.2부터 `@EnableTransactionManagement(rollbackOn = RollbackOn.ALL_EXCEPTIONS)` | [Spring 6.2.19 `RollbackOn` javadoc](https://docs.spring.io/spring-framework/docs/6.2.19/javadoc-api/org/springframework/transaction/annotation/RollbackOn.html)                         |

다음: [실패 신호 노트](../failure-signals/concept.md)에서 이 문서의 3 · 6 · 7절(체크 · 언체크, 삼키기, 예외 번역)이 실제 통합 저장 코드에서 어떻게 엮이는지 본다. 트랜잭션이 처음이면 [트랜잭션 학습판](../transactions/study.md)의 장면 3 ~ 5를 먼저 본다. 기초의 다음 장은 [09. 파일과 디스크](09-files-disk.md)다(그 문서 4절 `Too many open files`가 이 문서의 try-with-resources로 끝난다).

[기초 목차](README.md)
