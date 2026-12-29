# 여러 코어가 한 캐시 라인을 쓸 때 — 거짓 공유 · 카운터 · JMH

> **심화 노트** — [배치가 느릴 때](../profiling/concept.md#지금은-건너뛰어도-되는-것)의 "건너뛰어도 되는 것" 표(JMH, 스레드를 늘려도 안 빨라짐)와 [기초 06의 1-1절](../basics/06-concurrency.md#1-1-스레드를-늘려도-안-빨라지는-이유)(공유 변수)에서 갈라졌다. 1년 차 추천 경로에는 없다. 그 두 곳을 읽고, 궁금할 때 펼친다.

스레드마다 **자기 칸만** 올리는 코드다. 서로 같은 값을 건드리지 않으니 락도 필요 없다. 스레드를 4개로 늘리면 4배 빨라질까?
같은 코드를 `AtomicLongArray`로 바꿨더니, 스레드 4개가 1개일 때보다 **느려졌다.** 왜일까?
요청 수를 세는 `AtomicLong` 하나를 스레드 2개가 올리면, 1개일 때보다 빨라질까?
`@Contended`를 붙이면 빨라진다고 해서 붙였다. 아무 차이가 없다. 왜일까?
`System.nanoTime()`으로 계산 한 번의 시간을 쟀더니 0.00ns가 나왔다. 정말 그만큼 빠를까?

모두 CPU가 메모리를 **64바이트 덩어리(캐시 라인)** 로 다룬다는 사실([Drepper 메모리 글](https://lwn.net/Articles/252125/) 3.2절), 그리고 **짧은 시간을 재는 일 자체가 어렵다**는 사실에서 나온다. 이 노트는 OpenJDK의 측정 도구 [JMH](https://openjdk.org/projects/code-tools/jmh/)로 작은 실험을 돌려, 숫자로 하나씩 확인한다. 마지막 5절에서는 이 숫자가 실제 애플리케이션에서 **언제 보이고 언제 안 보이는지**를 잰다.

절차와 출력은 [runbook.md](runbook.md), 그림은 [visual.html](visual.html).

실험은 절마다 작은 자바 클래스 하나다(모두 `src/fs/java/com/example/demo/notes/fs/` 아래). 1절은 `Math.sqrt` 한 번(`Naive` · `Sqrt`), 2절은 스레드마다 자기 칸 하나를 올리는 `long` 배열(`Pad` · `PadAtomic` · `PadAlign`), 3절은 모든 스레드가 함께 올리는 카운터 하나(`Counter`), 4절은 필드 둘짜리 통계 객체(`Fields`), 5절은 3절 카운터 사이에 다른 일을 끼운 것(`CounterWork`)이다.

> 초안을 수준이 다른 검토자 셋(초보 독자 · 사실과 실험 · 실무)이 따로 읽었다. 검토에서 2-3(실행마다 다른 숫자의 원인 — 배열이 놓인 위치), 4절(객체 크기 288 → 416바이트), 5절(어림 계산을 실측으로)이 바뀌었다. 무엇을 받고 무엇을 받지 않았는지는 [review.md](review.md)에 있다.

> **먼저 읽으면 좋은 것**
>
> - [기초 01. 컴퓨터 구조](../basics/01-computer.md) **(가장 중요)** — 4-2절 캐시 라인, 6절 "코어가 여러 개일 때"
> - [기초 06. 동시성](../basics/06-concurrency.md) — 1-1절 스레드를 늘려도 안 빨라지는 이유, 5절 CAS와 Atomic, 8절 `volatile`
> - [배치가 느릴 때](../profiling/concept.md) — 큰 프로그램에서 "어디가 느린가"를 찾는 법. 이 노트는 그 반대쪽, **아주 작은 코드 한 조각**을 잰다

환경: JDK 21.0.10(Amazon Corretto), macOS · Intel i5-8259U(물리 코어 4개, 하이퍼스레딩으로 논리 8개, 캐시 라인 64바이트, L1 데이터 캐시 32KB는 물리 코어마다 따로). JMH 1.37 · JOL 0.17(이 실험 때문에 새로 받았다, 실험 소스 세트 `src/fs`에만 넣었다). 측정은 모두 포크 1번 · 예열 3번 × 1초 · 측정 5번 × 1초이고, 같은 측정을 **두 번 이상** 돌려 범위로 적었다. 노트북이라 쓰는 코어 수에 따라 클럭이 바뀐다. 스레드 수를 늘린 숫자에는 그 영향도 섞여 있다.

## 목차

1. [짧은 시간은 어떻게 재나](#1-짧은-시간은-어떻게-재나)
2. [자기 칸만 쓰는데 스레드만큼 안 늘어난다 — 거짓 공유](#2-자기-칸만-쓰는데-스레드만큼-안-늘어난다--거짓-공유)
3. [카운터 하나를 여럿이 올리면](#3-카운터-하나를-여럿이-올리면)
4. [한 객체의 필드 둘 — `@Contended`](#4-한-객체의-필드-둘--contended)
5. [이 숫자는 언제 보이나](#5-이-숫자는-언제-보이나)
6. [할 수 있다 · PR에서 물어볼 것](#6-할-수-있다--pr에서-물어볼-것)
7. [핵심 정리 · 건너뛰어도 되는 것](#7-핵심-정리--건너뛰어도-되는-것)

---

## 1. 짧은 시간은 어떻게 재나

먼저 도구부터 본다. `Math.sqrt` 한 번이 몇 ns인지 재고 싶다. 반복문을 1,000만 번 돌리고 걸린 시간을 1,000만으로 나눈다. 같은 일을 두 번 한다. 한 번은 결과를 버리고, 한 번은 결과를 더해서 쓴다. 이것을 다섯 라운드 되풀이한다.

```java
// Naive.java · main() · 일부
for (int i = 0; i < n; i++) {
    Math.sqrt(i + 1.0);              // 결과를 버린다
}
// ...
for (int i = 0; i < n; i++) {
    acc += Math.sqrt(i + 1.0);       // 결과를 쓴다
}
```

**예측해 보기.** 계산은 똑같이 `sqrt` 한 번이다. 두 숫자는 비슷할까? 라운드가 지나면 달라질까?

```bash
# Naive.java · main() — 태스크 정의는 build.gradle · fsLab
./gradlew -q fsLab -Pmain=Naive
```

출력은 라운드마다 한 줄이다. 첫 실행의 1라운드는 이렇게 찍혔다(runbook ① 1절 — `nanoTime` 반복문).

```text
라운드 1: 결과를 버리면 0.28 ns · 결과를 쓰면 3.40 ns (sqrt 한 번)
```

아래 표는 두 번 돌린 다섯 줄을 라운드별 범위로 모았다.

| 라운드 | 결과를 버리면  | 결과를 쓰면    |
| ------ | -------------- | -------------- |
| 1      | 0.28 ~ 0.34 ns | 3.40 ~ 3.49 ns |
| 2      | 1.38 ~ 1.59 ns | 3.67 ~ 3.72 ns |
| 3 ~ 5  | **0.00 ns**    | 3.63 ~ 3.89 ns |

(실행 2번, 라운드는 한 실행 안에서 다섯 번)

결과를 버린 쪽은 3라운드부터 0.00ns다. 1,000만 번이 수십 µs 안에 끝났다는 뜻이다. `sqrt`가 공짜가 된 게 아니다. JIT 컴파일러가 "결과를 아무도 안 쓰니 계산할 필요가 없다"고 보고 **반복문을 통째로 지웠다**(dead code elimination). 1 · 2라운드 숫자가 들쭉날쭉한 건 JIT가 컴파일했다가 되돌리고 다시 컴파일하는 중이라서다. 같은 코드인데 언제 쟀느냐에 따라 숫자가 바뀐다.

짧은 코드를 손으로 재면 이런 함정이 여럿 있다.

| 함정                    | 무슨 일                                             |
| ----------------------- | --------------------------------------------------- |
| 예열 전 측정            | 처음엔 인터프리터로 돈다. JIT가 끝나면 몇 배 빨라짐([JDK 21 HotSpot 가이드 "Tiered Compilation"](https://docs.oracle.com/en/java/javase/21/vm/java-hotspot-virtual-machine-performance-enhancements.html#GUID-85BA7DE7-4AF9-47D9-BFCF-379230C66412)) |
| 결과를 버림             | JIT가 계산을 지운다(위 실험)                        |
| 상수를 넣음             | JIT가 미리 계산해 둔다(상수 접기, [JMH 예제 `JMHSample_10_ConstantFold`](https://github.com/openjdk/jmh/blob/1.37/jmh-samples/src/main/java/org/openjdk/jmh/samples/JMHSample_10_ConstantFold.java#L46-L56)) |
| 한 JVM에서 여러 개를 잼 | 앞 실험의 JIT 결정이 뒤 실험에 남는다([`JMHSample_12_Forking`](https://github.com/openjdk/jmh/blob/1.37/jmh-samples/src/main/java/org/openjdk/jmh/samples/JMHSample_12_Forking.java#L46-L53)) |

**JMH**(Java Microbenchmark Harness)는 OpenJDK가 만든 측정 도구로, 이 함정들을 대신 막아 준다. 예열 라운드를 따로 돌리고, 실험마다 새 JVM을 띄우고(포크), 메서드가 **돌려준 값을 받아서** JIT가 지우지 못하게 한다(Blackhole, [`JMHSample_08_DeadCode`](https://github.com/openjdk/jmh/blob/1.37/jmh-samples/src/main/java/org/openjdk/jmh/samples/JMHSample_08_DeadCode.java#L46-L56)). 쓰는 법은 메서드에 `@Benchmark`를 붙이는 것뿐이다.

```java
// Sqrt.java · dropped() · returned()
@Benchmark
public void dropped() { Math.sqrt(x); }          // 결과를 버린다

@Benchmark
public double returned() { return Math.sqrt(x); } // 돌려준다
```

**실험 준비** — `x`는 상수를 직접 넣지 않고 상태 객체의 필드(`double x = 12345.678`)로 둔다. 스레드 1개, 포크 1번 · 예열 3번 · 측정 5번(위 환경 줄의 기본값)이다. 지금 소스에는 상수를 넣은 셋째 벤치마크 `constant()`도 있어서 `Sqrt.constant` 줄이 하나 더 나온다. 아래 출력은 그것을 더하기 전의 실행이고, `constant()`는 [6절 할 수 있다](#6-할-수-있다--pr에서-물어볼-것)에서 예측해 본다.

```bash
# Sqrt.java · @Benchmark 셋(dropped · returned · constant)
./gradlew -q fsLab -Pbench=Sqrt
```

```text
Benchmark      Mode  Cnt  Score   Error  Units
Sqrt.dropped   avgt    5  0.418 ± 0.033  ns/op
Sqrt.returned  avgt    5  1.662 ± 0.037  ns/op
```

(실행 2번: dropped 0.411 ~ 0.418ns, returned 1.654 ~ 1.662ns)

**출력 읽는 법** — JMH 출력 위쪽에는 경고 한 덩어리(`REMEMBER: The numbers below are just data …`, Blackhole 모드 안내)가 늘 나온다. 결과는 맨 아래 표다. 한 줄이 벤치마크 하나이고, 이 노트의 다른 JMH 실험도 모두 같은 모양이다(runbook ② 1절 — JMH).

- `Mode`가 `avgt`이면 한 번에 걸린 평균 시간이라 **작을수록** 빠르다([JMH 1.37 `Mode`](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/annotations/Mode.java#L44-L52)). 2절부터 나오는 `thrpt`는 단위 시간당 횟수라 클수록 빠르다.
- `Cnt`는 측정 라운드 수(5), `Score`가 그 값이다.
- `Error`는 99.9% 신뢰 구간의 절반 폭이다. 값은 Score ± Error 사이이고, Score에 비해 크면 흔들린 측정이다.
- `Units`의 `ns/op`는 한 번에 몇 ns, 2절부터 나오는 `ops/us`는 1µs당 몇 번이다.

JMH 안에서도 결과를 버리면 숫자가 1/4로 준다. 남은 0.4ns는 JMH 측정 반복문 자체(횟수 세기 · 끝났나 확인)의 비용이다. **값을 돌려주는 것**이 JMH를 쓸 때 첫 번째 규칙이다.

> `Naive`의 "결과를 쓰면" 3.6ns와 JMH의 1.66ns가 다른 건 반복문 모양이 달라서다(정확한 원인은 이 노트에서 따지지 않는다). **숫자는 같은 도구, 같은 모양끼리만 비교한다.**

이제 이 도구로 캐시 라인을 잰다.

---

## 2. 자기 칸만 쓰는데 스레드만큼 안 늘어난다 — 거짓 공유

`long` 배열을 하나 만들고, 스레드마다 **자기 칸 하나**만 `++` 한다. 바꾸는 건 칸 사이 거리(`stride`)뿐이다.

```java
// Pad.java · stride · inc() — Me.setup()은 주석으로 줄였다
@Param({"1", "8", "16"})   // JMH가 값마다 따로 돌린다
public int stride;

// Me는 스레드마다 하나씩 생기는 객체. 자기 칸 번호 idx를 들고 있다
// 스레드 k의 칸 번호 = 16 + k × stride
// (앞 16칸은 배열 머리와 떨어뜨리려고 비운다)
@Benchmark
public void inc(Me me) {
    cells[me.idx]++;     // 내 칸만 쓴다
}
```

```text
stride 1  (8바이트 간격)   [k0|k1|k2|k3|k4|k5|k6|k7]  ← 모두 64바이트 안
stride 8  (64바이트 간격)  [k0|  ...  ] [k1|  ...  ] [k2|  ...  ]
stride 16 (128바이트 간격) [k0| ... ] [   ...   ] [k1| ... ] ...
```

`long`은 8바이트([JLS 4.2절](https://docs.oracle.com/javase/specs/jls/se21/html/jls-4.html#jls-4.2))라서 stride 1이면 스레드 8개의 칸이 모두 64바이트 안에 모인다. 한 캐시 라인이거나, 배열이 놓인 위치에 따라 두 줄에 걸친다(그 차이는 [2-3 배열이 놓인 위치](#2-3-294가-한-번-나온-이유--배열이-놓인-위치)에서 잰다). stride 8이면 칸마다 다른 캐시 라인이다. 스레드끼리 같은 칸을 쓰는 일은 어느 쪽에서도 없다. 결과는 맞다.

**실험 준비** — `cells`는 `long` 1,056칸(64 × 16 + 32) 배열 하나이고, 모든 스레드가 같은 배열을 쓴다. 칸은 모두 0에서 시작한다. 스레드는 들어온 순서대로 k = 0, 1, 2 …를 받는다. stride 1 · 8 · 16을 차례로 돌리고, 이것을 스레드 1 · 2 · 4 · 8개로 따로 돌렸다. 볼 것은 같은 스레드 수 줄에서 stride끼리의 차이다.

**예측해 보기.** 스레드 1개일 때 stride 1 · 8 · 16은 다를까? 스레드 4개일 때는? 스레드 수는 JMH 옵션 `-t`로 바꾼다.

```bash
# Pad.java · inc() — 'Pad\.'는 PadAtomic · PadAlign을 빼려고
./gradlew -q fsLab -Pbench='Pad\.' -Pargs='-t 4'
```

숫자는 **모든 스레드를 합친** 1µs당 증가 횟수다. 출력의 `ops/us`가 이것이고, `Mode`가 `thrpt`이면 **클수록** 빠르다([JMH 1.37 `Mode`](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/annotations/Mode.java#L35-L42): "total throughput over all worker threads"). 684면 1초에 약 6억 8천만 번이다. 스레드 4개 줄의 숫자를 4로 나누면 한 스레드 몫이다. 출력에는 `(stride)` 열이 붙어 stride마다 한 줄씩 나온다. 스레드 4개로 돌린 첫 실행의 결과다(runbook ③ 2절 — 자기 칸만).

```text
Benchmark  (stride)   Mode  Cnt     Score     Error   Units
Pad.inc           1  thrpt    5  1988.304 ± 136.171  ops/us
Pad.inc           8  thrpt    5  2681.986 ±  43.944  ops/us
Pad.inc          16  thrpt    5  2674.594 ±  68.750  ops/us
```

아래 표는 이런 `Score`를 스레드 수마다 두 번씩 모은 범위다.

| 스레드 | stride 1 (64바이트 안) | stride 8 (줄마다 따로) | stride 16     |
| ------ | ---------------------- | ---------------------- | ------------- |
| 1      | 684 ~ 693              | 686 ~ 694              | 686 ~ 693     |
| 2      | 945 ~ 951              | 1,357 ~ 1,369          | 1,371 ~ 1,388 |
| 4      | 1,877 ~ 1,988          | 2,676 ~ 2,682          | 2,675 ~ 2,687 |
| 8      | 1,667 ~ 1,785          | 3,185 ~ 3,299          | 3,318 ~ 3,335 |

(실행 2번. 스레드 8개는 물리 코어 4개를 둘씩 나눠 쓴다)

- 스레드 1개일 때는 세 칸이 똑같다. 칸이 어디 있든 혼자 쓰면 상관없다.
- stride 8 · 16은 스레드 수만큼 거의 그대로 늘어난다(4개에서 약 3.9배).
- stride 1도 늘기는 하지만 덜 는다. 4개에서 약 30%, 8개에서 약 45% 적다.
- stride 8과 16은 스레드 4개까지 같다. 거짓 공유는 **64바이트만 떨어져도 거의 사라진다.** 스레드 8개에서는 16이 조금 높다(옆 줄까지 미리 가져오는 CPU 동작 때문일 수 있다 — 이 동작은 [4절 `@Contended`](#4-한-객체의-필드-둘--contended)의 128바이트 빈칸에서 다시 나온다. 확인은 안 했다).

stride 1이 덜 느는 것이 **거짓 공유**(false sharing)다. 데이터는 공유하지 않는데, 데이터가 들어 있는 **캐시 라인을 공유**해서 생긴다([Drepper, Memory part 6](https://lwn.net/Articles/256433/) 6.4.1절). 일반 `long`에서는 손해가 30 ~ 45%다. 이 정도면 대부분 그냥 지나친다.

> JIT가 `cells[idx]++`를 레지스터에만 두고 메모리에 안 쓰면 이 실험은 의미가 없다. stride에 따라 숫자가 달라진다는 것 자체가, 쓰기가 매번 캐시까지 간다는 증거다.

### 2-1. 원자적으로 올리면

실무 코드의 카운터는 보통 `long[]`이 아니라 `AtomicLongArray`나 `AtomicLong`이다. 같은 실험을 `cells.incrementAndGet(idx)`로 바꿨다(`PadAtomic`). 칸이 다르니 서로 값을 덮을 일도, 재시도할 일도 없다. 배열 크기 · 칸 번호 규칙 · stride · 스레드 수는 2절 `Pad`와 같고, `cells`가 `AtomicLongArray`라는 것 하나만 다르다. 출력도 `Pad`와 같은 모양(`PadAtomic.inc` 줄이 stride마다 하나)이다.

**예측해 보기.** 스레드 4개 · stride 1일 때, 합친 처리량이 스레드 1개일 때보다 클까?

```bash
# PadAtomic.java · inc()
./gradlew -q fsLab -Pbench=PadAtomic -Pargs='-t 4'
```

| 스레드 | stride 1 (64바이트 안) | stride 8 (줄마다 따로) | stride 16 |
| ------ | ---------------------- | ---------------------- | --------- |
| 1      | 146                    | 146                    | 146 ~ 147 |
| 2      | **47 ~ 59**            | 292                    | 292 ~ 293 |
| 4      | **47 ~ 68**            | 566 ~ 567              | 565 ~ 567 |
| 8      | **87 ~ 96**            | 573 ~ 596              | 632 ~ 643 |

(실행 2번. 스레드 2개 · stride 1은 따로 6번 더 돌려 모두 8번, 그중 1번은 294 — 배열이 놓인 위치 때문이다. [2-3](#2-3-294가-한-번-나온-이유--배열이-놓인-위치)에서 잰다)

스레드를 4개로 늘렸더니 합친 처리량이 **스레드 1개(146)의 3분의 1 ~ 절반**이다. 각자 자기 칸만 쓰는데도 그렇다. 칸을 64바이트 떨어뜨리면 스레드 수만큼 그대로 늘어난다(146 → 292 → 566). 스레드 4개에서 차이는 **8 ~ 12배**다.

일반 `long`에서 30%였던 손해가 원자 연산에서는 10배 가까이 된다. 왜 이렇게 다를까?

### 2-2. 캐시 라인에는 주인이 하나다

[기초 01의 6절 코어가 여러 개일 때](../basics/01-computer.md#6-코어가-여러-개일-때-생기는-문제)에서 본 것처럼 L1 캐시는 **코어마다 따로** 있다. 같은 주소가 두 코어의 캐시에 동시에 있으면 값이 어긋날 수 있다. 그래서 하드웨어는 규칙을 하나 지킨다(캐시 일관성 프로토콜, [Drepper 메모리 글](https://lwn.net/Articles/252125/) 3.3.4절).

> **어떤 캐시 라인에 쓰려면, 그 순간 그 줄을 가진 코어는 나 하나여야 한다.**

다른 코어가 같은 줄을 들고 있으면, 쓰기 전에 그 코어의 사본을 무효로 만들고 줄을 넘겨받아야 한다. 칸이 달라도 **같은 줄**이면 똑같이 넘겨받아야 한다. 하드웨어는 64바이트 단위로만 주인을 따지기 때문이다.

```text
코어 0: k0 칸에 쓰고 싶다 → 줄의 주인이 되어야 함 → 코어 1의 사본 무효화
코어 1: k1 칸에 쓰고 싶다 → 줄을 다시 뺏어 옴     → 코어 0의 사본 무효화
코어 0: 또 k0 ...          → 다시 뺏어 옴
→ 한 줄이 코어 사이를 계속 오간다(핑퐁)
```

일반 쓰기와 원자 연산이 다른 건 **줄을 넘겨받는 동안 기다리느냐**다. 코어에는 쓸 값을 잠깐 모아 두는 작은 줄, **쓰기 대기열**(store buffer)이 있다([Intel SDM 3A권](https://cdrdv2-public.intel.com/782154/253668-sdm-vol-3a.pdf) 12.10절).

| 쓰기                                                | 줄을 넘겨받는 동안                                                         |
| --------------------------------------------------- | -------------------------------------------------------------------------- |
| 일반 `long`의 `++`                                  | 쓸 값을 쓰기 대기열에 넣고 **다음 일을 한다.** 대기열이 차면 그때는 멈춘다 |
| 원자 연산(`incrementAndGet`) · `volatile` 쓰기(x86) | 쓰기 대기열을 **먼저 비우고**, 줄을 가질 때까지 **멈춘다**                 |

`lock`이 붙은 명령은 쓰기 대기열을 비우고, 앞선 읽기 · 쓰기가 끝나기를 기다린다(같은 문서 12.10 · 9.1.2.2절). HotSpot은 x86에서 `volatile` 쓰기 뒤에 `lock addl`을 넣는다([JDK 21 `x86_64.ad`](https://github.com/openjdk/jdk/blob/jdk-21-ga/src/hotspot/cpu/x86/x86_64.ad#L6878-L6891)). 그래서 핑퐁의 비용이 원자 연산에서 훨씬 크게 드러난다. 대기열을 비우는 비용은 혼자일 때도 든다. 스레드 1개에서도 원자 연산(146)이 일반 `++`(684 ~ 693)보다 느린 이유다.

> [기초 06의 5절 CAS와 Atomic](../basics/06-concurrency.md#5-cas와-atomic--잠그지-않고-맞추기)은 `incrementAndGet`을 "실패하면 다시" 반복문으로 보여 줬다. 자바 코드는 그렇게 생겼지만, x86에서 JIT는 이것을 **재시도 없는 CPU 명령 하나**(`lock`이 붙은 더하기)로 바꾼다([JDK 21 `x86_64.ad`](https://github.com/openjdk/jdk/blob/jdk-21-ga/src/hotspot/cpu/x86/x86_64.ad#L8384-L8405)). 이 `lock`은 CPU 명령 앞에 붙는 표시로, 자바의 락(`synchronized`)과는 다르다. `PadAtomic`은 칸이 달라 재시도가 0번인데도 느렸다. 원인은 재시도가 아니라 **줄 넘겨받기**다.

### 2-3. 294가 한 번 나온 이유 — 배열이 놓인 위치

스레드 2개 · stride 1을 8번 돌렸을 때 7번은 47 ~ 59였고, 1번은 294였다. 거짓 공유가 없을 때(stride 8의 292)와 같은 숫자다.

배열이 메모리의 어디에 놓이는지는 JVM을 띄울 때마다 다르다. 8바이트 단위로만 맞춰지고 64바이트 경계에는 맞춰지지 않는다(`-XX:ObjectAlignmentInBytes` 기본값 8, [JDK 21 `java` 명령 문서](https://docs.oracle.com/en/java/javase/21/docs/specs/man/java.html#advanced-runtime-options-for-java)). 그래서 stride 1의 붙은 두 칸도, 약 8번에 1번은 **두 칸 사이로 줄 경계가 지나가** 서로 다른 줄에 놓인다. 그러면 거짓 공유가 없다.

정말 그런지, 칸이 줄의 어디에 놓일지 정해 놓고 다시 쟀다(`PadAlign`, 배열 주소는 JOL로 읽는다. JOL은 객체가 메모리 어디에 어떻게 놓이는지 보여 주는 OpenJDK 도구로, [4절](#4-한-객체의-필드-둘--contended)에서 다시 쓴다).

**실험 준비** — 2-1 `PadAtomic`의 stride 1처럼 바로 붙은 두 칸을 스레드 2개가 원자적으로 하나씩 올린다(`incrementAndGet`과 같은 원자 더하기). 다른 점은 시작 칸이다. 측정 전에 0번 칸의 주소를 64로 나눈 나머지가 `same`이면 0(줄 맨 앞), `split`이면 56(줄 맨 끝)이 될 때까지 시작 칸을 한 칸씩 민다. 출력에는 측정 전에 `[칸 위치]`, 측정 뒤에 `[끝난 뒤]` 줄이 찍힌다. 두 값이 같으면 측정 중에 GC가 배열을 옮기지 않은 것이다(runbook ⑤ 2-3 — 줄 경계 앞 · 뒤).

```bash
# PadAlign.java · setup() · inc()
./gradlew -q fsLab -Pbench=PadAlign -Pargs='-t 2'
```

```text
[칸 위치] same: 0번 칸 % 64 = 0, 1번 칸 % 64 = 8
[끝난 뒤] 0번 칸 % 64 = 0
[칸 위치] split: 0번 칸 % 64 = 56, 1번 칸 % 64 = 0
[끝난 뒤] 0번 칸 % 64 = 56
```

| 칸 위치                                       | 스레드 2개 합 |
| --------------------------------------------- | ------------- |
| `same`: 0번 칸이 줄 맨 앞 → 두 칸이 같은 줄   | 55 ~ 60       |
| `split`: 0번 칸이 줄 맨 끝 → 1번 칸은 다음 줄 | 261 ~ 287     |

(실행 2번)

칸 사이 거리는 똑같이 8바이트인데, 줄 경계 하나로 4 ~ 5배 차이가 난다. 2-1 원자 연산 실험의 표에서 스레드 8개 · stride 1(87 ~ 96)이 4개(47 ~ 68)보다 높은 것도 같은 이유다. 8칸이 대개 두 줄로 나뉘어 핑퐁이 두 무리로 갈린다.

교훈은 **같은 측정이 실행마다 크게 다를 수 있다**는 것이다. 한 번 잰 숫자로 결론을 내지 않는다. 그리고 거짓 공유는 "가까우면 생긴다"가 아니라 **"같은 줄이면 생긴다"** 다.

---

## 3. 카운터 하나를 여럿이 올리면

이번에는 정말로 **같은 값 하나**를 모든 스레드가 올린다. 요청 수 세기, 처리 건수 세기 같은 일이다. 거짓 공유가 아니라 진짜 공유다.

```java
// Counter.java · atomicLong() · synchronizedLong()
@Benchmark public long atomicLong() { return atomic.incrementAndGet(); }
@Benchmark public synchronized void synchronizedLong() { locked++; }
```

**예측해 보기.** `AtomicLong`을 스레드 2개가 올리면, 1개일 때보다 합친 처리량이 늘까 줄까? 2-1 원자 연산 실험의 stride 1과 비교하면?

```bash
# Counter.java · @Benchmark 셋(atomicLong · longAdder · synchronizedLong)
./gradlew -q fsLab -Pbench=Counter -Pargs='-t 2'
```

비교 대상으로 하나를 더 넣었다. `LongAdder`는 JDK가 주는 카운터로, 경합이 생기면 **값을 여러 칸에 나눠 더한다**(어떻게 나누는지는 바로 아래 [3-1](#3-1-longadder는-칸을-나눈다)).

```java
// Counter.java · longAdder()
@Benchmark public void longAdder() { adder.increment(); }
```

**실험 준비** — `atomic`(`AtomicLong`) · `adder`(`LongAdder`) · `locked`(일반 `long`, 메서드에 `synchronized`)는 모두 0에서 시작하고, 모든 스레드가 같은 `Counter` 객체 하나를 쓴다. 세 벤치마크는 차례로 하나씩 돈다. 스레드 1 · 2 · 4 · 8개로 따로 돌렸다. 출력은 벤치마크마다 한 줄(`Counter.atomicLong` · `Counter.longAdder` · `Counter.synchronizedLong`)이다.

1µs당 증가 횟수, 모든 스레드 합.

| 스레드 | `AtomicLong` | `LongAdder`   | `synchronized` |
| ------ | ------------ | ------------- | -------------- |
| 1      | 140 ~ 146    | 116           | 51             |
| 2      | **48 ~ 49**  | 228 ~ 229     | 35 ~ 36        |
| 4      | 56 ~ 57      | 457           | 17 ~ 19        |
| 8      | 48 ~ 54      | **646 ~ 648** | 12 ~ 16        |

(실행 2번)

- `AtomicLong`은 스레드 2개부터 **3분의 1**로 떨어지고, 더 늘려도 그대로다. 2-1 원자 연산 실험의 stride 1과 같은 숫자대다. 같은 줄을 뺏고 뺏기는 일이 같아서다.
- `synchronized`는 스레드가 늘수록 계속 준다. 락을 넘겨주는 비용이 더해진다.
- `LongAdder`는 혼자일 땐 `AtomicLong`보다 조금 느리지만(116 대 140 ~ 146), 스레드 수만큼 **늘어난다.** 8개에서 `AtomicLong`의 12배다.

[기초 06의 1-1절](../basics/06-concurrency.md#1-1-스레드를-늘려도-안-빨라지는-이유)에서 "공유 `AtomicLong`은 스레드를 늘려도 안 빨라진다"를 봤다. 그 이유가 2-2에서 본 줄 핑퐁(한 줄이 코어 사이를 계속 오가는 것)이다.

단, 이 실험은 스레드가 **쉬지 않고 올리기만** 한다. 경합이 100%인 최악의 경우다. 실제 코드는 올리는 사이에 일이 있다. 결론만 먼저 말하면, 사이에 0.2µs 남짓한 일만 있어도 이 차이는 사라진다. [5절 이 숫자는 언제 보이나](#5-이-숫자는-언제-보이나)에서 잰다.

### 3-1. `LongAdder`는 칸을 나눈다

`LongAdder`는 값을 하나에 모으지 않는다. 경합이 생기면 **칸(Cell)을 여러 개 만들어**([JDK 21 `LongAdder` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/concurrent/atomic/LongAdder.html)) 스레드마다 다른 칸에 더하고, 값을 읽을 때(`sum()`) 칸들을 모두 더한다. 2절 거짓 공유 실험의 stride 8(칸을 줄마다 따로)과 같은 생각이다. 칸끼리 거짓 공유가 생기면 소용없으니, JDK는 칸 클래스에 `@Contended`(필드 앞뒤에 빈칸을 넣으라는 JVM용 표시, [4절](#4-한-객체의-필드-둘--contended))를 붙여 두었다([JDK 21 `Striped64`](https://github.com/openjdk/jdk/blob/jdk-21-ga/src/java.base/share/classes/java/util/concurrent/atomic/Striped64.java#L59-L66), `javap`로 확인하는 명령은 runbook ⑥ 3절 — 카운터 하나).

대신 대가가 있다.

| `LongAdder`가 잘하는 것   | 못하는 것                                                                   |
| ------------------------- | --------------------------------------------------------------------------- |
| 여러 스레드가 자주 더한다 | `increment()`가 새 값을 돌려주지 않는다 → "내 번호"를 받는 데는 못 쓴다     |
| 가끔 읽는다(지표 · 통계)  | `sum()`은 칸을 다 돈다. 더하는 중에 읽으면 **그 순간의 정확한 값이 아니다**([`sum()` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/concurrent/atomic/LongAdder.html#sum()): "NOT an atomic snapshot") |
|                           | 칸마다 빈칸이 붙어 메모리를 더 쓴다(키마다 하나씩 수십만 개 두면 커진다)    |

그래서 **"세기만 하고 가끔 읽는다"** 면 `LongAdder`, **"새 값을 받아서 써야 한다"** 면 `AtomicLong`이다. Spring Boot가 쓰는 지표 라이브러리 Micrometer([Spring Boot 3.5 레퍼런스 "Metrics"](https://docs.spring.io/spring-boot/3.5/reference/actuator/metrics.html))의 `CumulativeCounter`도 안에 `DoubleAdder`(`LongAdder`의 `double`판)를 쓴다(micrometer-core 1.15.12를 `javap`로 확인, [v1.15.12 소스](https://github.com/micrometer-metrics/micrometer/blob/v1.15.12/micrometer-core/src/main/java/io/micrometer/core/instrument/cumulative/CumulativeCounter.java#L23-L30)). 직접 카운터를 만들 일이 있으면 먼저 Micrometer 카운터를 쓴다.

---

## 4. 한 객체의 필드 둘 — `@Contended`

거짓 공유는 배열에서만 생기지 않는다. 한 객체 안의 필드 둘을 스레드 둘이 나눠 쓰는 경우를 본다.

```java
// Fields.java · Stats · 일부
class Stats {
    volatile long hits;     // 스레드 A만 올린다
    volatile long misses;   // 스레드 B만 올린다
}
```

> 실험을 위해 **한 필드를 한 스레드만** 쓴다고 정했다. 실제 통계 객체처럼 여러 스레드가 같은 `hits`를 올리면, `volatile`의 `++`는 원자적이지 않아서 **값부터 샌다**([기초 06의 8절 가시성](../basics/06-concurrency.md)). 그때는 거짓 공유보다 먼저 필드마다 `LongAdder`를 쓴다.

두 필드는 객체 안에서 바로 붙어 있다. **JOL**(Java Object Layout, [OpenJDK의 객체 배치 도구](https://openjdk.org/projects/code-tools/jol/))로 몇 바이트째(`OFF`)에 놓이는지 본다.

```bash
# Layout.java · main()
./gradlew -q fsLab -Pmain=Layout
```

`Layout`은 `Stats`와 `PaddedStats`(아래에서 본다)의 표를 차례로 찍는다. 맨 앞에 JOL 경고 두 줄(`Unable to get Instrumentation`, `Unable to attach Serviceability Agent`)이 나오는데, 필드 위치를 읽는 데는 상관없다(runbook ⑦ 4절 — 필드 위치 · 크기). 표에서 `OFF`는 객체 맨 앞에서 몇 바이트째인지, `SZ`는 몇 바이트를 차지하는지다. 아래는 첫째 표다.

```text
Fields$Stats object internals:
OFF  SZ   TYPE DESCRIPTION               VALUE
  0   8        (object header: mark)     N/A
  8   4        (object header: class)    N/A
 12   4        (alignment/padding gap)
 16   8   long Stats.hits                N/A
 24   8   long Stats.misses              N/A
Instance size: 32 bytes
```

`hits`는 16바이트째, `misses`는 24바이트째다. 객체 전체가 32바이트라 대개 한 캐시 라인에 들어간다. 2절 거짓 공유 실험의 stride 1(붙은 칸이 한 줄에)과 같은 상황이다.

**예측해 보기.** 필드 쓰기가 `volatile`이다. 2절의 일반 `long`(손해 30% 안팎)과 2-1의 원자 연산(손해 5 ~ 12배) 중 어느 쪽에 가까울까? 2-2의 일반 쓰기 · 원자 연산 표를 다시 보고 고른다.

JDK에는 필드 앞뒤에 빈칸을 넣으라고 JVM에게 알려 주는 표시 `@Contended`가 있다([JEP 142](https://openjdk.org/jeps/142)). 두 필드에 붙인 `PaddedStats`의 배치는 이렇다(같은 실행이 찍는 둘째 표).

```text
Fields$PaddedStats object internals:
OFF  SZ   TYPE DESCRIPTION               VALUE
  0   8        (object header: mark)     N/A
  8   4        (object header: class)    N/A
 12 132        (alignment/padding gap)
144   8   long PaddedStats.hits          N/A
152 128        (alignment/padding gap)
280   8   long PaddedStats.misses        N/A
Instance size: 288 bytes
```

두 필드 사이에 128바이트가 들어갔다(HotSpot `ContendedPaddingWidth` 기본값 128, [JDK 21 `globals.hpp`](https://github.com/openjdk/jdk/blob/jdk-21-ga/src/hotspot/share/runtime/globals.hpp#L805-L806)). 캐시 라인 두 줄이다. 옆 줄까지 짝지어 미리 가져오는 CPU가 있어서 넉넉히 띄운다(Intel의 adjacent cache line prefetcher는 "cache line pair (128 bytes)"를 가져온다, [Intel SDM 4권](https://cdrdv2-public.intel.com/671098/335592-sdm-vol-4.pdf) 2.8절 `MSR_MISC_FEATURE_CONTROL` 비트 1).

JOL 표는 288바이트라고 하지만, 실제로는 더 크다. JVM은 마지막 `@Contended` 필드 **뒤에도** 128바이트를 덧붙여 다음 객체와 떨어뜨린다([JDK 21 `fieldLayoutBuilder.cpp`](https://github.com/openjdk/jdk/blob/jdk-21-ga/src/hotspot/share/classfile/fieldLayoutBuilder.cpp#L640-L642)의 tail padding). 이 꼬리 빈칸은 JOL 표에 안 보여서, 10만 개를 만들고 늘어난 할당 바이트로 쟀다.

```bash
# Size.java · main()
./gradlew -q fsLab -Pmain=Size
```

```text
라운드 1: Stats 32.0 바이트, PaddedStats 416.0 바이트
```

(실행 2번, 라운드 3번 모두 같다. 라운드마다 두 클래스를 10만 개씩 만들고, 이 스레드의 할당 바이트가 늘어난 만큼을 10만으로 나눠 한 줄씩 찍는다)

객체 하나가 32바이트에서 **416바이트**로 13배 커졌다. 이제 둘을 스레드 둘로 돌린다.

**실험 준비** — JMH의 `@Group`으로 스레드 둘을 한 묶음으로 돌린다. 한 스레드는 `hits`만, 다른 스레드는 `misses`만 올린다(`Stats`는 `hit()` · `miss()`, `PaddedStats`는 `hitPadded()` · `missPadded()`). 두 필드는 0에서 시작하고, 두 묶음 `adjacent`(`Stats`) · `contended`(`PaddedStats`)는 차례로 따로 돈다. `@Fork`에 `-XX:-RestrictContended`를 적어 두었다(일반 코드에서 `@Contended`가 무시되지 않게 하는 옵션, [4-1 붙였는데 효과가 없다](#4-1-붙였는데-효과가-없다)에서 본다). 출력에는 묶음 합(`Fields.adjacent`)과 스레드 하나씩(`Fields.adjacent:hit` · `:miss`) 줄이 같이 나온다. 아래 표는 합 줄이다(runbook ⑧ 4절 — 필드 둘).

```bash
# Fields.java · adjacent · contended 묶음
./gradlew -q fsLab -Pbench=Fields
```

| 객체                         | 두 스레드 합 (1µs당) |
| ---------------------------- | -------------------- |
| `Stats` (붙어 있음)          | 47.7                 |
| `PaddedStats` (`@Contended`) | **291.6 ~ 291.7**    |

(실행 2번)

약 6배다. 2-1 원자 연산 실험의 스레드 2개(47 대 292)와 거의 같은 숫자다. 2-2의 일반 쓰기 · 원자 연산 표대로 `volatile` 쓰기는 원자 연산처럼 쓰기 대기열을 비우고 기다리기 때문에, 일반 `long`이 아니라 원자 연산 쪽 숫자가 나왔다.

### 4-1. 붙였는데 효과가 없다

`@Contended`는 `jdk.internal.vm.annotation` 패키지에 있다([JDK 21 소스](https://github.com/openjdk/jdk/blob/jdk-21-ga/src/java.base/share/classes/jdk/internal/vm/annotation/Contended.java)). 이름 그대로 **JDK 내부용**이다. 일반 코드에 붙이면 JVM은 **아무 말 없이 무시한다**([JDK 21 `classFileParser.cpp`](https://github.com/openjdk/jdk/blob/jdk-21-ga/src/hotspot/share/classfile/classFileParser.cpp#L1879-L1882): "Other code silently drops some"). 일반 코드에서도 쓰게 하려면 JVM 옵션 `-XX:-RestrictContended`가 필요하다([`globals.hpp`](https://github.com/openjdk/jdk/blob/jdk-21-ga/src/hotspot/share/runtime/globals.hpp#L813-L814), 기본값 true). 지금까지의 실험은 그 옵션을 켜고 돌렸다.

옵션을 빼고 돌리면 어떻게 될까. JMH 명령줄에 JVM 옵션을 주면 코드에 적어 둔 옵션을 **대신하므로**, 기본값만 주면 옵션이 빠진다.

```bash
# Fields.java · contended 묶음 — @Fork의 옵션을 명령줄로 대신
./gradlew -q fsLab -Pbench=Fields.contended \
  -Pargs='-jvmArgsAppend -XX:+RestrictContended'
```

```text
Benchmark                    Mode  Cnt   Score   Error   Units
Fields.contended            thrpt    5  47.263 ± 0.907  ops/us
```

(실행 2번: 47.0 ~ 47.3)

`@Contended`를 붙인 클래스인데 붙이지 않은 `Stats`(47.7)와 같다. 경고도 오류도 없다. 배치를 보면 이유가 보인다(`-Prestrict`는 옵션을 빼고 띄운다. 아래는 `PaddedStats` 표의 필드 두 줄과 크기 줄이다).

```bash
# Layout.java · main() — -XX:-RestrictContended 없이 띄운다
./gradlew -q fsLab -Pmain=Layout -Prestrict
```

```text
 16   8   long PaddedStats.hits          N/A
 24   8   long PaddedStats.misses        N/A
Instance size: 32 bytes
```

빈칸이 사라지고 `Stats`와 똑같이 16 · 24바이트째에 붙었다. 이런 사정 때문에 실무 코드에서 `@Contended`를 직접 붙이는 일은 드물다. JDK 안(`LongAdder`의 칸 등)에서 쓰는 것을 알아 두는 정도면 된다.

---

## 5. 이 숫자는 언제 보이나

지금까지는 스레드가 카운터를 **쉬지 않고** 올렸다. 실제 코드는 요청 하나를 처리하고, 행 하나를 읽고, 그다음에 카운터를 올린다. 그 "사이의 일"을 넣고 다시 잰다(`CounterWork`). 사이의 일은 JMH가 주는 계산만 하는 빈 일([`Blackhole.consumeCPU`](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/infra/Blackhole.java#L531-L545))이고, 크기를 0 · 100 · 1000으로 바꾼다.

**실험 준비** — 세 벤치마크가 모두 먼저 `Blackhole.consumeCPU(work)`를 부른다. `workOnly`는 그것만 하고, `atomicLong` · `longAdder`는 그다음 카운터를 올린다. 카운터는 3절처럼 모든 스레드가 함께 쓰는 하나이고 0에서 시작한다. `work`가 0이면 3절 `Counter`와 같다. 출력에는 `(work)` 열이 붙어 벤치마크 셋 × `work` 셋, 아홉 줄이 나온다(runbook ⑨ 5절 — 사이에 일을 끼우면).

**예측해 보기.** 사이의 일이 100(스레드 1개로 한 번에 약 0.19µs)일 때, 스레드 4개에서 `AtomicLong`과 `LongAdder`의 차이는 3절 카운터 실험의 8 ~ 10배(47 ~ 57 대 457)에 비해 어떻게 될까?

```bash
# CounterWork.java · workOnly() · atomicLong() · longAdder()
./gradlew -q fsLab -Pbench=CounterWork -Pargs='-t 4'
```

1µs당 "일 + 증가" 횟수, 모든 스레드 합.

| 사이의 일 | 스레드 | 일만          | 일 + `AtomicLong` | 일 + `LongAdder` |
| --------- | ------ | ------------- | ----------------- | ---------------- |
| 0         | 1      | 305 ~ 360     | 109 ~ 110         | 109 ~ 111        |
| 0         | 4      | 1,077 ~ 1,319 | **47 ~ 60**       | **409 ~ 412**    |
| 100       | 1      | 5.2 ~ 5.4     | 5.3               | 5.1 ~ 5.3        |
| 100       | 4      | 21.1          | **20.2 ~ 21.2**   | **19.7 ~ 20.5**  |
| 1000      | 4      | 2.0           | 1.9 ~ 2.0         | 2.0              |

(실행 2번)

사이에 0.2µs 남짓한 일만 있어도, 스레드 4개에서 `AtomicLong`과 `LongAdder`는 **"일만" 한 것과 구별이 안 된다.** 쉬지 않고 올릴 때의 8 ~ 10배 차이가 사라졌다. 카운터를 올리는 시간이 일에 비해 너무 작아서 부딪힐 일이 드물기 때문이다.

웹 요청 하나는 보통 수 ms다. 이 실험의 사이의 일(0.2µs)보다 1만 배쯤 길다. 요청마다 카운터 하나를 올리는 정도로는 거짓 공유도, 진짜 공유도 **보이지 않는다.** 문제가 되는 건 [1BRC 노트](../one-billion-rows/concept.md)처럼 여러 스레드가 아주 짧은 반복문을 돌며 매 바퀴 같은 줄을 쓸 때다.

> 이 숫자는 물리 코어 4개짜리 노트북 값이다. 코어가 수십 개이거나 CPU 소켓이 둘 이상인 서버는 줄이 오가는 거리가 멀어서, 같은 실험에서 손해가 더 커진다([Drepper, Memory part 6](https://lwn.net/Articles/256433/) 6.4.1절: 프로세서 4개짜리 기계에서 390 ~ 1,147%, 4코어 한 개에서는 늘지 않음).

그래서 순서는 이렇다.

0. **먼저 [배치가 느릴 때](../profiling/concept.md)의 순서로 본다.** 스레드를 늘렸는데 안 빨라지는 원인은 대부분 DB · I/O · 커넥션 풀 크기 · 락 · GC다. CPU를 쓰고 있고, 프로파일러에서 카운터나 공유 객체 줄이 뜨거울 때만 1단계로 간다.
1. 여러 스레드가 **같이 쓰는 값**이 있는지 본다. 같은 값이면 진짜 공유(3절 카운터), 다른 값인데 가까이 있으면 거짓 공유(2절 배열 칸 · 4절 객체 필드)다.
2. 고칠 때는 **나눠서 쓰고 나중에 합친다.** 스레드마다 지역 변수에 모았다가 끝에 한 번 더하기, `LongAdder`, 스트림의 `count()` · `reduce` · `collect`.
3. 패딩(`@Contended`, 빈 필드)은 마지막이다. 메모리를 13배까지 늘리고, 옵션 없이는 조용히 무시된다.
4. 고친 뒤에는 **실제 작업**(배치 전체 시간, 처리량)으로 전후를 잰다. JMH는 고친 조각 하나만 따로 볼 때 쓴다. JMH에서 10배가 나와도 앱에서는 0%일 수 있다(위 표).

---

## 6. 할 수 있다 · PR에서 물어볼 것

이 노트를 끝내면 손으로 할 수 있는 것. 명령과 출력은 [runbook.md](runbook.md)에 있다. 3번은 runbook 맨 끝(⑪ 할 수 있다 — stride 4의 답)에 답이 있으니, 예측을 적은 뒤에 연다.

- [ ] `./gradlew -q fsLab -Pmain=Naive`를 돌려 "결과를 버리면"이 몇 라운드부터 0.00ns가 되는지 보고, **노트를 닫고** 왜 그런지 한 문장으로 말한다(1절).
- [ ] `Sqrt.java`의 `constant()`(상수를 넣은 벤치마크)가 `dropped`와 `returned` 중 어느 쪽 숫자일지 **먼저** 예측하고, `-Pbench=Sqrt`로 맞춰 본다(1절).
- [ ] `-Pbench=PadAtomic -Pargs='-t 4 -p stride=4'`(칸 사이 32바이트)를 돌리기 **전에** 결과가 stride 1과 8 중 어느 쪽에 가까울지 예측하고, 맞춰 본다(2-1절 원자 연산).
- [ ] `-Pbench=Counter`의 `-t 1`과 `-t 4` 결과를 보고, "요청 수 지표"와 "요청마다 새 값을 받아 쓰는 일"에 각각 `LongAdder` · `AtomicLong` 중 무엇을 쓸지 이유와 함께 고른다(3절 카운터).
- [ ] `-Pmain=Layout`과 `-Pmain=Layout -Prestrict`의 `OFF` 열을 비교해, `@Contended`가 무시될 때 두 필드가 어디에 놓이는지, 그래서 `Fields.contended`가 왜 47 근처인지 설명한다(4-1절 `@Contended` 무시).

PR에서 이런 코드를 보면 물어볼 것.

| 코드                                                                    | 물어볼 것                                                                                                                                             |
| ----------------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------- |
| `parallelStream().forEach(...)` 안에서 공유 카운터 · 맵 · 리스트에 쌓음 | `count()` · `collect(groupingBy(…, counting()))` · `reduce`로 스레드마다 모았다 합치면? 맵이면 `computeIfAbsent(k, x -> new LongAdder()).increment()` |
| 여러 스레드가 `long[] stats`의 `stats[threadId]++`                      | 칸이 붙어 있다. 스레드마다 지역 변수에 모았다가 끝에 합치면?                                                                                          |
| 여러 스레드가 같은 `volatile long` 필드에 `++`                          | 값이 샌다(원자적이지 않다). 필드마다 `LongAdder`로. 거짓 공유는 그다음 문제                                                                           |
| 직접 만든 `AtomicLong` 요청 카운터                                      | 지표라면 Micrometer `Counter`로. **성능 때문에 바꿀 필요는 없다**(5절 사이에 일이 있을 때). 초당 수백만 번 도는 반복문 안일 때만 따진다               |
| `adder.increment(); long no = adder.sum();`으로 "내 번호"를 얻음        | `sum()`은 그 순간의 정확한 값이 아니다. 번호가 필요하면 `AtomicLong.incrementAndGet()`                                                                |
| `@Contended`를 붙였다                                                   | `-XX:-RestrictContended`가 켜져 있나? 실제 작업의 전후 숫자는?                                                                                        |
| `System.nanoTime()` 반복문으로 "이게 2배 빠르다"                        | 결과를 쓰나? 예열했나? 한 번만 쟀나? JMH로 다시 재 보면?                                                                                              |

---

## 7. 핵심 정리 · 건너뛰어도 되는 것

**핵심** (복습용)

1. CPU는 메모리를 **64바이트 캐시 라인** 단위로 다루고, 쓰려면 그 줄의 주인이 하나여야 한다.
2. 다른 값이라도 **같은 줄**에 있으면 코어끼리 줄을 뺏고 뺏긴다. 이것이 거짓 공유다. 줄 경계 하나로 결과가 4 ~ 5배 달라질 수 있다.
3. 일반 쓰기는 쓰기 대기열 덕분에 손해가 30 ~ 45%다. 원자 연산과 `volatile` 쓰기는 대기열을 비우고 기다려서, (스레드 4개에서) **8 ~ 12배**가 된다.
4. 여러 스레드가 세기만 하는 카운터는 `LongAdder`(또는 Micrometer). 새 값을 받아 써야 하면 `AtomicLong`.
5. `@Contended`는 JDK 내부용이라 옵션 없이는 **조용히 무시된다.** 켜면 객체가 32 → 416바이트가 된다.
6. 짧은 코드는 JMH로 잰다. 결과를 돌려주고, 예열하고, 두 번 이상 잰다.
7. 사이에 0.2µs만 일이 있어도 차이는 사라졌다. **먼저 실제 작업에서 재고, 그다음 고친다.**

**지금은 건너뛰어도 되는 것**

| 지금은 건너뛰어도 되는 것                                       | 언제 볼까                                                                     |
| --------------------------------------------------------------- | ----------------------------------------------------------------------------- |
| MESI 같은 캐시 일관성 프로토콜의 상태 이름                      | Linux 서버에서 `perf c2c`([man 1 perf-c2c](https://man7.org/linux/man-pages/man1/perf-c2c.1.html))로 거짓 공유를 직접 찾을 때 |
| 빈 필드(`long p1 … p7`)나 상속 계층으로 손수 패딩하기           | `@Contended`를 쓸 수 없는 라이브러리 코드를 고칠 때(JCTools · Disruptor 방식, [Disruptor 4.0.0 `Sequence`](https://github.com/LMAX-Exchange/disruptor/blob/4.0.0/src/main/java/com/lmax/disruptor/Sequence.java#L7-L44)) |
| 하이퍼스레드 · 스레드를 코어에 묶기(affinity)                   | 같은 측정이 실행마다 크게 다르고, 배열 위치로도 설명이 안 될 때               |
| JMH의 `@State` 범위 · `@Group` · 프로파일러(`-prof`)            | 이 노트의 코드를 고쳐 자기 실험을 만들 때                                     |
| [Java 메모리 모델](../jmm/concept.md) · `volatile`의 순서 보장  | 락 없이 여러 스레드가 값을 주고받는 코드를 짤 때                              |
| NUMA(소켓이 여럿인 서버)에서 메모리 위치                        | 코어 수십 개짜리 서버에서 스레드를 늘려도 안 빨라질 때                        |
| `ConcurrentHashMap.size()`의 [`CounterCell`](https://github.com/openjdk/jdk/blob/jdk-21-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentHashMap.java#L2560-L2566), [`ThreadLocalRandom`](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/concurrent/ThreadLocalRandom.html) | JDK가 같은 "칸 나누기"를 어디에 쓰는지 궁금할 때 |

**더 읽기**

- JMH 예제 모음: OpenJDK `jmh` 저장소의 [`jmh-samples`](https://github.com/openjdk/jmh/tree/1.37/jmh-samples/src/main/java/org/openjdk/jmh/samples) (특히 [`JMHSample_08_DeadCode`](https://github.com/openjdk/jmh/blob/1.37/jmh-samples/src/main/java/org/openjdk/jmh/samples/JMHSample_08_DeadCode.java), [`JMHSample_22_FalseSharing`](https://github.com/openjdk/jmh/blob/1.37/jmh-samples/src/main/java/org/openjdk/jmh/samples/JMHSample_22_FalseSharing.java))
- `java.util.concurrent.atomic.LongAdder` · `Striped64` 소스의 주석([`LongAdder.java`](https://github.com/openjdk/jdk/blob/jdk-21-ga/src/java.base/share/classes/java/util/concurrent/atomic/LongAdder.java) · [`Striped64.java`](https://github.com/openjdk/jdk/blob/jdk-21-ga/src/java.base/share/classes/java/util/concurrent/atomic/Striped64.java), JDK 21)

**이전 / 다음** (줄기 순서)

- 이전: └ 심화 [10억 행 집계(1BRC)](../one-billion-rows/concept.md) — 목차에서 바로 위. 부모는 [배치가 느릴 때](../profiling/concept.md)
- 다음: [테스트 없는 코드 바꾸기](../legacy-seams/concept.md) — 배포 · 운영 줄기는 여기서 끝나고, 코드 · 테스트 줄기의 첫 노트다
- 이 노트는 심화라 1년 차 추천 경로 밖이다. 추천 경로는 [배포 생명주기](../deploy/concept.md)에서 끝난다
