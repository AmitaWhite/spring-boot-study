# 거짓 공유 · 카운터 · JMH — 런북

[concept.md](concept.md)의 실험을 돌리는 절차와, 2026-12-24에 이 맥에서 얻은 출력이다. 숫자는 기계와 그날의 부하에 따라 달라진다. **같은 쪽으로 몇 배 차이 나는지**를 본다.

> concept 6절 "할 수 있다" 3번(stride 4)의 답은 맨 끝 ⑪에 있다. 예측을 적은 뒤에 연다.

## 준비

- JDK 21 toolchain(레포 기본), Gradle은 JAVA_HOME 17로 띄운다(레포 규칙).
- 다른 무거운 일을 끄고 돌린다. 벤치마크는 CPU를 모두 쓴다. 스레드 8개 실험 중에는 load average가 5 안팎까지 오른다.
- 노트북은 쓰는 코어 수에 따라 클럭(터보)이 바뀐다. 스레드 수를 늘린 숫자에는 그 영향도 섞여 있다.
- 처음 한 번은 의존성을 받는다(인터넷 필요).

| 받는 것                                    | 버전 | 무엇에 쓰나                                 | 어디에만       |
| ------------------------------------------ | ---- | ------------------------------------------- | -------------- |
| `org.openjdk.jmh:jmh-core`                 | 1.37 | 벤치마크 실행기(예열 · 포크 · Blackhole)    | 소스 세트 `fs` |
| `org.openjdk.jmh:jmh-generator-annprocess` | 1.37 | `@Benchmark`를 보고 실행 코드를 만들어 준다 | 소스 세트 `fs` |
| `org.openjdk.jol:jol-core`                 | 0.17 | 객체 안 필드 위치 · 배열 주소(2-3 · 4절)    | 소스 세트 `fs` |

레포 앱(`DemoApplication`)에는 들어가지 않는다.

## 파일

모두 `src/fs/java/com/example/demo/notes/fs/` 아래에 있다.

| 파일               | 절  | 하는 일                                        |
| ------------------ | --- | ---------------------------------------------- |
| `Naive.java`       | 1   | `nanoTime` 반복문 — 결과를 버림 / 씀           |
| `Sqrt.java`        | 1   | 같은 계산을 JMH로 — 버림 · 돌려줌 · 상수       |
| `Pad.java`         | 2   | 스레드마다 자기 칸 `++`, 칸 사이 거리 `stride` |
| `PadAtomic.java`   | 2-1 | 같은 실험을 `AtomicLongArray`로                |
| `PadAlign.java`    | 2-3 | 붙은 두 칸을 줄 경계 앞 · 뒤에 일부러 놓기     |
| `Counter.java`     | 3   | 카운터 하나 — Atomic · LongAdder · 락          |
| `Fields.java`      | 4   | 필드 둘 — 붙음 · `@Contended`                  |
| `Layout.java`      | 4   | JOL로 필드 위치 출력                           |
| `Size.java`        | 4   | 객체 하나의 실제 크기(할당 바이트)             |
| `CounterWork.java` | 5   | 카운터 사이에 일을 끼우기                      |

## 명령

```bash
./gradlew -q fsLab -Pmain=Naive          # JMH 없이(1절)
./gradlew -q fsLab -Pmain=Layout         # JOL(4절)
./gradlew -q fsLab -Pmain=Size           # 객체 크기(4절)
./gradlew -q fsLab -Pbench=Sqrt          # 아래부터 JMH
./gradlew -q fsLab -Pbench='Pad\.' -Pargs='-t 4'
./gradlew -q fsLab -Pbench=PadAtomic -Pargs='-t 4'
./gradlew -q fsLab -Pbench=PadAlign -Pargs='-t 2'
./gradlew -q fsLab -Pbench=Counter -Pargs='-t 2'
./gradlew -q fsLab -Pbench=Fields
./gradlew -q fsLab -Pbench=CounterWork -Pargs='-t 4'
```

