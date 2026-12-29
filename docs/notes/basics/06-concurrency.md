# 06. 동시성 — 여럿이 동시에 같은 것을 만질 때

웹 서버는 요청마다 스레드 하나를 쓰고, 그 스레드들이 같은 객체 · 같은 DB 행을 동시에 만진다.
"혼자 돌리면 맞는데 사람이 몰리면 틀리는" 버그는 거의 다 이 문서의 주제에서 나온다.
여기서 익힌 개념(경쟁 조건, 원자성, 락, 낙관 · 비관, 데드락)은 [트랜잭션 노트](../transactions/concept.md)에서 **DB 위에서 똑같은 모양으로** 다시 나온다.

예제는 절마다 작은 프로그램 하나다. `RaceConditionDemo`(카운터) · `DeadlockDemo`(계좌 이체) · `VisibilityDemo`(멈춤 깃발)는 레포에 있어 Gradle로 돌리고, `Scale.java` · `CommitOrder.java`는 본문의 코드를 아무 폴더에 파일로 만들어 `java`로 돌린다. 재고 · 회원 가입 코드 조각은 돌리지 않는 설명용이다.

> 이 문서가 받쳐 주는 노트: [트랜잭션](../transactions/concept.md) (거의 전부), [스레드 모델](../thread-model/concept.md) (`synchronized`, 가상 스레드 pinning), [지연 측정](../latency/concept.md) (스레드 풀 · 대기열).

## 목차

