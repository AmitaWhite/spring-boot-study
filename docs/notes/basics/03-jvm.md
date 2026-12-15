# 03. JVM — 자바 코드가 실제로 실행되는 방식

`java -jar app.jar`를 치면 무슨 일이 일어나는지, 객체는 어디에 생기고 누가 치우는지, "첫 요청만 느리다"는 게 왜 그런지를 다룬다.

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
- **JVM**(Java Virtual Machine)이 그 가상 CPU다. 맥 · 윈도 · 리눅스용 JVM이 각각 있어서, 같은 `.class` 파일이 어디서나 돈다.
- **JDK** = JVM + 표준 라이브러리 + 개발 도구(javac, jshell, javap, jcmd...). 이 레포는 JDK 21(Corretto)을 쓴다.

Gradle로 빌드하면 `.class` 파일은 `build/classes/java/main/` 아래에 생긴다. Spring Boot의 `bootJar`는 이것들과 라이브러리 jar를 하나로 묶은 것이다.

---

## 2. 바이트코드 직접 보기

`Counter.java`는 이렇게 생겼다.

```java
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
./gradlew -q compileJava
```

```bash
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

JVM은 **스택 머신**이다. 값을 "피연산자 스택"에 쌓고(load), 꺼내서 계산하고(add), 결과를 다시 쌓는다.

`add(a, b)` 읽는 법:

| 명령       | 하는 일                            | 피연산자 스택 |
| ---------- | ---------------------------------- | ------------- |
| `iload_1`  | 지역 변수 1번(`a`)을 스택에 올린다 | `[a]`         |
| `iload_2`  | 지역 변수 2번(`b`)을 올린다        | `[a, b]`      |
| `iadd`     | 두 개를 꺼내 더하고 결과를 올린다  | `[a+b]`       |
| `istore_3` | 꺼내서 지역 변수 3번(`sum`)에 저장 | `[]`          |
| `iload_3`  | `sum`을 다시 올린다                | `[sum]`       |
| `ireturn`  | 꺼내서 돌려준다                    | `[]`          |

(지역 변수 0번은 `this`다. 인스턴스 메서드에는 항상 숨은 첫 번째 인자로 들어 있다.)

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
| C1 컴파일러 | JIT (빠른 쪽) | 수백 번 불리면 번역. 번역은 빠르고 결과는 적당히 빠름           |
| C2 컴파일러 | JIT (센 쪽)   | 수천~수만 번 불리면 번역. 번역은 오래 걸리지만 결과가 아주 빠름 |

02 문서에서 본 `C1 CompilerThread0`, `C2 CompilerThread0` 스레드가 이 번역 담당이다.

그래서

- 서버를 막 띄웠을 때 첫 몇 요청이 느리다(**워밍업**). 배포 직후 응답 시간 그래프가 튀는 이유 중 하나다.
- 성능을 잴 때는 몇 번 미리 돌린 뒤에 잰다. 이 레포의 측정 코드가 전부 워밍업을 하는 이유다.
- JIT는 실행 중에 본 것을 근거로 과감하게 최적화한다(메서드 붙여 넣기, 안 쓰는 코드 지우기). 근거가 틀리면 번역을 버리고 인터프리터로 돌아간다(deopt). → [1BRC 8절](../one-billion-rows/concept.md#8-jit-깊게-보기--계층--osr--인라이닝--deopt)
- C2를 끄고 C1만 쓰면(`-XX:TieredStopAtLevel=1`) 처음 5초는 더 빨랐지만(7,259 vs 5,093건/초) 10초부터 뒤집혀, 오래 돌 때 처리량이 약 30% 낮았다. → [배포 생명주기 8-4절](../deploy/concept.md#8-4-c1만-쓰기--처음-5초만-빠르다)

### 3-2. 직접 해 보기 — 스택 크기와 JIT의 흔적

`StackDepthDemo`는 스레드 스택 크기를 256KB · 1MB · 4MB로 바꿔 가며, 끝없는 재귀가 몇 번째에서 `StackOverflowError`로 터지는지 센다.

```bash
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.StackDepthDemo
```

```text
스택   256 KB →    1,352 번째 호출에서 StackOverflowError
스택  1024 KB →   13,176 번째 호출에서 StackOverflowError
스택  4096 KB →  255,898 번째 호출에서 StackOverflowError
```

스택이 4배(256KB → 1MB)인데 깊이는 **10배**, 다시 4배(1MB → 4MB)인데 **19배**다. 비례하지 않는다.
처음에는 인터프리터로 돌아서 호출 하나가 스택을 많이 먹고(프레임이 크다), 재귀가 수천 번 돌아 뜨거워지면 JIT가 번역한 코드로 바뀌는데 이쪽은 프레임이 훨씬 작다.
같은 메서드라도 **지금 어떤 모드로 도느냐에 따라 비용이 다르다**는 걸 보여 주는 숫자다.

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
│  스레드마다 스택 (-Xss, 기본 1MB)                                 │
│   [main 스택] [worker-1 스택] [worker-2 스택] ...                 │
│    └ 프레임: 메서드 하나 호출 = 한 칸 (지역 변수, 인자, 돌아갈 곳) │
│                                                                   │
│  메타스페이스: 클래스 정보 (필드 · 메서드 목록, 바이트코드)       │
│  코드 캐시:   JIT 가 번역한 기계어                                │
│  힙 밖 메모리: 다이렉트 버퍼, mmap 한 파일 (1BRC V4)              │
└───────────────────────────────────────────────────────────────────┘
```