| 옵션                        | 뜻                                                                                  |
| --------------------------- | ----------------------------------------------------------------------------------- |
| `-Pbench=정규식`            | 돌릴 벤치마크 이름. `Pad`만 쓰면 `PadAtomic` · `PadAlign`도 걸려서 `'Pad\.'`로 쓴다 |
| `-Pargs='-t 4'`             | JMH 옵션. `-t`는 스레드 수                                                          |
| `-Pargs='-p stride=4'`      | `@Param` 값을 바꿔 돌린다(코드를 고치지 않아도 된다)                                |
| `-Pargs='-jvmArgsAppend …'` | 벤치마크 JVM 옵션. 코드의 `@Fork`에 적은 옵션을 **대신한다**(4-1)                   |
| `-Prestrict`                | `-Pmain`으로 띄울 때 `-XX:-RestrictContended`를 뺀다(4-1)                           |

기본값은 포크 1번 · 예열 3번 × 1초 · 측정 5번 × 1초다([build.gradle](../../../build.gradle)의 `fsLab`). 벤치마크 하나에 약 8초, `Pad`처럼 `@Param`이 셋이면 약 25초 걸린다.

## ① 1절 — `nanoTime` 반복문 (`Naive`)

```text
라운드 1: 결과를 버리면 0.28 ns · 결과를 쓰면 3.40 ns (sqrt 한 번)
라운드 2: 결과를 버리면 1.59 ns · 결과를 쓰면 3.72 ns (sqrt 한 번)
라운드 3: 결과를 버리면 0.00 ns · 결과를 쓰면 3.89 ns (sqrt 한 번)
라운드 4: 결과를 버리면 0.00 ns · 결과를 쓰면 3.81 ns (sqrt 한 번)
라운드 5: 결과를 버리면 0.00 ns · 결과를 쓰면 3.83 ns (sqrt 한 번)
```

다른 실행.

```text
라운드 1: 결과를 버리면 0.34 ns · 결과를 쓰면 3.49 ns (sqrt 한 번)
라운드 2: 결과를 버리면 1.38 ns · 결과를 쓰면 3.67 ns (sqrt 한 번)
라운드 3: 결과를 버리면 0.00 ns · 결과를 쓰면 3.68 ns (sqrt 한 번)
라운드 4: 결과를 버리면 0.00 ns · 결과를 쓰면 3.68 ns (sqrt 한 번)
라운드 5: 결과를 버리면 0.00 ns · 결과를 쓰면 3.63 ns (sqrt 한 번)
```

## ② 1절 — JMH (`Sqrt`)

```text
Benchmark      Mode  Cnt  Score   Error  Units
Sqrt.dropped   avgt    5  0.418 ± 0.033  ns/op
Sqrt.returned  avgt    5  1.662 ± 0.037  ns/op
```

JMH 출력 위쪽에는 경고 한 덩어리(`REMEMBER: The numbers below are just data …`, Blackhole 모드 안내)가 늘 나온다. 결과는 맨 아래 표다.

| 열      | 뜻                                                                                              |
| ------- | ----------------------------------------------------------------------------------------------- |
| `Mode`  | `avgt` = 한 번에 걸린 평균 시간(**작을수록** 빠름), `thrpt` = 단위 시간당 횟수(**클수록** 빠름) |
| `Cnt`   | 측정 라운드 수                                                                                  |
| `Score` | 값                                                                                              |
| `Error` | 99.9% 신뢰 구간의 절반 폭. 값은 Score ± Error 사이. Score에 비해 크면 흔들린 측정               |
| `Units` | `ns/op` = 한 번에 몇 ns, `ops/us` = 1µs당 몇 번(concept 표의 "1µs당")                           |

`constant()`(상수를 넣은 것)를 더한 뒤 두 번 돌린 결과. 이때는 기계가 조금 바빠서(load average 4 ~ 5) 위 표보다 숫자가 약간 크고 `Error`도 크다. **같은 실행 안에서** 비교한다.

