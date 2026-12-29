# 03. JVM — 자바 코드가 실제로 실행되는 방식

`java -jar app.jar`를 치면 무슨 일이 일어나는지, 객체는 어디에 생기고 누가 치우는지, "첫 요청만 느리다"는 게 왜 그런지를 다룬다.

예제는 절마다 작은 클래스 하나다. `Counter` · `StackDepthDemo` · `GarbageDemo`는 레포의 `notes/basics` 패키지에 있어 Gradle로 돌리고, `Hot` · `OffHeap` · `MapLookup` · `Alloc`은 본문의 코드를 아무 폴더에 파일로 만들어 `java`로 돌린다.

> 이 문서가 받쳐 주는 노트: [1BRC](../one-billion-rows/concept.md) (JIT · GC · 할당), [스레드 모델](../thread-model/concept.md) (스레드 스택), [트랜잭션](../transactions/concept.md) (`count++`가 안전하지 않은 이유).

## 목차

1. [.java 에서 실행까지](#1-java-에서-실행까지)
2. [바이트코드 직접 보기](#2-바이트코드-직접-보기)
3. [인터프리터와 JIT — 첫 요청이 느린 이유](#3-인터프리터와-jit--첫-요청이-느린-이유)
4. [JVM 메모리 구조 — 힙 · 스택 · 그 밖](#4-jvm-메모리-구조--힙--스택--그-밖)
5. [객체와 참조 — `==` 와 `equals`](#5-객체와-참조---와-equals)
6. [가비지 컬렉션 — 안 쓰는 객체는 누가 치우나](#6-가비지-컬렉션--안-쓰는-객체는-누가-치우나)
7. [자주 보는 JVM 옵션과 도구](#7-자주-보는-jvm-옵션과-도구)
8. [정리](#8-정리)

---

## 1. .java 에서 실행까지

```text
 Counter.java ──javac──▶ Counter.class ──java──▶ JVM
 (사람이 쓴 코드)        (바이트코드)

 JVM 안에서
   ├─ 클래스 로더     .class 를 읽어 메모리에 올린다
   ├─ 인터프리터      바이트코드를 한 줄씩 해석해 실행
   ├─ JIT 컴파일러    자주 도는 부분을 기계어로 번역
   └─ GC              안 쓰는 객체를 치운다
```

- **javac**는 자바 코드를 CPU 기계어가 아니라 **바이트코드**로 번역한다. 바이트코드는 "가상의 CPU"용 명령어다.
- **JVM**(Java Virtual Machine)이 그 가상 CPU다([JVMS 21 1.2절](https://docs.oracle.com/javase/specs/jvms/se21/html/jvms-1.html#jvms-1.2)). 맥 · 윈도 · 리눅스용 JVM이 각각 있어서, 같은 `.class` 파일이 어디서나 돈다.
- **JDK** = JVM + 표준 라이브러리 + 개발 도구(javac, jshell, javap, jcmd...). 이 레포는 JDK 21(Corretto)을 쓴다.

Gradle로 빌드하면 `.class` 파일은 `build/classes/java/main/` 아래에 생긴다. Spring Boot의 [`bootJar`](https://docs.spring.io/spring-boot/3.5/gradle-plugin/packaging.html#packaging-executable.jars)는 이것들과 라이브러리 jar를 하나로 묶은 것이다.

---

## 2. 바이트코드 직접 보기

`Counter.java`(레포의 `src/main/java/com/example/demo/notes/basics/`)는 이렇게 생겼다.

```java
// notes/basics/Counter.java (package · 주석 줄은 뺐다)
public class Counter {
    private int count;

    public void increment() {
        count++;
    }

    public int add(int a, int b) {
        int sum = a + b;
        return sum;
    }
}
```

**직접 해 보기** — 컴파일한 뒤 `javap`(JDK에 포함된 역어셈블러)로 연다.

```bash
# notes/basics/Counter.java를 컴파일한다 (레포 루트에서)
./gradlew -q compileJava
```

```bash
# notes/basics/Counter.java · increment() · add()
javap -c -p build/classes/java/main/com/example/demo/notes/basics/Counter.class
```

```text
  public void increment();
    Code:
       0: aload_0
       1: dup
       2: getfield      #7                  // Field count:I
       5: iconst_1
       6: iadd
       7: putfield      #7                  // Field count:I
      10: return

  public int add(int, int);
    Code:
       0: iload_1
       1: iload_2
       2: iadd
       3: istore_3
       4: iload_3
       5: ireturn
```

출력 읽는 법: javap는 메서드마다 `Code:` 아래에 명령을 한 줄씩 찍는다(위에서는 앞쪽의 클래스 이름 · 필드 · 생성자 부분을 뺐다). 줄 앞 숫자는 그 명령이 메서드 바이트코드의 몇 번째 바이트에서 시작하는지다. 명령마다 길이가 달라서 `2 → 5`처럼 건너뛴다. `#7`은 상수 풀(클래스 파일 안의 상수 · 이름 표) 7번 칸이고, `// Field count:I`는 그 칸이 `int`(`I`) 필드 `count`라는 javap의 풀이다.

JVM은 **스택 머신**이다. 값을 "피연산자 스택"([JVMS 21 2.6.2절](https://docs.oracle.com/javase/specs/jvms/se21/html/jvms-2.html#jvms-2.6.2))에 쌓고(load), 꺼내서 계산하고(add), 결과를 다시 쌓는다.

`add(a, b)` 읽는 법:

| 명령       | 하는 일                            | 피연산자 스택 |
| ---------- | ---------------------------------- | ------------- |
| `iload_1`  | 지역 변수 1번(`a`)을 스택에 올린다 | `[a]`         |
| `iload_2`  | 지역 변수 2번(`b`)을 올린다        | `[a, b]`      |
| `iadd`     | 두 개를 꺼내 더하고 결과를 올린다  | `[a+b]`       |
| `istore_3` | 꺼내서 지역 변수 3번(`sum`)에 저장 | `[]`          |
| `iload_3`  | `sum`을 다시 올린다                | `[sum]`       |
| `ireturn`  | 꺼내서 돌려준다                    | `[]`          |

(지역 변수 0번은 `this`다. 인스턴스 메서드에는 항상 숨은 첫 번째 인자로 들어 있다 — [JVMS 21 2.6.1절](https://docs.oracle.com/javase/specs/jvms/se21/html/jvms-2.html#jvms-2.6.1).)

### `count++`는 한 줄이 아니다

`increment()`의 핵심은 이 세 단계다.

```text
getfield  count    ← ① 메모리에서 count 를 읽는다
iconst_1 / iadd    ← ② 1 을 더한다
putfield  count    ← ③ 결과를 메모리에 쓴다
```

자바 코드로는 한 줄이지만 **읽기 · 계산 · 쓰기 세 단계**다. 두 스레드가 동시에 이걸 실행하면 ①과 ③ 사이에 끼어들 수 있다.

```text
스레드 A: ① count 읽음 (5)
스레드 B: ① count 읽음 (5)
스레드 A: ② 6 계산 → ③ 6 저장
스레드 B: ② 6 계산 → ③ 6 저장      ← 두 번 더했는데 6
```

이게 **경쟁 조건**이고, DB에서 똑같은 일이 일어나는 게 **갱신 분실(lost update)** 이다.
"재고를 읽고 → 자바에서 1 빼고 → 저장"하는 코드는 `count++`와 정확히 같은 구조다. → [06. 동시성](06-concurrency.md), [트랜잭션 노트](../transactions/concept.md)

---

## 3. 인터프리터와 JIT — 첫 요청이 느린 이유

### 3-1. 처음엔 해석, 뜨거워지면 번역

JVM은 처음엔 바이트코드를 **한 줄씩 해석(인터프리트)** 해서 실행한다. 시작은 빠르지만 실행은 느리다.
메서드가 많이 불리거나 반복문이 많이 돌면("뜨거워지면") **JIT(Just-In-Time) 컴파일러**가 그 부분을 CPU 기계어로 번역한다.

| 단계        | 누가          | 특징                                                            |
| ----------- | ------------- | --------------------------------------------------------------- |
| 인터프리터  | JVM           | 바로 시작. 느림                                                 |
| C1 컴파일러 | JIT (빠른 쪽) | 수백 번([HotSpot `compiler_globals.hpp`](https://github.com/openjdk/jdk/blob/jdk-21-ga/src/hotspot/share/compiler/compiler_globals.hpp#L179)) 불리면 번역. 번역은 빠르고 결과는 적당히 빠름           |
| C2 컴파일러 | JIT (센 쪽)   | 수천~수만 번 불리면 번역. 번역은 오래 걸리지만 결과가 아주 빠름 |

[02. 운영체제 3-3절 자바 스레드 = OS 스레드](02-os.md#3-3-직접-해-보기--자바-스레드--os-스레드)의 스레드 목록에서 본 `C1 CompilerThread0`, `C2 CompilerThread0` 스레드가 이 번역 담당이다.

그래서

- 서버를 막 띄웠을 때 첫 몇 요청이 느리다(**워밍업**). 배포 직후 응답 시간 그래프가 튀는 이유 중 하나다.
- 성능을 잴 때는 몇 번 미리 돌린 뒤에 잰다. 이 레포의 측정 코드가 전부 워밍업을 하는 이유다.
- JIT는 실행 중에 본 것을 근거로 과감하게 최적화한다(메서드 붙여 넣기, 안 쓰는 코드 지우기). 근거가 틀리면 번역을 버리고 인터프리터로 돌아간다(deopt). → [1BRC 8절 JIT 깊게 보기](../one-billion-rows/concept.md#8-jit-깊게-보기--계층--osr--인라이닝--deopt)
- C2를 끄고 C1만 쓰면(`-XX:TieredStopAtLevel=1`) 처음 5초는 더 빨랐지만(7,259 vs 5,093건/초) 10초부터 뒤집혀, 오래 돌 때 처리량이 약 30% 낮았다. → [배포 생명주기 8-4절 C1만 쓰기](../deploy/concept.md#8-4-c1만-쓰기--처음-5초만-빠르다)

### 3-2. 직접 해 보기 — 스택 크기와 JIT의 흔적

`StackDepthDemo`는 스레드 스택 크기를 256KB → 1MB → 4MB 순서로 바꿔 가며, 끝없는 재귀가 몇 번째에서 `StackOverflowError`로 터지는지 센다.

**실험 준비** — `dive(a, b)`는 `long` 인자 둘을 받아 `depth`를 1 올리고 자기를 다시 부른다. 크기마다 그 스택 크기로 새 스레드를 만들어 돌리고, 넘친 순간의 `depth`를 한 줄 찍는다. 세 크기는 한 JVM 안에서 차례로 돈다. 명령의 `-Pmain`은 돌릴 클래스, `-Pjvm`은 JVM 옵션, `-Pargs`는 프로그램 인자를 넘기는 runMain 태스크의 속성이다(`build.gradle`).

```bash
# StackDepthDemo.java · main() — 태스크 정의는 build.gradle · runMain
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.StackDepthDemo
```

```text
스택   256 KB →    1,352 번째 호출에서 StackOverflowError
스택  1024 KB →   13,176 번째 호출에서 StackOverflowError
스택  4096 KB →   56,868 번째 호출에서 StackOverflowError
```

(JDK 21.0.10에서 6번 돌렸다. 1MB · 4MB는 매번 같았고, 256KB만 1,352 ~ 1,625로 흔들렸다.)

**먼저 맞혀 보자.** JIT을 끄고(`-Xint`) 돌리면 세 숫자는 늘까, 줄까?

```bash
# StackDepthDemo.java · main() — JIT을 끄고
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.StackDepthDemo \
  -Pjvm=-Xint
```

<details><summary>결과와 읽는 법</summary>

| 실행                         | 256KB         | 1MB    | 4MB             |
| ---------------------------- | ------------- | ------ | --------------- |
| 기본 (6번)                   | 1,352 ~ 1,625 | 13,176 | 56,868          |
| `-Xint`, JIT 끔 (3번)        | 1,352         | 7,905  | 34,120          |
| 순서를 거꾸로, 4MB부터 (3번) | 2,254         | 13,176 | 55,353 ~ 56,147 |

- 같은 1MB인데 JIT을 끄면 7,905번에서 넘친다. 인터프리터로 도는 호출은 **프레임**(호출 한 번이 스택에 남기는 칸)이 크고, JIT이 번역한 코드는 프레임이 작다.
- 256KB는 맨 먼저 돌아서 재귀가 대부분 인터프리터 상태에서 끝난다. 그래서 기본 실행과 `-Xint`가 거의 같다. 데워진 뒤에 돌리면(배열 순서만 바꾼 판) 2,254번까지 간다.
- 데워진 뒤에는 스택 크기에 거의 비례한다(1MB → 4MB가 4.3배). 256KB → 1MB만 크게 벌어지는 건 데워짐 차이에 더해, 크기와 상관없이 떼이는 몫이 있어서로 보인다. `-Xint`의 세 값은 약 100KB를 빼고 나머지에 비례한다고 놓으면 맞아떨어진다. 잰 값이 아니라 세 값에서 거꾸로 계산한 것이다.
- 같은 메서드라도 **지금 어떤 모드로 도느냐에 따라 비용이 다르다.**

</details>

### 3-3. 직접 해 보기 — 계층 컴파일과 OSR

아무 폴더에 `Hot.java`를 만든다.

```java
// Hot.java — 직접 만드는 실습 파일 (레포에 없음)
public class Hot {
    static int square(int x) { return x * x; }

    public static void main(String[] args) {
        long sum = 0;
        for (int i = 0; i < 100_000_000; i++) {
            sum += square(i);
        }
        System.out.println(sum);
    }
}
```

**실험 준비** — `square`를 1억 번 부르는 루프 하나뿐이다. 명령은 넷이다. 컴파일, JIT 기록(`-XX:+PrintCompilation`)에서 `Hot::` 줄만 보기, 기본과 `-Xint`로 걸린 시간 재기(`time`).

**먼저 맞혀 보자.** (가) `main`은 딱 한 번 불린다. "많이 불려야 번역한다"면 `main`의 루프는 끝까지 인터프리터로 돌까? (나) JIT을 끄면(`-Xint`) 몇 배 느려질까?

```bash
# Hot.java · main() — 위에서 만든 파일 (레포에 없음)
javac Hot.java
java -XX:+PrintCompilation Hot | grep 'Hot::'
time java Hot
time java -Xint Hot
```

<details><summary>결과와 읽는 법</summary>

```text
34    6       3       Hot::square (4 bytes)
35    7       4       Hot::square (4 bytes)
35    6       3       Hot::square (4 bytes)   made not entrant
36    8 %     3       Hot::main @ 4 (32 bytes)
36    9       3       Hot::main (32 bytes)
36   10 %     4       Hot::main @ 4 (32 bytes)
39    8 %     3       Hot::main @ 4 (32 bytes)   made not entrant
75   10 %     4       Hot::main @ 4 (32 bytes)   made not entrant
```

열은 시각(ms) · 컴파일 번호 · 표시 · **레벨** · 메서드다. 레벨 0은 인터프리터(호출 · 반복 횟수를 센다), 1 ~ 3은 C1(3은 분기 방향 · 타입 기록, 곧 프로파일을 넣는다), 4는 C2(프로파일을 근거로 공격적 최적화)다([HotSpot `compilationPolicy.hpp`](https://github.com/openjdk/jdk/blob/jdk-21-ga/src/hotspot/share/compiler/compilationPolicy.hpp#L37)).

- `square`: 34ms에 레벨 3, 35ms에 레벨 4. C2 버전이 생기자 C1 버전은 **made not entrant**(새 호출은 받지 않음)가 됐다. 보통 경로는 0 → 3 → 4다. (돌릴 때마다 조금 다르다. 한 번은 `square`가 레벨 2로 먼저 갔다.)
- (가) `%`가 **OSR**(On-Stack Replacement)이다. 메서드가 끝나길 기다리지 않고 **도는 중인 루프**를 번역된 코드로 갈아 끼운다. `@ 4`는 바이트코드 4번(루프 시작, `javap -c Hot`으로 확인)에서 갈아탔다는 뜻이다. 한 번 불린 `main`도 36ms에 C2로 넘어갔다.
- 75ms의 마지막 줄은 **deopt**다. C2는 루프가 한 번도 끝난 적이 없는 걸 보고 "탈출 경로는 안 쓴다"고 가정해 번역했다. 1억 번째에 루프가 끝나자 가정이 깨져 인터프리터로 돌아갔다. `java -Xlog:deoptimization=debug Hot`으로 보면 이유는 `unstable_if`(드물다던 분기가 실행됨), 위치는 바이트코드 7번(`if_icmpge`, 루프 탈출 비교)이다.
- (나) 기본 0.09 ~ 0.10초, `-Xint` 2.28 ~ 2.46초(각 3번, JVM 시작 포함). **약 25배**다.
- 덧붙여, JIT은 `System.arraycopy` · `Math.sqrt` · `Unsafe.getLong` 같은 일부 메서드를 호출하지 않고 미리 준비한 기계어 몇 줄로 바꿔 넣는다. 이걸 **인트린식**(intrinsic)이라 한다([HotSpot `vmIntrinsics.hpp`](https://github.com/openjdk/jdk/blob/jdk-21-ga/src/hotspot/share/classfile/vmIntrinsics.hpp)).

</details>

이 개념은 [1BRC 8-1 ~ 8-3절](../one-billion-rows/concept.md#8-1-계층형-컴파일-tiered-compilation)(계층 · OSR · deopt) · [7-1절](../one-billion-rows/concept.md#7-1-unsafegetlong주소--범위-검사-없는-메모리-읽기)(인트린식)에서 쓴다.

---

## 4. JVM 메모리 구조 — 힙 · 스택 · 그 밖

```text
┌─ JVM 프로세스 ────────────────────────────────────────────────────┐
│                                                                   │
│  힙 (-Xmx 로 최대 크기 지정, 모든 스레드가 공유)                  │
│   ┌─ Young ────────────────┐  ┌─ Old ──────────────────────────┐  │
│   │ 새로 만든 객체          │  │ 오래 살아남은 객체             │  │
│   └────────────────────────┘  └────────────────────────────────┘  │
│                                                                   │
│  스레드마다 스택 (-Xss, 기본 1 ~ 2MB)                             │
│   [main 스택] [worker-1 스택] [worker-2 스택] ...                 │
│    └ 프레임: 메서드 하나 호출 = 한 칸 (지역 변수, 인자, 돌아갈 곳) │
│                                                                   │
│  메타스페이스: 클래스 정보 (필드 · 메서드 목록, 바이트코드)       │
│  코드 캐시:   JIT 가 번역한 기계어                                │
│  힙 밖 메모리: 다이렉트 버퍼, mmap 한 파일 (1BRC V4)              │
└───────────────────────────────────────────────────────────────────┘
```

코드 한 줄이 어디로 가는지(`Order`는 설명용으로 지어낸 주문 클래스다):

```java
// 설명용 예시 (레포에 없음)
void order() {
    int qty = 3;                    // 값 3            → 스택 (이 메서드 프레임)
    Order o = new Order(qty);       // 변수 o (주소)   → 스택
                                    // Order 객체 본체 → 힙
}                                   // 메서드 끝 → 프레임 사라짐 → o 도 사라짐
                                    // 객체는 아무도 안 가리키게 됨 → GC 대상
```

| 영역         | 무엇이                        | 누구 것            | 넘치면                              |
| ------------ | ----------------------------- | ------------------ | ----------------------------------- |
| 스택         | 지역 변수, 인자, 호출 기록    | 스레드마다 하나    | `StackOverflowError` (재귀 무한, [JVMS 21 2.5.2절](https://docs.oracle.com/javase/specs/jvms/se21/html/jvms-2.html#jvms-2.5.2)) |
| 힙           | `new`로 만든 모든 객체 · 배열 | 모든 스레드가 공유 | `OutOfMemoryError: Java heap space` ([JVMS 21 2.5.3절](https://docs.oracle.com/javase/specs/jvms/se21/html/jvms-2.html#jvms-2.5.3)) |
| 메타스페이스 | 클래스 정보                   | JVM 전체           | `OutOfMemoryError: Metaspace` ([문제 해결 가이드 3장](https://docs.oracle.com/en/java/javase/21/troubleshoot/troubleshooting-memory-leaks.html)) |

**스택은 각자, 힙은 공유** — 이게 동시성 문제의 출발점이다. 지역 변수는 다른 스레드가 볼 수 없어서 안전하고, 힙의 객체(특히 싱글톤 빈의 필드)는 여러 스레드가 동시에 만질 수 있어서 위험하다. Spring 빈에 **요청마다 바뀌는 값**을 필드로 두면 안 되는 이유가 이것이다(빈은 기본이 싱글톤이고, 싱글톤은 상태 없는 빈에 쓰라고 한다 — [Spring Framework 6.2 빈 스코프 문서](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/core/beans/factory-scopes.adoc)). 생성자로 주입받는 `final` 필드는 한 번 정해지고 바뀌지 않으니 괜찮다.

### 4-1. 힙 밖 메모리 — 다이렉트 버퍼 · Unsafe · MemorySegment

**먼저 맞혀 보자.** 힙을 64MB로 잡고 32MB 버퍼를 두 번 만든다. `ByteBuffer.allocate`와 `ByteBuffer.allocateDirect`는 힙 사용량을 각각 얼마나 늘릴까? 16바이트짜리 메모리의 12번 바이트부터 8바이트를 읽으면?

**실험 준비** — 아래 `OffHeap.java`를 아무 폴더에 만든다. 힙은 `-Xmx64m`이다. 단계마다 `heapMB()`가 `System.gc()`를 부른 뒤 힙 사용량(MB)을 한 줄 찍는다: 시작 → `allocate` 32MB 뒤 → `allocateDirect` 32MB 뒤. 이어서 힙 밖 16바이트를 잡아 8번 바이트부터 `42`를 쓰고, 8번과 12번에서 `long`을 하나씩 읽어 찍는다. 예외가 나면 그 이름을 `→` 뒤에 찍는다.

```java
// OffHeap.java — 직접 만드는 실습 파일 (레포에 없음)
import java.lang.foreign.*;
import java.nio.ByteBuffer;

public class OffHeap {
    static long heapMB() {
        System.gc();
        var r = Runtime.getRuntime();
        return (r.totalMemory() - r.freeMemory()) >> 20;
    }

    public static void main(String[] args) {
        System.out.println("시작:           힙 " + heapMB() + " MB");
        var heap = ByteBuffer.allocate(32 << 20);            // 32MB
        System.out.println("allocate:       힙 " + heapMB() + " MB");
        var direct = ByteBuffer.allocateDirect(32 << 20);    // 32MB
        System.out.println("allocateDirect: 힙 " + heapMB() + " MB");
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment seg = arena.allocate(16);  // 힙 밖 16바이트
            seg.set(ValueLayout.JAVA_LONG, 8, 42L);  // 8..15번 바이트에 쓰기
            System.out.println("8번부터: " + seg.get(ValueLayout.JAVA_LONG, 8));
            System.out.println("12번부터: "
                    + seg.get(ValueLayout.JAVA_LONG, 12));
        } catch (IndexOutOfBoundsException e) {
            System.out.println("→ " + e.getClass().getSimpleName());
        }
    }
}
```

```bash
# OffHeap.java · main() — 위에서 만든 파일 (레포에 없음)
# JDK 21에서 MemorySegment(FFM API)는 미리보기라 --enable-preview 가 필요하다
# (JDK 22부터 정식)
java --enable-preview --source 21 -Xmx64m OffHeap.java
```

<details><summary>결과와 읽는 법</summary>

```text
시작:           힙 6 MB
allocate:       힙 36 MB
allocateDirect: 힙 36 MB
8번부터: 42
→ IndexOutOfBoundsException
```

- `allocateDirect`는 힙 밖(운영체제에서 직접 받은 메모리)에 잡혀서([JDK 21 `ByteBuffer` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/nio/ByteBuffer.html#direct)) 힙 사용량이 그대로다. GC가 옮기지 않으니 **주소가 고정**된다. 그래서 파일 · 소켓 I/O 때 복사를 한 번 덜 하고, 주소로 바로 읽을 수도 있다.
- 힙 밖이라고 한도가 없지는 않다. 같은 `-Xmx64m`에서 `allocateDirect(100MB)`는 `OutOfMemoryError: Cannot reserve 104857600 bytes of direct buffer memory (allocated: 8192, limit: 67108864)`로 죽었다. 따로 정하지 않으면 한도가 대략 `-Xmx`와 같고(정확히는 `Runtime.maxMemory()`([JDK 21 `VM.java`](https://github.com/openjdk/jdk/blob/jdk-21-ga/src/java.base/share/classes/jdk/internal/misc/VM.java#L261)). 이 G1 실행에서는 64MB 그대로였다), `-XX:MaxDirectMemorySize=200m`을 주자 통과했다.
- 힙 밖 메모리를 읽는 길은 셋이다. 차이는 **범위 검사**다.

| 방법                                   | 범위 검사                                          | 비고                                                                    |
| -------------------------------------- | -------------------------------------------------- | ----------------------------------------------------------------------- |
| `ByteBuffer.allocateDirect` + `get(i)` | 있음 (`IndexOutOfBoundsException`)                 | 오래된 표준 API. 인덱스가 `int`라 한 버퍼에 2GB까지                     |
| `sun.misc.Unsafe.getLong(주소)`        | **없음.** 주소를 잘못 계산하면 JVM이 통째로 죽는다 | JDK 내부용. 메모리 접근 메서드는 JDK 23에서 제거 예정으로 지정([JEP 471](https://openjdk.org/jeps/471)) |
| `MemorySegment` (FFM API)              | 있음 (위 결과). JIT이 루프에서 대부분 지운다       | `Unsafe`를 대신할 정식 API([JEP 454](https://openjdk.org/jeps/454))                                              |

</details>

이 개념은 [1BRC 7-1절](../one-billion-rows/concept.md#7-1-unsafegetlong주소--범위-검사-없는-메모리-읽기)(Unsafe · MemorySegment) · [9-3절](../one-billion-rows/concept.md#9-3-v6--둘의-장점만)(`allocateDirect`)에서 쓴다.

---

## 5. 객체와 참조 — `==` 와 `equals`

자바 변수에는 두 종류가 있다([JLS 21 4.1절](https://docs.oracle.com/javase/specs/jls/se21/html/jls-4.html#jls-4.1)).

- **기본형**(`int`, `long`, `double`, `boolean` ...): 변수에 **값 자체**가 들어 있다.
- **참조형**(나머지 전부: `String`, `Integer`, `Order` ...): 변수에 **객체가 있는 곳의 주소**가 들어 있다.

그래서 `==`는 참조형에서 "같은 객체인가(주소가 같나)"를 비교하고([JLS 21 15.21.3절](https://docs.oracle.com/javase/specs/jls/se21/html/jls-15.html#jls-15.21.3)), `equals`는 "내용이 같은가"를 비교한다.

`jshell`(JDK에 든 대화형 셸)에서 한 줄씩 쳐 본다. `$3 ==> true`는 jshell이 그 결과에 `$3`이라는 이름을 붙였고 값이 `true`라는 뜻이다(번호는 jshell이 차례로 매긴다).

```text
jshell> Integer a = 127, b = 127;
jshell> a == b
$3 ==> true
jshell> Integer c = 128, d = 128;
jshell> c == d
$6 ==> false
jshell> c.equals(d)
$7 ==> true
jshell> String s1 = "hi", s2 = new String("hi");
jshell> s1 == s2
$10 ==> false
jshell> s1.equals(s2)
$11 ==> true
```

127은 `true`인데 128은 `false`다. `Integer`는 -128~127을 미리 만들어 두고 재사용(캐시)하기 때문에([JDK 21 `Integer.valueOf` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/Integer.html#valueOf(int))) 그 범위에서만 우연히 같은 객체다.
**참조형 비교는 항상 `equals`.** JPA 엔티티의 `Long id`를 `==`로 비교하는 버그가 실무에서 흔하다.

`int` 대신 `Integer`를 쓰면 객체가 하나씩 생긴다(박싱). 수천만 번 반복하는 코드에서는 이게 큰 비용이 된다 → [1BRC 3절 V0 → V1: 객체 하나의 값](../one-billion-rows/concept.md#3-v0--v1-객체-하나의-값--할당--문자열--double).

### 5-1. HashMap이 한 번 찾을 때 — 칸 · 해시 · 충돌

`HashMap`은 속에 배열 하나(칸, bucket)를 두고 이렇게 찾는다([JDK 21 `HashMap.java`의 `hash()`](https://github.com/openjdk/jdk/blob/jdk-21-ga/src/java.base/share/classes/java/util/HashMap.java#L336)).

```text
key.hashCode() → 섞기 h ^ (h >>> 16) → & (칸 수 - 1) = 칸 번호
 → 그 칸의 Node 를 따라가며 key.equals(...) 로 맞는 것을 찾는다
```

**먼저 맞혀 보자.** (가) 칸이 16개일 때 `"Seoul"`과 `"Busan"`은 몇 번 칸에 들어갈까? (나) 필드가 하나도 없는 `new Object()`는 몇 바이트일까?

**실험 준비** — 아래 `MapLookup.java`를 아무 폴더에 만든다. 앞 네 줄은 키 넷의 `hashCode`와 16칸 기준 칸 번호다. 다음 줄은 `new Object()` 100만 개를 만드는 동안 이 스레드가 힙에 할당한 바이트를 개수로 나눈 값이다. 마지막 줄은 칸 수를 넉넉히(`2 * n`) 잡은 `HashMap`에 이미 있는 객체를 키 · 값으로 넣을 때, `put` 한 번마다 새로 할당된 바이트다.

```java
// MapLookup.java — 직접 만드는 실습 파일 (레포에 없음)
public class MapLookup {
    static long allocated() {   // 이 스레드가 지금까지 힙에 할당한 바이트 수
        return ((com.sun.management.ThreadMXBean)
                java.lang.management.ManagementFactory.getThreadMXBean())
                .getThreadAllocatedBytes(Thread.currentThread().threadId());
    }

    public static void main(String[] args) {
        for (String k : java.util.List.of("Seoul", "Busan", "Aa", "BB")) {
            int h = k.hashCode();
            System.out.printf("%-6s hashCode=%9d  칸(16칸 기준)=%2d%n",
                    k, h, (h ^ (h >>> 16)) & 15);
        }
        int n = 1_000_000;
        Object[] keep = new Object[n];
        long a0 = allocated();
        for (int i = 0; i < n; i++) keep[i] = new Object();
        System.out.printf("new Object(): %d 바이트%n", (allocated() - a0) / n);

        var m = new java.util.HashMap<Object, Object>(2 * n);
        m.put(keep[0], keep[0]);  // 첫 put 때 칸 배열이 생긴다
        long b0 = allocated();
        // 키 · 값은 이미 있는 객체
        for (int i = 1; i < n; i++) m.put(keep[i], keep[i]);
        System.out.printf("put 한 번마다 새로 생기는 것: %d 바이트%n",
                (allocated() - b0) / (n - 1));
    }
}
```

```bash
# MapLookup.java · main() — 위에서 만든 파일 (레포에 없음)
java MapLookup.java
```

<details><summary>결과와 읽는 법</summary>

```text
Seoul  hashCode= 79771540  칸(16칸 기준)= 5
Busan  hashCode= 64551565  칸(16칸 기준)= 5
Aa     hashCode=     2112  칸(16칸 기준)= 0
BB     hashCode=     2112  칸(16칸 기준)= 0
new Object(): 16 바이트
put 한 번마다 새로 생기는 것: 32 바이트
```

- (가) `Seoul`과 `Busan`은 해시값이 다른데 둘 다 5번 칸이다. 칸이 16개면 섞은 값(`h ^ (h >>> 16)`)의 아래 4비트만 보기 때문이다. 원래 해시의 아래 4비트는 4와 13으로 다르다. `Aa`와 `BB`는 해시값부터 같다. 한 칸에 여럿이 모이는 게 **충돌**이고, 충돌하면 그 칸의 Node를 차례로 따라가며 `equals`로 하나씩 비교한다. `equals`와 `hashCode`를 늘 같이 재정의하는 이유다. 충돌을 줄이려고 HashMap은 원소 수가 칸 수의 75%를 넘으면 칸을 두 배로 늘린다(load factor 0.75, [JDK 21 `HashMap` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/HashMap.html)).
- (나) 필드가 없어도 **16바이트**다. 모든 객체 앞에 **객체 헤더**(12바이트: 해시 · 락 · GC 나이 + 클래스 주소, [JEP 450의 현재 헤더 설명](https://openjdk.org/jeps/450))가 붙고, 크기를 8바이트 단위로 맞춘다.
- `put` 한 번마다 **Node 객체 32바이트**(헤더 + hash · key · value · next)가 새로 생긴다. 키 · 값 객체와 칸 배열(칸 하나에 참조 4바이트, 힙 32GB 미만일 때 — [HotSpot 가이드의 Compressed Oops](https://docs.oracle.com/en/java/javase/21/vm/java-hotspot-virtual-machine-performance-enhancements.html))은 또 따로다.
- 그래서 키 하나 찾는 데 칸 배열 → Node → 키 객체 → 값 객체로 **주소를 여러 번 건너뛴다**. 객체가 힙 여기저기 흩어져 있으면 그때마다 캐시 미스가 날 수 있다.

</details>

이 개념은 [1BRC 5-1절](../one-billion-rows/concept.md#5-1-hashmapstring-agg가-한-번-찾을-때)(`HashMap`이 한 번 찾을 때) · [5-2절](../one-billion-rows/concept.md#5-2-v3의-테이블)(V3의 테이블) · [7-3절](../one-billion-rows/concept.md#7-3-해시도-8바이트씩)(해시도 8바이트씩)에서 쓴다.

---

## 6. 가비지 컬렉션 — 안 쓰는 객체는 누가 치우나

### 6-1. "안 쓴다"의 정의 — 닿을 수 없으면 쓰레기

C 언어는 `free()`로 직접 메모리를 반납한다. 자바는 **GC**(Garbage Collector)가 알아서 치운다.
GC는 "**GC 루트**에서 참조를 따라가서 닿을 수 있는 객체는 살아 있다, 나머지는 쓰레기"로 판단한다. 살아 있는 객체에서 닿을 수 없으면 쓰레기라는 정의는 [GC 튜닝 가이드 3장](https://docs.oracle.com/en/java/javase/21/gctuning/garbage-collector-implementation1.html)에 있다.

```text
 GC 루트 (스택의 지역 변수, static 필드, 실행 중인 스레드 ...)
   │
   ├──▶ 주문 목록 ──▶ 주문1 ──▶ 상품A          ← 살아 있음
   │
   └──▶ 캐시(static Map) ──▶ 옛날 데이터 ...   ← 살아 있음 (안 쓰는데도!)

        고아가 된 임시 문자열들                 ← 쓰레기 → 치움
```

그래서 **자바의 메모리 누수 = 안 쓰는 객체를 누군가 계속 가리키고 있는 것**이다. 끝없이 커지는 `static Map` 캐시, 지우지 않는 리스너 목록이 단골이다.

### 6-2. 세대 — 대부분의 객체는 금방 죽는다

실제 프로그램을 재 보면 객체 대부분은 만들어지고 곧바로 버려진다(요청 하나 처리하는 동안 쓴 임시 객체들).
그래서 힙을 **Young**(새 객체)과 **Old**(오래 산 객체)로 나눈다.

- Young이 차면 Young만 훑는다(**Minor GC / Young GC**). 대부분 죽어 있으니 살아 있는 몇 개만 옮기고 나머지는 통째로 비운다. 빠르다.
- 여러 번 살아남은 객체는 Old로 옮긴다.
- Old가 차 가면 G1(CPU 2개 이상 · 메모리 1792MB 이상인 server-class 기계의 기본 GC, [GC 튜닝 가이드 2장 Ergonomics](https://docs.oracle.com/en/java/javase/21/gctuning/ergonomics1.html))은 앱을 거의 세우지 않은 채 살아 있는 객체를 표시해 두고, 다음 Young GC 때 Old 일부도 같이 치운다(**Mixed GC**, [GC 튜닝 가이드 7장 G1](https://docs.oracle.com/en/java/javase/21/gctuning/garbage-first-g1-garbage-collector1.html)).
- 그래도 못 따라가서 Old가 꽉 차면 전체를 멈추고 훑는다(**Full GC**). 느리다. [6-4절 정상 vs 누수](#6-4-직접-해-보기--정상-vs-누수)의 누수 실험에서 한 번에 40 ~ 70ms씩 멈춘 `Pause Full`이 이 경우다.

### 6-3. Stop-the-world

GC가 객체를 옮기는 동안은 애플리케이션 스레드를 잠깐 **전부 멈춘다**(stop-the-world, STW). Serial · Parallel · G1 기준이다. ZGC는 옮기는 일도 앱과 동시에 해서 멈춤이 아주 짧다([6-5절 GC 종류](#6-5-gc-종류) 표, [GC 튜닝 가이드 9장 ZGC](https://docs.oracle.com/en/java/javase/21/gctuning/z-garbage-collector2.html)). 로그의 `Pause`가 그 시간이다.
이 시간이 길면 그동안 들어온 요청이 전부 늦어진다.

### 6-4. 직접 해 보기 — 정상 vs 누수

`GarbageDemo`는 `"order-" + i` 문자열을 2천만 개 만들고, 1만 개 중 1개만 리스트에 남긴다. 힙을 64MB로 작게 잡고 GC 로그를 켠다.

**실험 준비** — 레포의 `GarbageDemo`(`notes/basics` 패키지)다. 문자열은 루프 안에서 하나씩 만들고 바로 버린다(1만 번째마다 하나만 `kept` 리스트에 넣는다). 루프가 끝나면 만든 개수 · 남긴 개수 · 걸린 ms를 한 줄 찍는다. 그 사이에 GC가 돌 때마다 JVM이 로그를 한 줄씩 찍는다.

```bash
# GarbageDemo.java · main() — 태스크 정의는 build.gradle · runMain
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.GarbageDemo \
  -Pjvm='-Xmx64m -Xlog:gc::uptime'
```

```text
[0.008s] Using G1
[0.172s] GC(0) Pause Young (Normal) (G1 Evacuation Pause) 24M->1M(64M) 0.808ms
[0.193s] GC(1) Pause Young (Normal) (G1 Evacuation Pause) 38M->1M(64M) 0.749ms
[0.208s] GC(2) Pause Young (Normal) (G1 Evacuation Pause) 38M->1M(64M) 0.723ms
[0.220s] GC(3) Pause Young (Normal) (G1 Evacuation Pause) 38M->1M(64M) 0.484ms
...
[0.531s] GC(27) Pause Young (Normal) (G1 Evacuation Pause) 38M->1M(64M) 0.684ms
[0.545s] GC(28) Pause Young (Normal) (G1 Evacuation Pause) 38M->1M(64M) 0.492ms
만든 문자열 20,000,000개, 살려 둔 것 2,000개, 440 ms
```

출력 읽는 법: 첫 줄 `Using G1`은 이번 실행이 고른 GC다. 줄 앞 `[0.172s]`는 JVM이 뜬 뒤 지난 시간(`::uptime`), `GC(0)`은 이 실행의 몇 번째 GC인지(0부터), `Pause Young (Normal) (G1 Evacuation Pause)`는 멈춘 GC의 종류와 원인이다. `...`는 같은 모양의 줄을 줄인 것이고, 마지막 줄만 프로그램이 찍는다.
`38M->1M(64M) 0.749ms` = GC 전 힙 사용 38MB → GC 후 1MB (힙 전체 64MB), 멈춘 시간 0.75ms.
약 1GB(29번 × 약 37MB)의 객체를 만들었지만 매번 거의 다 죽어 있어서 Young GC 29번, 한 번에 1ms도 안 멈췄다. **금방 버려지는 객체는 싸다.**

이번엔 `leak` 인자를 줘서 2천만 개를 **전부** 리스트에 들고 있게 한다.

```bash
# GarbageDemo.java · main() — leak 인자: 만든 것을 전부 들고 있는다
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.GarbageDemo \
  -Pjvm='-Xmx64m -Xlog:gc::uptime' -Pargs=leak
```

```text
[0.008s] Using G1
[0.204s] GC(0) Pause Young (Normal) (G1 Evacuation Pause) 31M->29M(64M) 42.196ms
[0.244s] GC(3) Pause Young (Normal) (G1 Evacuation Pause) 49M->49M(64M) 10.764ms
[0.249s] GC(4) Pause Young (Normal) (G1 Evacuation Pause) 52M->53M(64M) 3.657ms
...
[0.301s] GC(8) Pause Full (G1 Compaction Pause) 58M->48M(64M) 43.278ms
...
[0.486s] GC(19) Pause Full (G1 Compaction Pause) 63M->63M(64M) 53.927ms
[0.556s] GC(20) Pause Full (G1 Compaction Pause) 63M->63M(64M) 69.772ms
...
Exception in thread "main" java.lang.OutOfMemoryError: Java heap space
```

(긴 줄 몇 개는 `...`로 줄였다.)

- `31M->29M` — GC를 해도 거의 안 줄어든다. 전부 살아 있으니까.
- 그러다 `Pause Full`이 연달아 나온다. 한 번에 40 ~ 70ms씩 멈춘다.
- `63M->63M` — Full GC로도 못 비우면 결국 `OutOfMemoryError`.

운영 서버에서 "응답이 점점 느려지다가 죽는다"는 증상이 이 모양이다. GC 로그에서 **GC 후 크기가 계속 올라가고 Full GC가 잦아지면** 누수를 의심한다.

### 6-5. GC 종류

| GC       | 특징                                                                                                                          | 언제                           |
| -------- | ----------------------------------------------------------------------------------------------------------------------------- | ------------------------------ |
| Serial   | 스레드 하나로 치움([GC 튜닝 가이드 5장](https://docs.oracle.com/en/java/javase/21/gctuning/available-collectors.html))                                                                                                            | 아주 작은 힙, 컨테이너 CPU 1개 |
| Parallel | 여러 스레드로 몰아서 치움. 총처리량 최고, 멈춤은 길 수 있음                                                                   | 배치 작업                      |
| **G1**   | 힙을 조각(region)으로 나눠 조금씩. 멈춤 목표([기본 200ms](https://docs.oracle.com/en/java/javase/21/docs/specs/man/java.html#advanced-garbage-collection-options-for-java))                                                                      | **JDK 9+ 기본**(server-class 기계. CPU 1개거나 메모리 1792MB 미만이면 Serial). 대부분의 서버 |
| ZGC      | 거의 모든 일을 앱과 동시에. 멈춤이 1ms 안팎                                                                                   | 큰 힙 + 응답 시간이 중요할 때  |
| Epsilon  | 아무것도 치우지 않는다. 힙이 차면 OOM으로 죽는다. 실험용 옵션이라 `-XX:+UnlockExperimentalVMOptions -XX:+UseEpsilonGC`로 켠다([JEP 318](https://openjdk.org/jeps/318)) | GC 비용 재기, 아주 짧은 작업   |

비교 실측은 [1BRC 10절 GC 비교](../one-billion-rows/concept.md#10-gc-비교--serial--parallel--g1--zgc--epsilon).

### 6-6. 할당 경로 — TLAB과 Eden

`new`로 만든 객체는 Young 안의 **Eden**에 생긴다. 스레드 여럿이 Eden 한 곳을 두고 다투지 않도록, JVM은 스레드마다 Eden의 한 토막을 미리 떼어 준다. 이게 **TLAB**(Thread-Local Allocation Buffer)이다([`-XX:+UseTLAB`](https://docs.oracle.com/en/java/javase/21/docs/specs/man/java.html#advanced-garbage-collection-options-for-java)). 자기 토막 안에서는 "다음 빈 자리" 포인터를 객체 크기만큼 밀기만 하면 끝이다(bump-the-pointer, [HotSpot `ThreadLocalAllocBuffer::allocate`](https://github.com/openjdk/jdk/blob/jdk-21-ga/src/hotspot/share/gc/shared/threadLocalAllocBuffer.inline.hpp)). 토막이 차면 새 토막을 받고, Eden이 다 차면 Young GC가 돈다.

```text
 Eden  [ 스레드1의 TLAB ■■■■▷      ][ 스레드2의 TLAB ■■▷        ][ ... ]
                            ↑ 다음 빈 자리 — new 는 이 포인터를 밀 뿐
```

**먼저 맞혀 보자.** `new byte[16]` 1억 번은 몇 ms 걸릴까? TLAB을 끄면(`-XX:-UseTLAB`) 몇 배가 될까?

**실험 준비** — 아래 `Alloc.java`를 아무 폴더에 만든다. `new byte[16]` 1억 번을 한 바퀴로 세 바퀴 돌고, 바퀴마다 걸린 ms와 한 번에 걸린 ns를 한 줄 찍는다. 힙은 256MB로 고정한다(`-Xms` = `-Xmx`). 첫째 명령은 기본, 둘째는 TLAB을 끈 것이고, 셋째는 GC 로그에서 `Pause Young` 줄 수만 센다.

```java
// Alloc.java — 직접 만드는 실습 파일 (레포에 없음)
public class Alloc {
    static Object sink;   // 밖으로 내보내 JIT이 할당을 지우지 못하게 한다

    public static void main(String[] args) {
        int n = 100_000_000;
        for (int round = 0; round < 3; round++) {
            long t0 = System.nanoTime();
            for (int i = 0; i < n; i++) sink = new byte[16];
            long ns = System.nanoTime() - t0;
            System.out.printf("1억 번 new byte[16]: %,d ms (한 번에 %.1f ns)%n",
                    ns / 1_000_000, ns / (double) n);
        }
    }
}
```

```bash
# Alloc.java · main() — 위에서 만든 파일 (레포에 없음)
java -Xms256m -Xmx256m Alloc.java
java -Xms256m -Xmx256m -XX:-UseTLAB Alloc.java
java -Xms256m -Xmx256m -Xlog:gc Alloc.java | grep -c 'Pause Young'
```

<details><summary>결과 (이 맥, 여러 번 돌린 범위)</summary>

| 설정           | 1억 번           | 한 번에        |
| -------------- | ---------------- | -------------- |
| 기본(TLAB 켬)  | 557 ~ 1,053 ms   | 5.6 ~ 10.5 ns  |
| `-XX:-UseTLAB` | 6,046 ~ 8,372 ms | 60.5 ~ 83.7 ns |

(기본에서 가끔 한 바퀴가 2.9초 · 29ns로 튀었다.)

- TLAB을 끄면 **약 8 ~ 10배** 느려진다. 매번 공용 Eden에서 자리를 받아야 해서 JVM 안쪽의 느린 길로 들어가기 때문이다.
- 3바퀴(3억 개, 약 9.6GB) 동안 Young GC는 **62회**, 멈춘 시간 합은 65 ~ 153ms였다. 만든 객체는 바로 버려져서, GC는 살아 있는 몇 개만 옮기고 나머지는 통째로 비운다. **죽은 객체를 치우는 비용은 거의 0이다.**
- 그럼 할당이 공짜인가? 아니다. 헤더 쓰기와 0으로 채우기가 매번 일어나고, 새 메모리라 CPU 캐시에 없다. Eden이 빨리 차는 만큼 GC(멈춤) 횟수도 늘어난다. 그리고 [6-4 정상 vs 누수](#6-4-직접-해-보기--정상-vs-누수)의 누수처럼 **살아남는 객체가 많으면** 옮길 게 많아져 GC가 비싸진다.

</details>

이 개념은 [1BRC 3-3절](../one-billion-rows/concept.md#3-3-할당은-왜-비싼가--tlab과-영-세대)(할당은 왜 비싼가) · [4-2절](../one-billion-rows/concept.md#4-2-gc-로그를-읽어-보면)(GC 로그를 읽어 보면)에서 쓴다.

---

## 7. 자주 보는 JVM 옵션과 도구

옵션의 뜻과 기본값은 [JDK 21 java 명령 문서](https://docs.oracle.com/en/java/javase/21/docs/specs/man/java.html)에 있다.

| 옵션                              | 뜻                                                 |
| --------------------------------- | -------------------------------------------------- |
| `-Xmx2g` · `-Xms2g`               | 힙 최대 · 시작 크기. 서버는 보통 둘을 같게 둔다([GC 튜닝 가이드 4장 Total Heap](https://docs.oracle.com/en/java/javase/21/gctuning/factors-affecting-garbage-collection-performance1.html)) |
| `-Xss512k`                        | 스레드 스택 크기. 기본은 리눅스 · 맥 x64 1MB, Aarch64 2MB |
| `-Xlog:gc`                        | GC 로그 (`::uptime`을 붙이면 줄이 짧아진다) |
| `-XX:+HeapDumpOnOutOfMemoryError` | OOM 순간의 힙을 파일로 남김. 누수 원인 찾기에 필수 |
| `-XX:+UseZGC` 등                  | GC 고르기                                          |

| 도구           | 하는 일                                                                                                                               |
| -------------- | ------------------------------------------------------------------------------------------------------------------------------------- |
| `jps`          | 돌고 있는 자바 프로세스와 PID 목록                                                                                                    |
| [`jcmd <pid>`](https://docs.oracle.com/en/java/javase/21/docs/specs/man/jcmd.html) | 만능. `Thread.print`(스레드 덤프), `GC.heap_info`, `VM.flags` ...                                                                     |
| `jstack <pid>` | 스레드 덤프. "서버가 멈췄다"면 스레드 덤프부터. `jcmd <pid> Thread.print`도 같은 것을 찍는다(JDK 문서는 이쪽을 권한다 — [문제 해결 가이드 2장](https://docs.oracle.com/en/java/javase/21/troubleshoot/diagnostic-tools.html)) |
| JFR            | 실행 중 기록(할당, 락, GC, 메서드 샘플). → [배치가 느릴 때](../profiling/concept.md) · [1BRC runbook](../one-billion-rows/runbook.md) |

---

## 8. 정리

| 개념             | 한 줄                                                          |
| ---------------- | -------------------------------------------------------------- |
| 바이트코드       | javac가 만드는 가상 CPU용 명령. `javap -c`로 본다              |
| `count++`        | 읽기 · 더하기 · 쓰기 세 단계. 동시에 하면 값이 사라진다        |
| JIT              | 뜨거운 코드를 기계어로. 그래서 워밍업이 필요하다               |
| 스택             | 스레드마다. 지역 변수 · 호출 기록. 다른 스레드가 못 본다       |
| 힙               | 모든 객체. 모든 스레드가 공유 → 동시성 문제의 무대             |
| `==` vs `equals` | 참조형은 항상 `equals`. `Integer` 캐시(-128~127) 함정          |
| GC 루트 · 도달성 | 닿을 수 없으면 쓰레기. 자바의 누수 = 쓸데없이 계속 가리키는 것 |
| Young · Old      | 대부분 금방 죽는다 → Young만 자주, 싸게 치운다                 |
| Stop-the-world   | GC 중 앱 정지. Full GC가 잦으면 누수 의심                      |

### 할 수 있다

- [ ] `javap -c`로 `Counter.increment()`를 열어 `count++`가 어느 세 명령으로 나뉘는지 짚고, 두 스레드가 끼어드는 순서를 그릴 수 있다
- [ ] `StackDepthDemo`를 `-Xint`로 돌리기 전에 세 숫자가 늘지 줄지 맞히고, 결과를 프레임 크기로 설명할 수 있다
- [ ] `Hot.java`를 `-XX:+PrintCompilation`으로 돌려 레벨 3 → 4, OSR(`%`), `made not entrant` 줄을 찾아 읽을 수 있다
- [ ] `jshell`에서 `Integer` 127끼리와 128끼리를 `==`로 비교한 결과를 돌리기 전에 맞히고, 이유를 말할 수 있다
- [ ] `GarbageDemo`를 기본과 `leak`으로 돌려 GC 로그의 `38M->1M`과 `63M->63M`이 뜻하는 차이를 읽고, 누수를 의심할 신호를 말할 수 있다

### 지금은 건너뛰어도 되는 것

| 주제                                                            | 이런 일이 생기면 펼친다                                                                                                        | 어디서                                                                                         |
| --------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------ | ---------------------------------------------------------------------------------------------- |
| 힙 밖 메모리 — 다이렉트 버퍼 · `Unsafe` · `MemorySegment` (4-1) | `allocateDirect` · `MemorySegment`를 쓰는 코드를 만나거나, `OutOfMemoryError: Cannot reserve ... direct buffer memory`가 날 때 | [1BRC 7-1절](../one-billion-rows/concept.md#7-1-unsafegetlong주소--범위-검사-없는-메모리-읽기) |
| `HashMap`의 속 — 칸 · 해시 · 충돌 (5-1)                         | 많이 도는 루프의 `HashMap` 조회가 프로파일에 크게 잡히거나, `hashCode`를 직접 짤 때                                            | [1BRC 5-1절](../one-billion-rows/concept.md#5-1-hashmapstring-agg가-한-번-찾을-때)             |
| GC 고르기 — Serial · Parallel · ZGC · Epsilon (6-5)             | 기본 G1의 멈춤 시간이나 처리량이 모자랄 때                                                                                     | [1BRC 10절](../one-billion-rows/concept.md#10-gc-비교--serial--parallel--g1--zgc--epsilon)     |
| 할당 경로 — TLAB과 Eden (6-6)                                   | 객체를 아주 많이 만드는 루프가 느리거나, 할당이 프로파일에 크게 잡힐 때                                                        | [1BRC 3-3절](../one-billion-rows/concept.md#3-3-할당은-왜-비싼가--tlab과-영-세대)              |

다음: [04. 네트워크](04-network.md) — 서버와 클라이언트, DB와 앱이 말을 주고받는 길.