코드 한 줄이 어디로 가는지:

```java
void order() {
    int qty = 3;                    // 값 3            → 스택 (이 메서드 프레임)
    Order o = new Order(qty);       // 변수 o (주소)   → 스택
                                    // Order 객체 본체 → 힙
}                                   // 메서드 끝 → 프레임 사라짐 → o 도 사라짐
                                    // 객체는 아무도 안 가리키게 됨 → GC 대상
```

| 영역         | 무엇이                        | 누구 것            | 넘치면                              |
| ------------ | ----------------------------- | ------------------ | ----------------------------------- |
| 스택         | 지역 변수, 인자, 호출 기록    | 스레드마다 하나    | `StackOverflowError` (재귀 무한)    |
| 힙           | `new`로 만든 모든 객체 · 배열 | 모든 스레드가 공유 | `OutOfMemoryError: Java heap space` |
| 메타스페이스 | 클래스 정보                   | JVM 전체           | `OutOfMemoryError: Metaspace`       |

**스택은 각자, 힙은 공유** — 이게 동시성 문제의 출발점이다. 지역 변수는 다른 스레드가 볼 수 없어서 안전하고, 힙의 객체(특히 싱글톤 빈의 필드)는 여러 스레드가 동시에 만질 수 있어서 위험하다. Spring 빈에 상태(필드)를 두면 안 되는 이유가 이것이다.

---

## 5. 객체와 참조 — `==` 와 `equals`

자바 변수에는 두 종류가 있다.

- **기본형**(`int`, `long`, `double`, `boolean` ...): 변수에 **값 자체**가 들어 있다.
- **참조형**(나머지 전부: `String`, `Integer`, `Order` ...): 변수에 **객체가 있는 곳의 주소**가 들어 있다.

그래서 `==`는 참조형에서 "같은 객체인가(주소가 같나)"를 비교하고, `equals`는 "내용이 같은가"를 비교한다.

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

127은 `true`인데 128은 `false`다. `Integer`는 -128~127을 미리 만들어 두고 재사용(캐시)하기 때문에 그 범위에서만 우연히 같은 객체다.
**참조형 비교는 항상 `equals`.** JPA 엔티티의 `Long id`를 `==`로 비교하는 버그가 실무에서 흔하다.