```text
Benchmark      Mode  Cnt  Score   Error  Units
Sqrt.constant  avgt    5  0.492 ± 0.150  ns/op
Sqrt.dropped   avgt    5  0.523 ± 0.335  ns/op
Sqrt.returned  avgt    5  1.815 ± 0.153  ns/op
```

```text
Benchmark      Mode  Cnt  Score   Error  Units
Sqrt.constant  avgt    5  0.417 ± 0.009  ns/op
Sqrt.dropped   avgt    5  0.453 ± 0.137  ns/op
Sqrt.returned  avgt    5  1.715 ± 0.151  ns/op
```

## ③ 2절 — 자기 칸만 (`Pad`, 스레드 4)

JMH가 실험 하나마다 찍는 머리글. 설정이 맞게 들어갔는지 여기서 본다.

```text
# JMH version: 1.37
# VM version: JDK 21.0.10, OpenJDK 64-Bit Server VM, 21.0.10+7-LTS
# Blackhole mode: compiler (auto-detected, use -Djmh.blackhole.autoDetect=false 
# Warmup: 3 iterations, 1 s each
# Measurement: 5 iterations, 1 s each
# Timeout: 10 min per iteration
# Threads: 4 threads, will synchronize iterations
# Benchmark mode: Throughput, ops/time
# Benchmark: com.example.demo.notes.fs.Pad.inc
# Parameters: (stride = 1)
```

stride 1의 예열 · 측정 라운드.

```text
# Warmup Iteration   1: 2097.644 ops/us
# Warmup Iteration   2: 2113.466 ops/us
# Warmup Iteration   3: 2021.106 ops/us
Iteration   1: 1931.470 ops/us
Iteration   2: 2014.623 ops/us
Iteration   3: 2019.061 ops/us
Iteration   4: 1980.014 ops/us
Iteration   5: 1996.351 ops/us
```

결과.

```text
Benchmark  (stride)   Mode  Cnt     Score     Error   Units
Pad.inc           1  thrpt    5  1988.304 ± 136.171  ops/us
Pad.inc           8  thrpt    5  2681.986 ±  43.944  ops/us
Pad.inc          16  thrpt    5  2674.594 ±  68.750  ops/us
```

## ④ 2-1 — 원자적으로 (`PadAtomic`, 스레드 4)

```text
Benchmark      (stride)   Mode  Cnt    Score    Error   Units
PadAtomic.inc         1  thrpt    5   46.937 ±  0.345  ops/us
PadAtomic.inc         8  thrpt    5  565.526 ± 19.123  ops/us
PadAtomic.inc        16  thrpt    5  567.183 ±  9.178  ops/us
```

## ⑤ 2-3 — 줄 경계 앞 · 뒤 (`PadAlign`, 스레드 2)

`[칸 위치]`는 측정 전, `[끝난 뒤]`는 측정 후에 찍는다. 측정 중에 GC가 배열을 옮겼다면 두 값이 다르다. 맨 앞에 JOL 경고 두 줄이 나온다.

```text
[칸 위치] same: 0번 칸 % 64 = 0, 1번 칸 % 64 = 8
[끝난 뒤] 0번 칸 % 64 = 0
[칸 위치] split: 0번 칸 % 64 = 56, 1번 칸 % 64 = 0
[끝난 뒤] 0번 칸 % 64 = 56
Benchmark     (mode)   Mode  Cnt    Score    Error   Units
PadAlign.inc    same  thrpt    5   60.415 ± 16.469  ops/us
PadAlign.inc   split  thrpt    5  260.604 ± 74.509  ops/us
```

다른 실행.