1. [동시성과 병렬성](#1-동시성과-병렬성)
2. [경쟁 조건 — 400만 번 더하면 몇이 나올까](#2-경쟁-조건--400만-번-더하면-몇이-나올까)
3. [원자성 — 쪼개지지 않는 한 덩어리](#3-원자성--쪼개지지-않는-한-덩어리)
4. [락 — 한 번에 한 스레드만](#4-락--한-번에-한-스레드만)
5. [CAS와 Atomic — 잠그지 않고 맞추기](#5-cas와-atomic--잠그지-않고-맞추기)
6. [비관적 vs 낙관적](#6-비관적-vs-낙관적)
7. [데드락 — 서로를 영원히 기다리기](#7-데드락--서로를-영원히-기다리기)
8. [가시성 — 바꾼 값이 다른 스레드에 보일까](#8-가시성--바꾼-값이-다른-스레드에-보일까)
9. [스레드 안전하게 짜는 습관](#9-스레드-안전하게-짜는-습관)
10. [같은 문제, 세 개의 무대 — JVM · DB · 서버 여러 대](#10-같은-문제-세-개의-무대--jvm--db--서버-여러-대)
11. [정리](#11-정리)

---

## 1. 동시성과 병렬성

- **동시성(concurrency)**: 여러 일이 **겹친 시간 동안** 진행된다. 코어가 하나라도 번갈아 하면 동시성이다([Java Tutorials "Processes and Threads"](https://docs.oracle.com/javase/tutorial/essential/concurrency/procthread.html)).
- **병렬성(parallelism)**: 여러 일이 **같은 순간에** 실제로 실행된다. 코어가 여러 개여야 한다.

```text
동시성 (코어 1개)   [A][B][A][B][A][B]        번갈아 — 겹쳐 보일 뿐
병렬성 (코어 2개)   코어0 [A][A][A][A]
                    코어1 [B][B][B][B]        진짜로 같이
```

문제가 되는 건 둘 다다. 코어가 하나여도 스레드가 **아무 때나** 바뀔 수 있으니, "읽고 → 계산하고 → 쓰는" 사이에 다른 스레드가 끼어들 수 있다.

### 1-1. 스레드를 늘려도 안 빨라지는 이유

> 이 개념은 [1BRC 노트 4-1절 파일 나누기](../one-billion-rows/concept.md#4-1-파일-나누기) · [4-3절 스레드 수를 늘리면](../one-billion-rows/concept.md#4-3-스레드-수를-늘리면-v5-기준-나중-버전이지만-그림이-깔끔해서)과 [스레드 모델 노트 8절의 "가상 스레드가 해결하지 않는 것"](../thread-model/concept.md#가상-스레드가-해결하지-않는-것)에서 쓴다.
>
> 아래 표의 ③ 공유 변수가 왜 안 빨라지는지, 다른 변수인데도 느려지는 경우(거짓 공유)와 `LongAdder`는 [거짓 공유 노트](../false-sharing/concept.md)에서 JMH로 잰다.

**예측해 보기.** 물리 코어 4개 · 논리 코어 8개인 맥에서 세 가지 일을 스레드 1 · 2 · 4 · 8개로 나눠 돌린다. 각각 8개일 때 1개보다 몇 배 빠를까?

| 일          | 하는 것                                                     |
| ----------- | ----------------------------------------------------------- |
| ① 계산만    | 숫자를 비트 연산으로 섞어 더한다. 메모리를 거의 안 건드린다 |
| ② 큰 배열   | `long[1억]`(800MB)을 조각내 더한다                          |
| ③ 공유 변수 | 모든 스레드가 `AtomicLong` 하나에 `addAndGet` 한다          |

**실험 준비** — 아래 `Scale.java`를 아무 폴더에 만든다(레포에 없다). 일마다 처리할 범위를 스레드 수만큼 똑같이 나눠 스레드 1 · 2 · 4 · 8개로 돌린다. ① · ②는 1억 칸, ③은 그 5분의 1인 2천만 번이다. 스레드 수마다 5번 재서 가장 빠른 ms를 쓰고, 배수는 "1개일 때 ms ÷ 그 개수일 때 ms"다. 일 하나가 출력 한 줄이고, 줄 앞의 ① ~ ③은 프로그램이 찍는 일 이름이다.

<details>
<summary>코드 — <code>Scale.java</code>로 저장하고 <code>java -Xmx2g Scale.java</code></summary>

```java
// Scale.java — 직접 만드는 실습 파일 (레포에 없음)
import java.util.concurrent.atomic.AtomicLong;

public class Scale {
    // 800MB — 캐시보다 훨씬 크다
    static final long[] DATA = new long[100_000_000];
    static final AtomicLong SHARED = new AtomicLong();
    interface Work { long run(int from, int to); }

    // ① 계산만 — 메모리를 거의 안 건드린다
    static long compute(int from, int to) {
        long s = 0;
        for (int r = 0; r < 10; r++)
            for (int i = from; i < to; i++) {
                long x = i + r;
                x ^= x << 13; x ^= x >>> 7; x ^= x << 17;
                s += x;
            }
        return s;
    }
    // ② 큰 배열 더하기 — 덧셈보다 가져오는 시간이 길다
    static long array(int from, int to) {
        long s = 0;
        for (int i = from; i < to; i++) s += DATA[i];
        return s;
    }
    // ③ 변수 하나에 다 같이 더한다
    static long shared(int from, int to) {
        for (int i = from; i < to; i++) SHARED.addAndGet(i);
        return 0;
    }

    static long ms(Work w, int threads, int n) throws Exception {
        long best = Long.MAX_VALUE;
        for (int rep = 0; rep < 5; rep++) {             // 5번 재서 가장 빠른 값
            Thread[] ts = new Thread[threads];
            long t0 = System.nanoTime();
            for (int t = 0; t < threads; t++) {
                int from = (int) ((long) n * t / threads);
                int to = (int) ((long) n * (t + 1) / threads);
                (ts[t] = new Thread(() -> w.run(from, to))).start();
            }
            for (Thread th : ts) th.join();
            best = Math.min(best, (System.nanoTime() - t0) / 1_000_000);
        }
        return best;
    }

    public static void main(String[] args) throws Exception {
        for (int i = 0; i < DATA.length; i++) DATA[i] = i;
        Work[] works = {Scale::compute, Scale::array, Scale::shared};
        int[] sizes = {DATA.length, DATA.length, DATA.length / 5};
        String[] names = {"① 계산만   ", "② 큰 배열  ", "③ 공유 변수"};
        for (int k = 0; k < 3; k++) {
            long one = ms(works[k], 1, sizes[k]);
            StringBuilder line = new StringBuilder(names[k]);
            for (int th : new int[]{1, 2, 4, 8}) {
                long t = th == 1 ? one : ms(works[k], th, sizes[k]);
                line.append(String.format("  %d개 %4dms(%.1f배)",
                        th, t, (double) one / t));
            }
            System.out.println(line);
        }
    }
}
```

</details>

<details>
<summary>답 — 이 맥(i5-8259U, JDK 21)에서 돌린 값</summary>

```text
$ sysctl -n hw.ncpu hw.physicalcpu
8
4
$ java -Xmx2g Scale.java
① 계산만     1개  854ms(1.0배)  2개  431ms(2.0배)  4개  225ms(3.8배)
             8개  225ms(3.8배)
② 큰 배열    1개   60ms(1.0배)  2개   39ms(1.5배)  4개   35ms(1.7배)
             8개   34ms(1.8배)
③ 공유 변수  1개  101ms(1.0배)  2개  349ms(0.3배)  4개  402ms(0.3배)
             8개  423ms(0.2배)
```

(한 줄로 나오는 출력을 `8개` 앞에서 끊었다.)

출력 읽는 법: 앞의 `sysctl` 두 줄은 논리 코어 8개 · 물리 코어 4개다. `2개  431ms(2.0배)`는 스레드 2개로 5번 재서 가장 빠른 시간이 431ms이고, 1개일 때(854ms)보다 2.0배 빠르다는 뜻이다. 1.0배보다 작으면 1개보다 느려진 것이다.

세 번 돌리면 ①의 4개는 3.0 ~ 3.8배, ②의 8개는 1.8 ~ 2.2배 사이에서 흔들렸다. 모양은 매번 같았다.

1. **코어 수.** ①은 4개까지 거의 정비례하고, 4 → 8은 그대로다. 논리 코어 8개는 물리 코어 4개를 둘씩 나눠 쓰는 것이다([01. 3-2 코어와 하이퍼스레딩](01-computer.md#3-2-코어와-하이퍼스레딩)). 이 계산은 코어를 이미 꽉 채워서 하이퍼스레딩이 끼워 넣을 빈틈이 없다. 메모리를 기다리는 틈이 있던 1BRC는 4 → 8에서 1.3배를 얻었다.
2. **메모리 대역폭.** ②는 2개부터 막힌다. 1개로 이미 초당 약 13GB(800MB ÷ 60ms)를 끌어오고, 8개로도 약 24GB에서 멈춘다. 메모리로 가는 길은 모든 코어가 같이 쓰는 하나다.
3. **공유 데이터.** ③은 오히려 3 ~ 4배 **느려진다.** 같은 변수(같은 캐시 라인)를 코어들이 서로 뺏어 가며 고친다([01. 6절 코어가 여러 개일 때 생기는 문제](01-computer.md#6-코어가-여러-개일-때-생기는-문제)). 1BRC가 스레드마다 자기 HashMap을 두고 끝에서 한 번 합친 이유다.

**암달의 법칙**: 일 가운데 나눌 수 있는 비율이 p이면, 스레드 N개로 얻는 최대 배수는 `1 / ((1 − p) + p / N)`이다([Hill · Marty, "Amdahl's Law in the Multicore Era"](https://research.cs.wisc.edu/multifacet/papers/ieeecomputer08_amdahl_multicore.pdf), IEEE Computer 2008). p = 0.9라면 4개 3.1배, 8개 4.7배, 무한히 늘려도 10배다. 혼자 해야 하는 10%(파일 나누기, 결과 합치기)가 상한을 정한다. ② · ③은 코드로는 전부 나눌 수 있는데도, 메모리 · 캐시 라인이라는 **나눌 수 없는 자원**을 같이 써서 공식보다 더 낮다.

실무 규칙: CPU를 쓰는 일의 스레드 수는 물리 코어 수 근처에서 멈춘다. Tomcat 스레드가 200개인 건([Spring Boot 3.5 `server.tomcat.threads.max` 기본값](https://docs.spring.io/spring-boot/3.5/appendix/application-properties/index.html#application-properties.server.server.tomcat.threads.max)) 대부분이 **기다리는 일**(DB · 외부 호출)이라서다.

</details>

---

## 2. 경쟁 조건 — 400만 번 더하면 몇이 나올까

**경쟁 조건(race condition)**: 결과가 스레드들이 실행된 **순서 · 타이밍에 따라** 달라지는 상황([OSTEP 26장 "Concurrency: An Introduction"](https://pages.cs.wisc.edu/~remzi/OSTEP/threads-intro.pdf)).

[03. JVM 2절 바이트코드 직접 보기](03-jvm.md#2-바이트코드-직접-보기)에서 본 것처럼 `count++`는 읽기 · 더하기 · 쓰기 세 단계다. 스레드 4개가 각자 100만 번씩 하면:

**실험 준비** — 레포의 `RaceConditionDemo`(`notes/threads/basics` 패키지)다. 공유 카운터 하나를 스레드 4개가 각자 100만 번 1씩 올린다. 맞는 결과는 4,000,000이다. 같은 일을 세 방식으로 차례로 한다(방식마다 카운터를 따로 둔다): 보호 없음(`static int`에 `++`), `synchronized` 메서드, `AtomicInteger.incrementAndGet()`. 방식마다 스레드 4개를 새로 띄워 모두 끝날 때까지(`join`) 걸린 ms를 잰다. 이 한 판을 3회차까지 되풀이한다. 명령의 `-Pmain`은 돌릴 클래스를 넘기는 runMain 태스크의 속성이다(`build.gradle`).

```bash
# RaceConditionDemo.java · main() — 태스크 정의는 build.gradle · runMain
./gradlew -q runMain \
  -Pmain=com.example.demo.notes.threads.basics.RaceConditionDemo
```

```text
스레드 4개 × 1,000,000번 증가 → 기대값 4,000,000

[1회차]
  보호 없음        1,118,451  (잃어버린 증가 2,881,549)    17ms
  synchronized    4,000,000   206ms
  AtomicInteger   4,000,000    70ms
[2회차]
  보호 없음        1,218,166  (잃어버린 증가 2,781,834)    15ms
  synchronized    4,000,000   237ms
  AtomicInteger   4,000,000    70ms
```

출력 읽는 법: 첫 줄은 설정과 기대값이다. 회차마다 세 줄이고, 줄마다 방식 · 최종 카운터 값 · 걸린 시간(ms)이다. 보호 없음 줄의 괄호는 기대값에서 모자란 수, 곧 사라진 증가다. 위에는 1 · 2회차만 실었다(프로그램은 3회차까지 찍는다).

보호 없이는 **400만 번 중 288만 번이 사라졌다**(다시 9번 돌리면 226만 ~ 294만 번). 매번 다른 값이 나온다. 에러도 경고도 없다.

### 경쟁 조건의 두 가지 모양

카운터에서 실무 모양으로 넘어간다. 아래 조각의 `stock`은 재고 수량(`quantity`)을 가진 객체, `userRepository`는 회원을 저장하는 리포지토리라고 친다. 돌리지 않는 설명용이다.

**읽고-고치고-쓰기 (read-modify-write)**

```java
// 설명용 예시 (레포에 없음)
count = count + 1;                      // 읽고, 더하고, 쓴다
stock.setQuantity(stock.getQuantity() - 1);
```

**확인하고-행동하기 (check-then-act)**

```java
// 설명용 예시 (레포에 없음)
if (stock.getQuantity() > 0) {          // 확인: 1개 남았네
    stock.decrease();                   // 행동: 하나 판다
}
// 두 스레드가 동시에 확인을 통과하면 2개를 판다 → 재고 -1개
```

```java
// 설명용 예시 (레포에 없음)
if (!userRepository.existsByEmail(email)) {   // 둘 다 "없네"
    userRepository.save(new User(email));      // 둘 다 저장 → 중복 가입
}
```

[트랜잭션 노트 13절의 재고 실험](../transactions/concept.md#13-재고-100개-주문-100건--여섯-가지-전략)에서 락 없는 판이 두 모양을 다 보여 준다. 재고 100개에 주문 100건이면 100건을 팔았는데 재고가 87개 남았다. 빼기가 사라진 읽고-고치고-쓰기다. 재고 50개에 주문 100건이면 50개뿐인데 100건이 다 팔렸다. 빼기가 사라져 재고가 0에 닿지 않으니 확인하고-행동하기의 "남았나?" 확인이 계속 통과했다. 두 모양이 겹친 결과다.

---

## 3. 원자성 — 쪼개지지 않는 한 덩어리

**원자적(atomic)** = 중간 상태 없이 "전부 일어났거나, 아예 안 일어났거나" 둘 중 하나로만 보이는 것([OSTEP 26.5절](https://pages.cs.wisc.edu/~remzi/OSTEP/threads-intro.pdf)). 다른 스레드가 **중간에 끼어들 틈이 없다.**

경쟁 조건을 없애는 방법은 결국 세 가지다.

| 방법                           | 아이디어                                       | JVM 예              | DB 예                                  |
| ------------------------------ | ---------------------------------------------- | ------------------- | -------------------------------------- |
| 락으로 감싸기                  | 여러 단계를 하는 동안 남을 못 들어오게         | `synchronized`      | `SELECT ... FOR UPDATE`                |
| 바뀌었는지 확인하고 쓰기 (CAS) | 쓸 때 "내가 읽은 그대로냐"를 확인, 아니면 다시 | `AtomicInteger`     | `@Version` (낙관적 락)                 |
| 애초에 한 동작으로 만들기      | 읽기와 쓰기를 쪼개지 않는 명령 하나로          | `incrementAndGet()` | `UPDATE ... SET q = q - 1 WHERE q > 0` |

이 표가 [트랜잭션 노트 13절 재고 실험](../transactions/concept.md#13-재고-100개-주문-100건--여섯-가지-전략)의 전략 ③~⑥(synchronized (tx 밖) · 비관적 FOR UPDATE · 낙관적 @Version+재시도 · 원자적 UPDATE) 그대로다.

---

## 4. 락 — 한 번에 한 스레드만

### 4-1. 상호 배제

**락(lock, 뮤텍스)** 은 "이 열쇠를 가진 스레드만 이 구간에 들어올 수 있다"는 장치다. 락으로 보호하는 구간을 **임계 구역(critical section)** 이라 한다([OSTEP 26.4절](https://pages.cs.wisc.edu/~remzi/OSTEP/threads-intro.pdf)).

```java
// 설명용 예시 (레포에 없음) — 실제는 RaceConditionDemo.java · syncIncrement()
private final Object lock = new Object();
private int count;

void increment() {
    synchronized (lock) {      // 열쇠를 얻을 때까지 기다린다
        count++;               // 이 안에는 한 번에 한 스레드만
    }                          // 나가면서 열쇠를 반납
}
```

메서드에 `synchronized`를 붙이면 `this`(그 객체)가 열쇠다. `static` 메서드면 그 클래스의 `Class` 객체가 열쇠다([JLS 8.4.3.6](https://docs.oracle.com/javase/specs/jls/se21/html/jls-8.html#jls-8.4.3.6)).

### 4-2. 락의 비용

[2절 경쟁 조건](#2-경쟁-조건--400만-번-더하면-몇이-나올까)의 `RaceConditionDemo` 실측(1회차)에서 `synchronized`는 206ms, 보호 없음은 17ms였다. **12배 느리다**(다시 9번 돌리면 184 ~ 233ms 대 15 ~ 18ms, 10 ~ 14배). 스레드들이 열쇠를 기다리며 줄 서고, 줄 선 스레드를 재웠다 깨우는 데 시스템 콜이 들기 때문이다. 그래서

- 임계 구역은 **꼭 필요한 만큼만 좁게.**
- 하지만 너무 좁히면 틀린다. "확인"과 "행동"이 **같은** 임계 구역 안에 있어야 한다.

### 4-3. 락의 범위 — 자주 틀리는 세 가지

**열쇠가 다르면 소용없다.** 스레드마다 다른 객체로 `synchronized`하면 아무도 안 막힌다. 프로토타입 빈, 요청마다 `new` 하는 객체의 `synchronized` 메서드가 그렇다.

**JVM 하나만 막는다.** `synchronized`는 그 JVM 안의 스레드끼리만 막는다. 서버를 2대로 늘리면 각 서버가 자기 열쇠를 갖고 있으니 소용없다. 여러 서버 사이는 **DB 락이나 Redis 같은 분산 락**이 필요하다([Redis 문서 "Distributed Locks with Redis"](https://redis.io/docs/latest/develop/clients/patterns/distributed-locks/)).

**트랜잭션보다 안쪽에 두면 틀린다.** `@Transactional` 메서드에 `synchronized`를 붙이면, 락이 풀린 **다음에** 커밋이 일어난다(커밋은 메서드를 감싼 프록시가 한다, [Spring Framework 6.2 레퍼런스 "Understanding the Spring Framework's Declarative Transaction Implementation" (v6.2.19 원본)](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/data-access/transaction/declarative/tx-decl-explained.adoc)). 그 틈에 다음 스레드가 들어와 아직 커밋 안 된(옛) 값을 읽는다. [트랜잭션 노트 13절 재고 실험](../transactions/concept.md#13-재고-100개-주문-100건--여섯-가지-전략)의 전략 ② synchronized (tx 안)가 이 함정이다(재고 50개인데 98개 판매).

---

## 5. CAS와 Atomic — 잠그지 않고 맞추기

**CAS(Compare-And-Swap)** 는 CPU가 제공하는 원자적 명령이다(x86에서는 compare-and-exchange, [OSTEP 28.9절](https://pages.cs.wisc.edu/~remzi/OSTEP/threads-locks.pdf)).

```text
CAS(주소, 예상값, 새값):
  "지금 값이 예상값과 같으면 새값으로 바꾸고 성공, 다르면 아무것도 안 하고 실패"
  — 이 전체가 CPU 명령 하나로 원자적으로 일어난다
```

`AtomicInteger.incrementAndGet()`은 Java 코드로는 이런 CAS 반복이다([JDK 21 `Unsafe.getAndAddInt`](https://github.com/openjdk/jdk/blob/jdk-21-ga/src/java.base/share/classes/jdk/internal/misc/Unsafe.java#L2444-L2451)).

```java
// 설명용 예시 (레포에 없음) — CAS(...)는 위 CPU 명령을 뜻한다
while (true) {
    int current = value;                       // 읽고
    int next = current + 1;                    // 계산하고
    // "그사이 아무도 안 바꿨으면" 쓴다
    if (CAS(value, current, next)) return next;
    // 누가 먼저 바꿨다 → 처음부터 다시
}
```

잠그지 않으니 줄 서서 잘 일이 없다. 2절 `RaceConditionDemo` 실측(1회차)에서 70ms — 락(206ms)보다 3배 빠르다(다시 9번 돌리면 83 ~ 88ms, 락의 약 2 ~ 3분의 1). 대신 `compareAndSet` · `updateAndGet`처럼 비교하고 쓰기를 반복하는 코드는 **경합이 심하면 재시도가 늘어난다.** `incrementAndGet()`의 위 반복은 JIT가 x86에서 `lock xadd` 명령 하나로 바꿔서 재시도 없이 끝난다([HotSpot `x86_64.ad`, JDK 21](https://github.com/openjdk/jdk/blob/jdk-21-ga/src/hotspot/cpu/x86/x86_64.ad#L8373-L8382); ARM64는 LSE가 있으면 `ldadd` 한 명령, 없으면 짧은 재시도 루프, [`macroAssembler_aarch64.cpp`, JDK 21](https://github.com/openjdk/jdk/blob/jdk-21-ga/src/hotspot/cpu/aarch64/macroAssembler_aarch64.cpp#L2783-L2814)).

---

## 6. 비관적 vs 낙관적

락과 CAS는 충돌을 대하는 태도가 다르다.

| 구분      | 비관적 (pessimistic)                   | 낙관적 (optimistic)                                      |
| --------- | -------------------------------------- | -------------------------------------------------------- |
| 생각      | "충돌이 날 거야. 먼저 잠그고 시작하자" | "충돌은 드물 거야. 일단 하고, 쓸 때 확인하자"            |
| 방법      | 락을 잡고 작업                         | 작업 후 "그사이 바뀌었나" 확인, 바뀌었으면 실패 · 재시도 |
| JVM       | `synchronized`, `ReentrantLock`        | `AtomicInteger`(CAS)                                     |
| DB        | `SELECT ... FOR UPDATE`                | 버전 열 `@Version` → `UPDATE ... WHERE version = ?`      |
| 충돌 드묾 | 괜히 잠가서 손해                       | **유리** — 거의 공짜                                     |
| 충돌 잦음 | **유리** — 줄 서서 차례로              | 재시도 폭증 (트랜잭션 노트: 100건에 재시도 285번)        |

어느 쪽이 맞다는 게 아니라 **충돌이 얼마나 자주 나느냐**로 고른다. 인기 상품 하나에 주문이 몰리면 비관적, 회원이 자기 프로필을 고치는 것처럼 겹칠 일이 드물면 낙관적.

---

## 7. 데드락 — 서로를 영원히 기다리기

### 7-1. 직접 해 보기

데드락은 락이 둘 이상 필요할 때 생기므로, 예제를 카운터에서 계좌 이체로 바꾼다. 계좌 이체 두 건이 동시에 일어난다. 이체 1은 A → B(A를 잠그고 B를 잠근다), 이체 2는 B → A(B를 잠그고 A를 잠근다).

**실험 준비** — 레포의 `DeadlockDemo`(`notes/basics` 패키지)다. 계좌 A · B는 잔액 없이 락으로만 쓰는 `Object` 두 개(`ACCOUNT_A` · `ACCOUNT_B`)다. 스레드 `transfer-1`(A→B)과 `transfer-2`(B→A)가 동시에 출발해, 첫 번째 락을 잡고 0.1초 쉰 뒤 두 번째 락을 잡으러 간다. main은 최대 2.1초(`transfer-1` 2초 + `transfer-2` 0.1초) 기다린 다음 JVM에 데드락인 스레드가 있는지 묻는다(`findDeadlockedThreads()`). 맞는 결과는 두 스레드가 모두 "기다리는 중"에서 멈추는 것이다.

```bash
# DeadlockDemo.java · main() — 태스크 정의는 build.gradle · runMain
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.DeadlockDemo
```

```text
0.01s  A→B   첫 번째 락 잡음
0.01s  B→A   첫 번째 락 잡음
0.14s  A→B   두 번째 락 기다리는 중...
0.14s  B→A   두 번째 락 기다리는 중...
2.15s  main  2초가 지나도 안 끝남 → JVM 에 물어보니 데드락:
         transfer-1 는 계좌 B 를 기다리는 중, 그 락의 주인은 transfer-2
         transfer-2 는 계좌 A 를 기다리는 중, 그 락의 주인은 transfer-1
```

출력 읽는 법: 줄 앞 숫자는 프로그램이 시작한 뒤 지난 초다. 다음 칸은 누가 찍었는지다(`A→B`는 `transfer-1`, `B→A`는 `transfer-2`, `main`은 main 스레드). 들여 쓴 마지막 두 줄은 JVM이 알려 준 데드락 고리다.

```text
transfer-1 ── 쥠 ──▶ [계좌 A] ◀── 기다림 ── transfer-2
     │                                        │
  기다림                                      쥠
     ▼                                        ▼
  [계좌 B] ◀───────────── 쥠 ─────────────────┘
```

둘 다 상대가 쥔 걸 기다린다. **영원히.** JVM은 데드락을 **찾아는 주지만**(`jstack`, [`ThreadMXBean.findDeadlockedThreads()`](https://docs.oracle.com/en/java/javase/21/docs/api/java.management/java/lang/management/ThreadMXBean.html#findDeadlockedThreads())) **풀어 주지는 않는다.** 실제 서버라면 그 두 스레드는 재시작할 때까지 묶여 있다.

### 7-2. 데드락의 네 가지 조건

넷이 **모두** 성립할 때만 데드락이 생긴다. 하나만 깨면 된다([OSTEP 32.3절](https://pages.cs.wisc.edu/~remzi/OSTEP/threads-bugs.pdf)).

| 조건      | 뜻                               | 깨는 방법                                           |
| --------- | -------------------------------- | --------------------------------------------------- |
| 상호 배제 | 자원을 한 번에 하나만 쓸 수 있다 | (락의 본질이라 보통 못 깸)                          |
| 점유 대기 | 하나를 쥔 채로 다른 걸 기다린다  | 필요한 걸 한 번에 다 잡기                           |
| 비선점    | 남이 쥔 걸 빼앗을 수 없다        | **타임아웃** — 일정 시간 못 얻으면 포기 (`tryLock`) |
| 순환 대기 | A는 B를, B는 A를 기다리는 고리   | **락 잡는 순서를 고정** (가장 흔한 해법)            |

### 7-3. 순서를 고정하면

두 이체 모두 "계좌 A 먼저, 그다음 B" 순서로 잡게 바꾼다(실제로는 계좌 번호가 작은 쪽 먼저).

`ordered` 인자를 주면 `transfer-2`도 A를 먼저 잡는다. 출력의 이름표는 그대로 `B→A`다. 맞는 결과는 두 이체 모두 "이체 완료"를 찍고 main이 "데드락 없음"을 찍는 것이다.

```bash
# DeadlockDemo.java · main() — ordered 인자: 두 이체 모두 A 먼저
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.DeadlockDemo \
  -Pargs=ordered
```

```text
0.01s  A→B   첫 번째 락 잡음
0.13s  A→B   두 번째 락 기다리는 중...
0.13s  A→B   두 번째 락 잡음 → 이체 완료
0.13s  B→A   첫 번째 락 잡음
0.24s  B→A   두 번째 락 기다리는 중...
0.24s  B→A   두 번째 락 잡음 → 이체 완료
0.27s  main  데드락 없음 — 두 이체 모두 끝남
```

이체 2는 A를 먼저 잡으려다 이체 1이 끝날 때까지 기다렸고, 그다음 순서대로 끝났다. 고리가 생길 수 없다.

### 7-4. DB는 다르다

DB도 행 락으로 똑같은 데드락이 생긴다. 차이는 **DB는 데드락을 감지하면 한쪽 트랜잭션을 강제로 롤백해서 풀어 준다**는 것([MySQL 8.0 "Deadlock Detection"](https://dev.mysql.com/doc/refman/8.0/en/innodb-deadlock-detection.html)). MySQL은 즉시, PostgreSQL은 1초 기다렸다가 감지한다([PostgreSQL 16 `deadlock_timeout`](https://www.postgresql.org/docs/16/runtime-config-locks.html#GUC-DEADLOCK-TIMEOUT)). 롤백당한 쪽은 에러(MySQL `1213 Deadlock found`, [MySQL 8.0 "An InnoDB Deadlock Example"](https://dev.mysql.com/doc/refman/8.0/en/innodb-deadlock-example.html))를 받으니, 애플리케이션은 **재시도**할 준비를 해야 한다. → 트랜잭션 노트에서 실측.

---

## 8. 가시성 — 바꾼 값이 다른 스레드에 보일까

### 8-1. 직접 해 보기

작업 스레드는 `while (!stop) { spins++; }`를 돈다. 0.5초 뒤 main 스레드가 `stop = true`로 바꾼다.

**실험 준비** — 레포의 `VisibilityDemo`(`notes/basics` 패키지)다. 이번 예제는 멈춤 깃발 `stop` 하나다. 같은 실험을 일반 `boolean` 필드로 한 번, `volatile boolean` 필드로 한 번 차례로 한다. main은 0.5초(반복문이 JIT 컴파일될 만큼) 기다렸다가 `stop = true`로 바꾸고, 작업 스레드가 끝나기를 최대 2초 기다린 뒤 아직 살아 있는지 찍는다. 작업 스레드는 데몬 스레드라 안 멈춰도 프로그램은 끝난다.

```bash
# VisibilityDemo.java · main() — 태스크 정의는 build.gradle · runMain
./gradlew -q runMain -Pmain=com.example.demo.notes.basics.VisibilityDemo
```

```text
  [일반 필드] main: stop = true 로 바꿨다
  [일반 필드] 2초 뒤 작업 스레드 살아 있나? true

  [volatile] main: stop = true 로 바꿨다
  [volatile] 작업 스레드: 멈춤 신호를 봤다 (1,181,964,504번 돌았음)
  [volatile] 2초 뒤 작업 스레드 살아 있나? false
```

출력 읽는 법: `[ ]` 안은 어느 판인지다. "작업 스레드: 멈춤 신호를 봤다" 줄은 작업 스레드가 반복문을 빠져나왔을 때만 찍힌다. 일반 필드 판에는 이 줄이 없다.

일반 필드로는 **영원히 안 멈춘다.** `stop`은 분명 `true`가 됐는데 작업 스레드가 그걸 못 본다.

### 8-2. 왜?

JIT 컴파일러는 이 반복문을 보고 "이 안에서 `stop`을 바꾸는 코드가 없네? 그럼 한 번만 읽고 말자"로 최적화한다. [JLS 17.3](https://docs.oracle.com/javase/specs/jls/se21/html/jls-17.html#jls-17.3)이 같은 예로 이 최적화를 허용한다.

```java
// 설명용 예시 (레포에 없음) — 실제 코드는 VisibilityDemo.java · run()
// JIT 가 실제로 만든 것에 가까운 모양
if (!stop) {
    while (true) { spins++; }     // stop 을 다시 읽지 않는다
}
```

혼자 도는 프로그램이라면 맞는 최적화다. CPU도 비슷한 일을 한다([리눅스 커널 문서 "Linux Kernel Memory Barriers"](https://docs.kernel.org/core-api/wrappers/memory-barriers.html)). 쓴 값을 잠깐 모아 두었다가 나중에 캐시로 내보내거나, 서로 상관없어 보이는 명령의 순서를 바꾼다. 캐시끼리는 하드웨어가 맞춰 주지만([01. 6절 코어가 여러 개일 때 생기는 문제](01-computer.md#6-코어가-여러-개일-때-생기는-문제)), 값이 레지스터나 그 앞 단계에 머무는 동안은 다른 코어에서 안 보인다.
자바 메모리 모델은 "다른 스레드가 바꾼 값이 **언제** 보이는지"를 보장하지 않는다. **특별한 장치를 쓸 때만** 보장한다([JLS 17.4](https://docs.oracle.com/javase/specs/jls/se21/html/jls-17.html#jls-17.4)).

### 8-3. 보이게 하는 장치

| 장치               | 보장                                                                                                                                                                                                                                                                           |
| ------------------ | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| `volatile`         | 레지스터에 담아 두지 않고 매번 새로 읽는다. 쓴 값은 다른 스레드에 바로 보이고, volatile 쓰기 앞의 명령은 그 뒤로, volatile 읽기 뒤의 명령은 그 앞으로 넘어가지 못한다. volatile끼리는 순서가 그대로다. **원자성은 보장 안 함** (`volatile int count; count++`는 여전히 틀린다) |
| `synchronized`     | 락을 풀기 전에 쓴 모든 것이, 같은 락을 다음에 잡는 스레드에게 보인다                                                                                                                                                                                                           |
| `Atomic*`          | volatile 값 + 원자 명령(CAS · x86 `lock xadd` 등)                                                                                                                                                                                                                              |
| `final` 필드       | 생성자가 끝난 뒤에는 다른 스레드도 올바른 값을 본다(생성 중 `this`를 밖에 내보내지 않을 때)                                                                                                                                                                                    |
| 스레드 시작 · join | `start()` 전에 한 일은 새 스레드가 보고, 끝난 스레드가 한 일은 `join()` 뒤에 보인다                                                                                                                                                                                            |

이 "A가 한 일이 B에게 보인다"는 순서 보장을 **happens-before** 관계라고 부른다([JLS 17.4.5](https://docs.oracle.com/javase/specs/jls/se21/html/jls-17.html#jls-17.4.5), `final` 필드는 [17.5](https://docs.oracle.com/javase/specs/jls/se21/html/jls-17.html#jls-17.5), `volatile` 앞뒤로 못 넘어가는 순서는 [JSR-133 Cookbook](https://gee.cs.oswego.edu/dl/jmm/cookbook.html)의 "Can Reorder" 표). 처음에는 "**공유 변수는 락이나 volatile · Atomic 없이 여러 스레드가 만지지 않는다**"만 기억하면 된다.

> 이 맥(x86)에서 순서가 실제로 뒤집혀 보이는 두 경우(쓰고 나서 읽기, JIT가 바꾼 읽기 순서)와 `volatile`이 무엇을 막는지는 [Java 메모리 모델 노트](../jmm/concept.md)에서 JCStress로 센다.

---

## 9. 스레드 안전하게 짜는 습관

가장 좋은 동시성 제어는 **공유하지 않는 것**이다.

1. **지역 변수를 쓴다.** 스택은 스레드마다 따로라서 안전하다([03. JVM 4절 JVM 메모리 구조](03-jvm.md#4-jvm-메모리-구조--힙--스택--그-밖)).
2. **불변 객체를 쓴다.** 필드가 전부 `final`이고 바꾸는 메서드가 없으면(필드가 가리키는 객체도 바뀌지 않아야 한다) 아무리 공유해도 안전하다. `String`, [`LocalDate`](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/time/LocalDate.html), 불변 값만 담은 `record`([JDK 21 `Record` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/Record.html): "shallowly immutable").
3. **Spring 싱글톤 빈에 상태(필드)를 두지 않는다.** 빈 하나를 모든 요청 스레드가 공유한다([Spring Framework 6.2 레퍼런스 "Bean Scopes"의 Singleton (v6.2.19 원본)](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/core/beans/factory-scopes.adoc)). 주입받는 의존성(`final` 필드)만 둔다.
4. **스레드 안전한 도구를 쓴다.** `HashMap`([JDK 21 `HashMap` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/HashMap.html): "not synchronized") 대신 `ConcurrentHashMap`, `int` 카운터 대신 `AtomicLong`/`LongAdder`.
5. **스레드마다 따로 가질 것은 `ThreadLocal`에.** 스레드별 보관함이다. Spring은 `@Transactional`이 연 **DB 커넥션을 `ThreadLocal`에 묶어 둔다**([Spring 6.2 `DataSourceTransactionManager` 문서](https://docs.spring.io/spring-framework/docs/6.2.x/javadoc-api/org/springframework/jdbc/datasource/DataSourceTransactionManager.html)). 그래서 같은 스레드에서 부른 리포지토리들이 같은 커넥션(같은 트랜잭션)을 쓴다. 반대로, 트랜잭션 안에서 **새 스레드를 만들면 그 스레드는 트랜잭션 밖**이다([Spring Framework 6.2 레퍼런스 (v6.2.19 원본)](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/data-access/transaction/declarative/tx-decl-explained.adoc): "does not propagate to newly started threads").
   `ThreadLocal`을 직접 쓸 때 함정이 둘 있다.
   - **다 쓰면 `finally`에서 `remove()`한다.** Tomcat은 스레드를 풀에서 돌려 쓴다. 값을 남겨 두면 그 스레드가 받는 **다음 요청**이 앞 요청의 값을 본다.
   - **다른 스레드로 넘어가면 안 보인다.** `@Async`, `CompletableFuture.supplyAsync` 같은 *Async 단계 안에서는 비어 있다(`thenApply` 같은 non-async 단계는 부른 스레드에서 돌 수도 있다, [JDK 21 `CompletableFuture` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/concurrent/CompletableFuture.html)). `parallelStream()`은 부른 스레드도 일부 원소를 처리해서, 될 때도 있고 안 될 때도 있다.

   Spring이 지금 요청을 넣어 두는 `RequestContextHolder`도 `ThreadLocal`이다. 실제로 돌려 보는 실험과, 세션 유틸 안에 `ThreadLocal`을 넣어 보는 연습은 [07. 웹 7절 RequestContextHolder](07-web.md#7-requestcontextholder--인자-없이-요청을-꺼내는-법) · [8절 세션 값 덮어쓰기](07-web.md#8-직접-해-보기--세션-값-덮어쓰기)에 있다.
6. **공유해야 한다면 저장소에게 맡긴다.** 여러 서버가 공유하는 상태(재고, 잔액)는 애초에 JVM 메모리가 아니라 DB에 있다. 그러면 동시성 제어도 DB의 도구(트랜잭션, 락, 원자적 UPDATE)로 한다.

---

## 10. 같은 문제, 세 개의 무대 — JVM · DB · 서버 여러 대

이 레포의 트랜잭션 노트는 아래 표의 가운데 · 오른쪽 열을 실험한다.

| 개념           | JVM 안 (스레드끼리)             | DB (트랜잭션끼리)                                         | 서버 여러 대 (Redis 등)                                                                      |
| -------------- | ------------------------------- | --------------------------------------------------------- | -------------------------------------------------------------------------------------------- |
| 경쟁 조건      | `count++`                       | 갱신 분실(lost update), write skew                        | 두 서버가 같은 쿠폰을 동시에 발급                                                            |
| 비관적 락      | `synchronized`, `ReentrantLock` | `SELECT ... FOR UPDATE`                                   | 분산 락 (`SET key token NX PX 3000`)                                                         |
| 낙관적 (CAS)   | `AtomicInteger.compareAndSet`   | `@Version` → `WHERE version = ?`                          | `WATCH` / Lua 스크립트로 비교 후 쓰기                                                        |
| 원자적 한 동작 | `incrementAndGet()`             | `UPDATE t SET q = q - 1 WHERE q > 0`                      | `DECR`, `INCR`                                                                               |
| 데드락         | 감지만 함 (`jstack`), 안 풀림   | **감지해서 한쪽을 롤백** → 재시도 필요                    | 락에 만료 시간(TTL)을 둬서 언젠가 풀림                                                       |
| 가시성         | `volatile`, happens-before      | 격리 수준 (커밋 안 된 걸 보나? 남이 커밋한 걸 언제 보나?) | [복제 지연](../replication/concept.md#4-방금-쓴-걸-못-읽는다) (방금 쓴 걸 다른 노드가 못 봄) |
| 기다리는 한도  | `tryLock(timeout)`              | `innodb_lock_wait_timeout`, `NOWAIT`, `SKIP LOCKED`       | 락 획득 재시도 횟수 · 시간                                                                   |

한 무대에서 익힌 감각이 다른 무대에서 그대로 통한다. 다만 **무대가 커질수록 "실패"가 정상적인 결과**가 된다(DB는 데드락 피해자를 롤백하고, 분산 락은 만료되고, 네트워크는 끊긴다). 그래서 바깥으로 갈수록 **재시도와 멱등성**이 중요해진다.

### 10-1. 동시에 넣으면 id 순서가 섞인다

> 이 개념은 [쓰기 경로 노트 5절 여럿이 동시에 넣으면](../write-path/concept.md#5-여럿이-동시에-넣으면--uuidv7도-흩어진다)에서 쓴다.

**예측해 보기.** 스레드 4개가 주문 12건을 저장한다. 요청마다 INSERT 순간 auto_increment처럼 번호를 받고, 남은 일을 0 ~ 19ms 한 뒤 커밋한다. 커밋된 순서대로 id를 늘어놓으면 1, 2, 3, …, 12일까?

**실험 준비** — DB 없이 흉내 낸다. 아래 `CommitOrder.java`를 아무 폴더에 만든다(레포에 없다). auto_increment는 `AtomicLong` 카운터이고, `table`은 실제 DB 테이블이 아니라 커밋된 id를 차례로 적는 리스트다. 출력은 두 줄이다. "번호 받은 순서"는 비교용으로 찍는 고정 문자열이고, "커밋된 순서"가 실제 결과다.

<details>
<summary>코드 — <code>CommitOrder.java</code>로 저장하고 <code>java CommitOrder.java</code></summary>

```java
// CommitOrder.java — 직접 만드는 실습 파일 (레포에 없음)
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

public class CommitOrder {
    public static void main(String[] args) throws Exception {
        // DB의 auto_increment 카운터라고 치자
        AtomicLong autoIncrement = new AtomicLong();
        // 커밋된 순서
        List<Long> table = Collections.synchronizedList(new ArrayList<>());
        ExecutorService pool = Executors.newFixedThreadPool(4);
        for (int i = 0; i < 12; i++) {
            pool.submit(() -> {
                // INSERT 순간 번호를 받는다
                long id = autoIncrement.incrementAndGet();
                // 트랜잭션의 나머지 일 (0~19ms)
                sleep(ThreadLocalRandom.current().nextInt(0, 20));
                table.add(id);  // 커밋
            });
        }
        pool.shutdown();
        pool.awaitTermination(10, TimeUnit.SECONDS);
        System.out.println("번호 받은 순서: 1 2 3 4 5 6 7 8 9 10 11 12");
        System.out.println("커밋된 순서:   "
                + table.toString().replaceAll("[\\[\\],]", ""));
    }
    static void sleep(int ms) {
        try { Thread.sleep(ms); }
        catch (InterruptedException e) { throw new RuntimeException(e); }
    }
}
```

</details>

<details>
<summary>답 — 세 번 돌린 값</summary>

```text
커밋된 순서:   3 2 6 1 4 7 8 5 9 12 10 11
커밋된 순서:   1 2 4 7 3 9 5 6 10 11 12 8
커밋된 순서:   3 5 2 7 4 8 1 9 6 11 10 12
```

(매번 같은 "번호 받은 순서" 줄은 빼고, 세 번의 "커밋된 순서" 줄만 모았다.)

번호는 **받은** 순서이고, 커밋은 그 뒤에 따로 일어난다. DB에서도 같다.

- **auto_increment**: MySQL은 INSERT하는 순간 번호를 나눠 주고, 커밋까지 기다리지 않는다. 롤백해도 번호를 돌려받지 않아 빈 번호도 생긴다([MySQL 8.0 "AUTO_INCREMENT Handling in InnoDB"](https://dev.mysql.com/doc/refman/8.0/en/innodb-auto-increment-handling.html)). 번호를 나눠 주는 방식은 `innodb_autoinc_lock_mode`로 정하는데, 번호와 커밋 순서가 어긋나는 건 이 설정과 상관없다(어느 방식이든 번호는 문장이 끝날 때 이미 정해진다). 8.0 기본값 2는 여기에 더해, 표 전체를 잠그지 않는 대신 동시에 돈 INSERT 문끼리 번호를 엇갈려 나눠 줄 수 있다. 쓰기 경로 노트에서 8스레드로 넣자 묶음끼리 끝 페이지에서 엇갈려 PK 페이지 채움이 92% → 83%로 떨어졌다.
- **시각으로 만드는 id(UUIDv7 등)**: 순서는 **밀리초까지만** 있고, 같은 밀리초 안에서는 뒤가 무작위다(카운터로 순서를 지키는 구현도 있지만, 여러 스레드 · 서버가 만든 값끼리는 같은 밀리초 안에서 섞인다. [RFC 9562 5.7절](https://www.rfc-editor.org/rfc/rfc9562.html#section-5.7) · [6.2절](https://www.rfc-editor.org/rfc/rfc9562.html#section-6.2)). 쓰기 경로 실험은 밀리초마다 100행 넘게 넣어서, 8스레드에서 UUIDv7 PK의 채움이 64%까지 떨어졌다.

실무 규칙: "id가 크면 나중에 커밋됐다"고 믿지 않는다. `WHERE id > 마지막으로 읽은 id`로 새 행을 퍼 가는 배치는, 첫 실행처럼 3을 읽고 기억한 뒤에 커밋된 1 · 2를 영영 놓친다. 처리 여부는 상태 컬럼으로 표시하거나([두 번 쓰기 노트 4-2 릴레이를 만드는 두 가지 방법](../dual-write/concept.md#4-2-릴레이를-만드는-두-가지-방법)), 커밋 순서대로 남는 binlog([MySQL 8.0 "The Binary Log"](https://dev.mysql.com/doc/refman/8.0/en/binary-log.html))를 읽는다(CDC).

</details>

---

## 11. 정리

| 개념              | 한 줄                                                                |
| ----------------- | -------------------------------------------------------------------- |
| 경쟁 조건         | 타이밍에 따라 결과가 달라짐. 400만 번 중 288만 번 증발               |
| read-modify-write | 읽고 고치고 쓰기 사이에 끼어들면 갱신이 사라진다                     |
| check-then-act    | 확인과 행동 사이에 끼어들면 규칙이 깨진다 (재고 음수, 중복 가입)     |
| 원자성            | 끼어들 틈이 없는 한 덩어리. 락 · CAS · 한 동작으로 만든다            |
| 락                | 한 번에 하나만. 느리고(12배), 열쇠가 같아야 하고, JVM 하나만 막는다  |
| CAS               | 바뀌었으면 다시. 잠그지 않음. 경합이 심하면 재시도 폭증              |
| 비관 vs 낙관      | 충돌이 잦으면 비관, 드물면 낙관                                      |
| 데드락            | 서로 쥔 걸 기다림. 순서 고정 · 타임아웃으로 예방. DB는 감지해서 롤백 |
| 가시성            | 바꾼 값이 안 보일 수 있다. `volatile` · 락 · Atomic                  |
| `ThreadLocal`     | 스레드별 보관함. Spring 트랜잭션이 커넥션을 여기에 묶는다            |

### 할 수 있다

- [ ] `RaceConditionDemo`를 돌리기 전에 보호 없음 · `synchronized` · `AtomicInteger`의 결과와 빠르기 순서를 맞히고, 보호 없음이 매번 다른 값을 내는 이유를 말할 수 있다
- [ ] `Scale.java`를 돌려 계산만 · 큰 배열 · 공유 변수가 스레드를 늘릴 때 왜 다르게 움직이는지 코어 수 · 메모리 대역폭 · 캐시 라인으로 설명할 수 있다
- [ ] `DeadlockDemo`를 기본과 `ordered`로 돌려 데드락이 생기고 사라지는 것을 보이고, 네 조건 중 무엇을 깼는지 말할 수 있다
- [ ] `VisibilityDemo`의 일반 필드 판이 왜 안 멈추는지 JIT 최적화로 설명하고, `volatile`이 무엇은 보장하고 무엇은 보장하지 않는지 말할 수 있다
- [ ] `CommitOrder.java`를 돌려 id 순서와 커밋 순서가 어긋나는 것을 보이고, `WHERE id > 마지막 id`로 퍼 가는 배치가 무엇을 놓치는지 말할 수 있다

### 지금은 건너뛰어도 되는 것

| 주제                                                        | 이런 일이 생기면 펼친다                                                                      | 어디서                                                                                    |
| ----------------------------------------------------------- | -------------------------------------------------------------------------------------------- | ----------------------------------------------------------------------------------------- |
| 거짓 공유 · `LongAdder` (1-1)                               | 스레드마다 자기 변수만 쓰는데도 스레드를 늘릴수록 느려지거나, 카운터 하나에 스레드가 몰릴 때 | [거짓 공유 노트](../false-sharing/concept.md)                                             |
| happens-before와 순서 뒤집힘 (8-3)                          | 락이나 `volatile` 없이 "준비됐나" 깃발 · 설정을 스레드끼리 넘기는 코드를 리뷰할 때           | [Java 메모리 모델 노트](../jmm/concept.md)                                                |
| DB 데드락과 재시도 (7-4)                                    | 로그에 MySQL `1213 Deadlock found`가 찍힐 때                                                 | [트랜잭션 7-3절](../transactions/concept.md#7-3-데드락--mysql은-즉시-postgresql은-1초-뒤) |
| 서버 여러 대의 무대 — 분산 락 · `WATCH` (10절 표 오른쪽 열) | 서버를 두 대 이상 띄워 JVM 안의 락으로는 중복을 못 막을 때                                   | [트랜잭션 15절](../transactions/concept.md#15-서버가-여러-대일-때--redis-분산-락)         |
| 커밋 순서대로 퍼 가기 — CDC (10-1 끝)                       | 새 행을 빠짐없이 퍼 가는 배치나 릴레이를 만들 때                                             | [두 번 쓰기 4-2절](../dual-write/concept.md#4-2-릴레이를-만드는-두-가지-방법)             |

다음: [07. 웹](07-web.md) — 요청 하나가 Tomcat의 스레드 하나에 올라타는 곳. 이 장의 `ThreadLocal` · 공유 필드가 거기서 다시 나온다.

이 장의 락 · 갱신 분실을 DB 위에서 실측하는 곳은 [트랜잭션 노트](../transactions/concept.md)다.