`int` 대신 `Integer`를 쓰면 객체가 하나씩 생긴다(박싱). 수천만 번 반복하는 코드에서는 이게 큰 비용이 된다 → [1BRC 3절](../one-billion-rows/concept.md#3-v0--v1-객체-하나의-값--할당--문자열--double).

---

## 6. 가비지 컬렉션 — 안 쓰는 객체는 누가 치우나

### 6-1. "안 쓴다"의 정의 — 닿을 수 없으면 쓰레기

C 언어는 `free()`로 직접 메모리를 반납한다. 자바는 **GC**(Garbage Collector)가 알아서 치운다.
GC는 "**GC 루트**에서 참조를 따라가서 닿을 수 있는 객체는 살아 있다, 나머지는 쓰레기"로 판단한다.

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
- Old까지 차면 전체를 훑는다(**Full GC**). 느리다.

### 6-3. Stop-the-world

GC가 객체를 옮기는 동안은 애플리케이션 스레드를 잠깐 **전부 멈춘다**(stop-the-world, STW). 로그의 `Pause`가 그 시간이다.
이 시간이 길면 그동안 들어온 요청이 전부 늦어진다.

### 6-4. 직접 해 보기 — 정상 vs 누수

`GarbageDemo`는 `"order-" + i` 문자열을 2천만 개 만들고, 1만 개 중 1개만 리스트에 남긴다. 힙을 64MB로 작게 잡고 GC 로그를 켠다.

```bash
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

읽는 법: `38M->1M(64M) 0.749ms` = GC 전 힙 사용 38MB → GC 후 1MB (힙 전체 64MB), 멈춘 시간 0.75ms.
수 GB의 객체를 만들었지만 매번 거의 다 죽어 있어서 Young GC 29번, 한 번에 1ms도 안 멈췄다. **금방 버려지는 객체는 싸다.**

이번엔 `leak` 인자를 줘서 2천만 개를 **전부** 리스트에 들고 있게 한다.

```bash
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
- 그러다 `Pause Full`이 연달아 나온다. 한 번에 50~70ms씩 멈춘다.
- `63M->63M` — Full GC로도 못 비우면 결국 `OutOfMemoryError`.

운영 서버에서 "응답이 점점 느려지다가 죽는다"는 증상이 이 모양이다. GC 로그에서 **GC 후 크기가 계속 올라가고 Full GC가 잦아지면** 누수를 의심한다.

### 6-5. GC 종류

| GC       | 특징                                                        | 언제                           |
| -------- | ----------------------------------------------------------- | ------------------------------ |
| Serial   | 스레드 하나로 치움                                          | 아주 작은 힙, 컨테이너 CPU 1개 |
| Parallel | 여러 스레드로 몰아서 치움. 총처리량 최고, 멈춤은 길 수 있음 | 배치 작업                      |
| **G1**   | 힙을 조각(region)으로 나눠 조금씩. 멈춤 목표(기본 200ms)    | **JDK 9+ 기본**. 대부분의 서버 |
| ZGC      | 거의 모든 일을 앱과 동시에. 멈춤이 1ms 안팎                 | 큰 힙 + 응답 시간이 중요할 때  |

비교 실측은 [1BRC 10절](../one-billion-rows/concept.md#10-gc-비교--serial--parallel--g1--zgc--epsilon).

---

## 7. 자주 보는 JVM 옵션과 도구

| 옵션                              | 뜻                                                 |
| --------------------------------- | -------------------------------------------------- |
| `-Xmx2g` · `-Xms2g`               | 힙 최대 · 시작 크기. 서버는 보통 둘을 같게 둔다    |
| `-Xss512k`                        | 스레드 스택 크기                                   |
| `-Xlog:gc`                        | GC 로그 (`::uptime`을 붙이면 줄이 짧아진다)        |
| `-XX:+HeapDumpOnOutOfMemoryError` | OOM 순간의 힙을 파일로 남김. 누수 원인 찾기에 필수 |
| `-XX:+UseZGC` 등                  | GC 고르기                                          |

| 도구           | 하는 일                                                                                   |
| -------------- | ----------------------------------------------------------------------------------------- |
| `jps`          | 돌고 있는 자바 프로세스와 PID 목록                                                        |
| `jcmd <pid>`   | 만능. `Thread.print`(스레드 덤프), `GC.heap_info`, `VM.flags` ...                         |
| `jstack <pid>` | 스레드 덤프. "서버가 멈췄다"면 제일 먼저                                                  |
| JFR            | 실행 중 기록(할당, 락, GC, 메서드 샘플). → [1BRC runbook](../one-billion-rows/runbook.md) |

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

다음: [04. 네트워크](04-network.md) — 서버와 클라이언트, DB와 앱이 말을 주고받는 길.