```text
[칸 위치] same: 0번 칸 % 64 = 0, 1번 칸 % 64 = 8
[끝난 뒤] 0번 칸 % 64 = 0
[칸 위치] split: 0번 칸 % 64 = 56, 1번 칸 % 64 = 0
[끝난 뒤] 0번 칸 % 64 = 56
Benchmark     (mode)   Mode  Cnt    Score   Error   Units
PadAlign.inc    same  thrpt    5   55.260 ± 6.589  ops/us
PadAlign.inc   split  thrpt    5  287.045 ± 9.407  ops/us
```

## ⑥ 3절 — 카운터 하나 (`Counter`)

스레드 2개.

```text
Benchmark                  Mode  Cnt    Score   Error   Units
Counter.atomicLong        thrpt    5   48.200 ± 0.910  ops/us
Counter.longAdder         thrpt    5  228.406 ± 4.398  ops/us
Counter.synchronizedLong  thrpt    5   35.104 ± 2.187  ops/us
```

스레드 8개.

```text
Benchmark                  Mode  Cnt    Score    Error   Units
Counter.atomicLong        thrpt    5   47.674 ±  1.203  ops/us
Counter.longAdder         thrpt    5  648.479 ± 22.952  ops/us
Counter.synchronizedLong  thrpt    5   15.960 ±  0.550  ops/us
```

3-1 — `LongAdder`의 칸 클래스에 `@Contended`가 붙어 있는지(JDK 21의 `javap`).

```bash
javap -p -v 'java.util.concurrent.atomic.Striped64$Cell' | grep Contended
```

```text
  #80 = Utf8               Ljdk/internal/vm/annotation/Contended;
    jdk.internal.vm.annotation.Contended
```

## ⑦ 4절 — 필드 위치 (`Layout`) · 크기 (`Size`)

맨 앞에 JOL 경고 두 줄(`Unable to get Instrumentation`, `Unable to attach Serviceability Agent`)이 나온다. 필드 위치를 읽는 데는 상관없다.

```text
Fields$Stats object internals:
OFF  SZ   TYPE DESCRIPTION               VALUE
  0   8        (object header: mark)     N/A
  8   4        (object header: class)    N/A
 12   4        (alignment/padding gap)   
 16   8   long Stats.hits                N/A
 24   8   long Stats.misses              N/A
Instance size: 32 bytes
Space losses: 4 bytes internal + 0 bytes external = 4 bytes total
Fields$PaddedStats object internals:
OFF  SZ   TYPE DESCRIPTION               VALUE
  0   8        (object header: mark)     N/A
  8   4        (object header: class)    N/A
 12 132        (alignment/padding gap)   
144   8   long PaddedStats.hits          N/A
152 128        (alignment/padding gap)   
280   8   long PaddedStats.misses        N/A
Instance size: 288 bytes
Space losses: 260 bytes internal + 0 bytes external = 260 bytes total
```

`-Prestrict`(`@Contended`가 무시되게)로 띄우면 `PaddedStats`는 이렇다.

```bash
./gradlew -q fsLab -Pmain=Layout -Prestrict
```

```text
Fields$PaddedStats object internals:
OFF  SZ   TYPE DESCRIPTION               VALUE
  0   8        (object header: mark)     N/A
  8   4        (object header: class)    N/A
 12   4        (alignment/padding gap)   
 16   8   long PaddedStats.hits          N/A
 24   8   long PaddedStats.misses        N/A
Instance size: 32 bytes
Space losses: 4 bytes internal + 0 bytes external = 4 bytes total
```

실제 크기. JOL 표에는 288바이트로 나오지만 마지막 필드 뒤의 128바이트까지 더해 416바이트다.

```text
라운드 1: Stats 32.0 바이트, PaddedStats 416.0 바이트
라운드 2: Stats 32.0 바이트, PaddedStats 416.0 바이트
라운드 3: Stats 32.0 바이트, PaddedStats 416.0 바이트
```

다른 실행도 세 라운드 모두 32.0 · 416.0이었다. `-Prestrict`로 띄우면 `PaddedStats`도 32.0이다.

## ⑧ 4절 — 필드 둘 (`Fields`)

`Fields.adjacent`가 두 스레드 합, `:hit` · `:miss`가 스레드 하나씩이다.

```text
Benchmark                     Mode  Cnt    Score   Error   Units
Fields.adjacent              thrpt    5   47.722 ± 1.673  ops/us
Fields.adjacent:hit          thrpt    5   23.816 ± 1.505  ops/us
Fields.adjacent:miss         thrpt    5   23.906 ± 2.027  ops/us
Fields.contended             thrpt    5  291.578 ± 6.090  ops/us
Fields.contended:hitPadded   thrpt    5  145.792 ± 2.998  ops/us
Fields.contended:missPadded  thrpt    5  145.786 ± 3.097  ops/us
```

4-1 — 명령줄의 `-jvmArgsAppend`가 코드의 `@Fork(jvmArgsAppend = "-XX:-RestrictContended")`를 대신하므로, 결과적으로 옵션을 빼고 돌린 것이 된다. 머리글의 `# VM options:` 줄에 `-XX:+RestrictContended`만 남아 있는 것으로 확인했다.

```bash
./gradlew -q fsLab -Pbench=Fields.contended \
  -Pargs='-jvmArgsAppend -XX:+RestrictContended'
```

```text
Benchmark                     Mode  Cnt   Score   Error   Units
Fields.contended             thrpt    5  47.263 ± 0.907  ops/us
Fields.contended:hitPadded   thrpt    5  23.584 ± 1.841  ops/us
Fields.contended:missPadded  thrpt    5  23.679 ± 1.441  ops/us
```

## ⑨ 5절 — 사이에 일을 끼우면 (`CounterWork`, 스레드 4)

`work`가 사이의 일 크기(`Blackhole.consumeCPU`의 토큰 수)다.

```text
Benchmark               (work)   Mode  Cnt     Score    Error   Units
CounterWork.atomicLong       0  thrpt    5    47.194 ±  0.227  ops/us
CounterWork.atomicLong     100  thrpt    5    20.208 ±  0.538  ops/us
CounterWork.atomicLong    1000  thrpt    5     1.991 ±  0.059  ops/us
CounterWork.longAdder        0  thrpt    5   408.935 ± 48.318  ops/us
CounterWork.longAdder      100  thrpt    5    20.534 ±  1.012  ops/us
CounterWork.longAdder     1000  thrpt    5     2.024 ±  0.043  ops/us
CounterWork.workOnly         0  thrpt    5  1318.824 ± 65.718  ops/us
CounterWork.workOnly       100  thrpt    5    21.113 ±  0.286  ops/us
CounterWork.workOnly      1000  thrpt    5     2.029 ±  0.044  ops/us
```

## ⑩ 두 번 잰 값 모아 보기

모두 1µs당 횟수, 모든 스레드 합. 칸마다 `첫 실행 / 둘째 실행`이다. 둘째 실행은 스레드 1 → 8 · `Pad` → `PadAtomic` → `Counter` 순으로 한 번에 이어 돌렸다.

`Pad` (일반 `long`)

| 스레드 | stride 1            | stride 8            | stride 16           |
| ------ | ------------------- | ------------------- | ------------------- |
| 1      | 683.971 / 693.048   | 686.286 / 694.425   | 685.669 / 693.311   |
| 2      | 951.040 / 944.645   | 1356.878 / 1368.906 | 1371.010 / 1387.807 |
| 4      | 1988.304 / 1876.578 | 2681.986 / 2676.225 | 2674.594 / 2686.714 |
| 8      | 1785.216 / 1667.162 | 3184.849 / 3299.343 | 3317.870 / 3334.958 |

`PadAtomic`

| 스레드 | stride 1          | stride 8          | stride 16         |
| ------ | ----------------- | ----------------- | ----------------- |
| 1      | 146.347 / 146.298 | 146.063 / 146.347 | 145.742 / 146.860 |
| 2      | 48.145 / 293.694  | 291.998 / 291.609 | 292.688 / 291.573 |
| 4      | 46.937 / 67.722   | 565.526 / 566.985 | 567.183 / 565.108 |
| 8      | 95.928 / 87.102   | 572.681 / 596.362 | 632.083 / 643.078 |

`PadAtomic` 스레드 2 · stride 1은 둘째 실행에서 293.694가 나와서, 같은 조건으로 여섯 번 더 돌렸다.

```text
47.456 48.396 59.244 48.403 46.723 46.716
```

여덟 번 중 한 번만 294 근처였다(concept 2-3).

`Counter`

| 스레드 | `atomicLong`      | `longAdder`       | `synchronizedLong` |
| ------ | ----------------- | ----------------- | ------------------ |
| 1      | 145.642 / 140.169 | 116.374 / 115.568 | 50.709 / 50.963    |
| 2      | 48.200 / 49.463   | 228.406 / 228.615 | 35.104 / 36.172    |
| 4      | 56.241 / 57.398   | 456.599 / 456.890 | 17.303 / 19.279    |
| 8      | 47.674 / 54.014   | 648.479 / 645.896 | 15.960 / 11.744    |

`CounterWork`

| 스레드 · work | `workOnly`          | `atomicLong`      | `longAdder`       |
| ------------- | ------------------- | ----------------- | ----------------- |
| 1 · 0         | 304.866 / 359.863   | 108.767 / 110.193 | 109.038 / 111.136 |
| 1 · 100       | 5.225 / 5.360       | 5.329 / 5.307     | 5.127 / 5.316     |
| 1 · 1000      | 0.512 / 0.505       | 0.503 / 0.508     | 0.474 / 0.507     |
| 4 · 0         | 1076.682 / 1318.824 | 60.270 / 47.194   | 412.451 / 408.935 |
| 4 · 100       | 21.128 / 21.113     | 21.191 / 20.208   | 19.651 / 20.534   |
| 4 · 1000      | 2.018 / 2.029       | 1.906 / 1.991     | 1.973 / 2.024     |

`PadAlign`(스레드 2): same 60.415 / 55.260, split 260.604 / 287.045.
`Fields`: adjacent 47.722 / 47.712, contended 291.578 / 291.694, `+RestrictContended`의 contended 47.263 / 47.031.
`Sqrt`: dropped 0.418 / 0.411, returned 1.662 / 1.654.

## ⑪ 할 수 있다 — stride 4의 답

concept 6절에서 `-p stride=4`로 돌려 보라고 했다. stride 4는 칸 사이 32바이트라 **두 스레드씩** 한 줄을 나눠 쓴다. 이 맥에서 스레드 4개로 두 번 돌린 값이다.

| 실험        | stride 4 (두 번) | 참고: stride 1 · stride 8     |
| ----------- | ---------------- | ----------------------------- |
| `Pad`       | 2,097 · 2,069    | 1,877 ~ 1,988 · 2,676 ~ 2,682 |
| `PadAtomic` | 95 · 207         | 47 ~ 68 · 566 ~ 567           |

둘 사이, stride 1 쪽에 가깝다. 줄 하나를 나눠 쓰는 스레드가 넷에서 둘로 줄었을 뿐, 여전히 줄이 오간다. `PadAtomic`이 두 번에 두 배 차이 나는 것도 2-3과 같은 이유로 본다. 배열이 놓인 위치에 따라, 네 칸이 두 쌍으로 나뉘어 두 줄을 쓰기도 하고(약 95), 줄 경계가 한 쌍 사이를 지나 한 쌍 + 혼자 둘이 되기도 한다(더 높다). 이 설명은 돌려서 확인하지는 않았다.

## 정리

실험이 끝나도 지울 것은 없다. 소스 세트 `fs`는 기본 `./gradlew test`와 레포 앱에 들어가지 않는다. 받은 jar는 Gradle 캐시(`~/.gradle/caches`)에 남는다.
