# 10억 행 집계(1BRC) 실습 런북

[concept.md](concept.md)의 내용을 **직접 돌려서 확인**하는 절차다. 기대 출력은 전부 이 프로젝트에서 실제로 실행해 받은 값이다(MacBook Pro 2018, i5-8259U 4코어 8스레드, RAM 8GB).
시간은 기계마다 다르다. **비율**(몇 배 빨라졌나, user가 real의 몇 배인가)과 **OK**(정답과 같음)를 보면 된다.

## 목차

<!-- GitHub 앵커는 ①② 같은 원문자를 뺀다. markdownlint 의 앵커 규칙과 달라서 이 목차만 검사를 끈다. -->
<!-- markdownlint-disable MD051 -->

- [사전 준비](#사전-준비)
- [① 데이터 만들기와 V0](#-데이터-만들기와-v0)
- [② V0 → V5 한 줄씩 — 속도와 정답](#-v0--v5-한-줄씩--속도와-정답)
- [③ JFR — 어디에 CPU를 쓰는가, 무엇을 할당하는가](#-jfr--어디에-cpu를-쓰는가-무엇을-할당하는가)
- [④ GC 로그 · GC 바꾸기 · Epsilon](#-gc-로그--gc-바꾸기--epsilon)
- [⑤ JIT — 컴파일 로그 · 인라이닝 · deopt · 컴파일러 고르기](#-jit--컴파일-로그--인라이닝--deopt--컴파일러-고르기)
- [⑥ 10억 행 — mmap vs read()](#-10억-행--mmap-vs-read)
- [⑦ GraalVM 네이티브 이미지](#-graalvm-네이티브-이미지)
- [정리 · 뒷정리](#정리--뒷정리)

<!-- markdownlint-enable MD051 -->

---

## 사전 준비

### 이 실습이 추가한 것

| 파일                                   | 역할                                                       |
| -------------------------------------- | ---------------------------------------------------------- |
| `notes/obrc/CreateMeasurements`        | 측정 데이터 생성기 (시드 고정 → 항상 같은 파일)            |
| `notes/obrc/V0Baseline` ~ `V6ReadSwar` | 한 단계씩 최적화한 7개 버전 — 각 파일 맨 위 주석에 바꾼 것 |
| `docs/notes/one-billion-rows/run.sh`   | 클래스 하나를 JDK 21로 바로 실행 (`JAVA_OPTS`로 옵션 추가) |
| `docs/notes/one-billion-rows/bench.sh` | 여러 번 돌려 real · user · sys · maxRSS + 정답 비교        |

Spring과 무관한 순수 자바 `main` 예제다. 앱(`bootRun`, 8080)에는 영향이 없다.

### JDK와 컴파일

컴파일은 Gradle(toolchain 21), 실행은 Gradle 없이 `java`를 직접 부른다. Gradle을 거치면 Gradle 데몬 시간이 섞여 측정이 흐려진다.
아래 명령은 전부 **프로젝트 루트**에서 실행한다. fish라면:

```bash
set -gx JAVA_HOME $HOME/.sdkman/candidates/java/17.0.18-amzn
```

zsh라면 `export JAVA_HOME=$HOME/.sdkman/candidates/java/17.0.18-amzn`. 이후 명령은 fish · zsh 어느 쪽에 붙여 넣어도 돈다.

```bash
./gradlew -q compileJava
```

`run.sh` · `bench.sh`는 `~/.sdkman/candidates/java/21.0.10-amzn/bin/java`를 쓴다. 다른 JDK를 쓰려면 앞에 `JAVA=경로`를 붙인다.
JFR 등 도구도 21의 것을 쓴다:

```text
~/.sdkman/candidates/java/21.0.10-amzn/bin/jfr
~/.sdkman/candidates/java/21.0.10-amzn/bin/javap
```

### 디스크

| 파일                   | 크기   | 용도                       |
| ---------------------- | ------ | -------------------------- |
| `build/obrc/m1m.txt`   | 13MB   | 정답 확인 · JIT 실험       |
| `build/obrc/m10m.txt`  | 133MB  | 컴파일 로그 실험           |
| `build/obrc/m100m.txt` | 1.33GB | 주 측정 (RAM에 다 들어감)  |
| `build/obrc/m1b.txt`   | 13.3GB | ⑥ 전용 (RAM보다 큼) — 선택 |

`build/`는 `.gitignore`에 들어 있어 커밋되지 않는다. 측정에 쓴 파일도 레포에 없고 측정 후 지웠다 — 아래 [데이터 생성 방식](#데이터-생성-방식--지워도-똑같이-다시-만든다)대로 만들면 **바이트까지 같은 파일**이 다시 나온다. 다 끝나면 [뒷정리](#정리--뒷정리)로 지운다.

---

## ① 데이터 만들기와 V0

### 데이터 생성 방식 — 지워도 똑같이 다시 만든다

생성기는 [`CreateMeasurements`](../../../src/main/java/com/example/demo/notes/obrc/CreateMeasurements.java)다. 인자는 `행 수 출력파일` 둘.

| 항목        | 정한 방식                                                                                                   |
| ----------- | ----------------------------------------------------------------------------------------------------------- |
| 한 줄       | `관측소이름;기온\n` — 기온은 -99.9 ~ 99.9, 소수점 한 자리, 앞자리 0 없음(`4.5`, `-12.3`)                    |
| 관측소      | 159곳, 이름과 연평균 기온은 이 레포에서 정한 대략적인 값. 한글(글자당 3바이트) · 악센트 이름을 일부러 섞음  |
| 이름 길이   | 최대 16바이트(`Ho Chi Minh City`, `Saint Petersburg`), 쉼표 · 세미콜론 없음                                 |
| 관측소 선택 | 줄마다 159곳 중 하나를 균등하게 무작위로                                                                    |
| 기온        | 그 관측소 평균 + 표준정규분포 × 10 (Box–Muller로 직접 계산), -99.9 ~ 99.9로 자른 뒤 소수 첫째 자리로 반올림 |
| 난수        | 100만 줄 = 블록 1개. 블록마다 `SplittableRandom(0x1B2C ^ 블록번호 × 0x9E3779B97F4A7C15)`                    |
| 병렬 생성   | 블록을 CPU 수만큼 동시에 만들되 파일에는 **블록 번호 순서대로** 쓴다                                        |

블록 번호만으로 시드가 정해지므로:

- 몇 번을 만들어도, 몇 코어에서 만들어도 **같은 파일**이 나온다(JDK 버전에도 무관하도록 `nextGaussian` 대신 Box–Muller를 직접 썼다).
- 작은 파일은 큰 파일의 **앞부분과 똑같다** — 1M 행 파일 = 1억 행 파일의 처음 13,284,118바이트.
- 한 줄 평균 13.28바이트 → 1억 행 1.33GB, 10억 행 13.3GB.

원래 대회의 생성기와 같은 아이디어(평균 ± 정규분포)지만 코드와 관측소 목록은 새로 만들었다. 원 대회 파일과는 내용이 다르다.

다시 만든 파일이 이 문서의 측정에 쓴 것과 같은지는 지문으로 확인한다(macOS `md5 -q`, Linux `md5sum`):

| 파일             | 크기(바이트)   | MD5                                |
| ---------------- | -------------- | ---------------------------------- |
| `m1m.txt`        | 13,284,118     | `8e36f57e01b1f9e1ae3b3be788016dc9` |
| `m10m.txt`       | 132,822,159    | `fad5b545b81ea77f95285f110f4ba1cf` |
| `m100m.txt`      | 1,328,059,806  | `41500e80d80ed0cde08170f7188c3e98` |
| `m1b.txt`        | 13,280,539,013 | `f60099c9d5c73db05aa5bd91d47a13ed` |
| `m1m.expected`   | 4,008          | `42dfacf3a8be03dd292c869ef01a69af` |
| `m100m.expected` | 4,023          | `dc88248e3b40923e593a762d8a200aa3` |
| `m1b.expected`   | 4,023          | `6af7acd0152d9dcfdf2531e90c5fcc86` |

```bash
md5 -q build/obrc/m1m.txt
```

```text
8e36f57e01b1f9e1ae3b3be788016dc9
```

### 만들기

```bash
docs/notes/one-billion-rows/run.sh CreateMeasurements 1000000 build/obrc/m1m.txt
```

```text
완료: build/obrc/m1m.txt (13,284,118 bytes, 0.2초)
```

```bash
head -3 build/obrc/m1m.txt
```

```text
Kraków;-9.0
Taipei;42.5
Beijing;38.0
```

나머지도 만든다(1억 행 3.5초, 10억 행 28초 — 4코어 병렬 생성).

```bash
docs/notes/one-billion-rows/run.sh CreateMeasurements 10000000 \
  build/obrc/m10m.txt
```

```bash
docs/notes/one-billion-rows/run.sh CreateMeasurements 100000000 \
  build/obrc/m100m.txt
```

```text
100,000,000 / 100,000,000 행
완료: build/obrc/m100m.txt (1,328,059,806 bytes, 3.5초)
```

### 정답 파일 — 가장 단순한 V0의 출력

```bash
docs/notes/one-billion-rows/run.sh V0Baseline build/obrc/m1m.txt \
  > build/obrc/m1m.expected
```

```bash
cut -c1-78 build/obrc/m1m.expected
```

```text
{Accra=-7.0/26.7/62.1, Addis Ababa=-20.8/16.1/51.0, Alexandria=-16.7/20.2/56.6
```

1억 행 정답도 같은 방식으로 만든다(30초 걸린다).

```bash
docs/notes/one-billion-rows/run.sh V0Baseline build/obrc/m100m.txt \
  > build/obrc/m100m.expected
```

`bench.sh`는 입력이 `X.txt`면 `X.expected`와 출력을 비교해 `OK` / `DIFF`를 찍는다.

---

## ② V0 → V5 한 줄씩 — 속도와 정답

```bash
docs/notes/one-billion-rows/bench.sh V0Baseline build/obrc/m100m.txt 1
```

```text
V0Baseline     #1  real 30.15s  user  29.47s  sys  0.90s  rss   148MB  OK
```

V1부터는 3번씩 돌린다. 버전 이름만 바꿔 가며:

```bash
docs/notes/one-billion-rows/bench.sh V1Bytes build/obrc/m100m.txt 3
```

이 프로젝트에서 받은 출력(V1~V5):

```text
V1Bytes        #1  real  8.34s  user   7.94s  sys  0.40s  rss   114MB  OK
V1Bytes        #2  real  8.24s  user   7.90s  sys  0.37s  rss   114MB  OK
V1Bytes        #3  real  8.43s  user   7.97s  sys  0.45s  rss   114MB  OK
V2Parallel     #1  real  2.48s  user  15.98s  sys  0.64s  rss   213MB  OK
V2Parallel     #2  real  2.60s  user  16.56s  sys  0.72s  rss   227MB  OK
V2Parallel     #3  real  2.67s  user  17.31s  sys  0.80s  rss   218MB  OK
V3OwnHashTable #1  real  1.46s  user   9.30s  sys  0.33s  rss    59MB  OK
V3OwnHashTable #2  real  1.48s  user  10.02s  sys  0.33s  rss    61MB  OK
V3OwnHashTable #3  real  1.54s  user  10.48s  sys  0.33s  rss    56MB  OK
V4Mmap         #1  real  1.52s  user   9.98s  sys  0.56s  rss  1310MB  OK
V4Mmap         #2  real  1.55s  user  10.10s  sys  0.53s  rss  1310MB  OK
V4Mmap         #3  real  1.55s  user  10.18s  sys  0.54s  rss  1310MB  OK
V5Swar         #1  real  0.88s  user   5.36s  sys  0.49s  rss  1310MB  OK
V5Swar         #2  real  0.87s  user   5.28s  sys  0.49s  rss  1310MB  OK
V5Swar         #3  real  0.89s  user   5.29s  sys  0.50s  rss  1310MB  OK
```

볼 것:

| 관찰                              | 이유 (concept)                                         |
| --------------------------------- | ------------------------------------------------------ |
| V1: user ≈ real                   | 1스레드. V0 대비 3.6배는 String · double 제거 덕 (3절) |
| V2: user가 real의 6.5배, V1의 2배 | 8스레드 + 하이퍼스레딩 · 할당 경합 (4절)               |
| V3: user 16 → 10                  | 줄마다 String을 안 만든다 — CPU 일 자체가 줄었다 (5절) |
| V4: 시간은 그대로, RSS만 1310MB   | 복사는 병목이 아니었다. RSS = 매핑한 파일 페이지 (6절) |
| V5: user 10 → 5.3                 | 8바이트씩 · 분기 없음 · 범위 검사 없음 (7절)           |

### 스레드 수 바꾸기

모든 병렬 버전은 두 번째 인자로 스레드 수를 받는다.

```bash
docs/notes/one-billion-rows/bench.sh V5Swar build/obrc/m100m.txt 2
```

`bench.sh`는 스레드 인자를 받지 않으니 `time`으로 직접:

```bash
/usr/bin/time -p docs/notes/one-billion-rows/run.sh V5Swar \
  build/obrc/m100m.txt 1 > /dev/null
```

```text
real 3.04
user 2.70
sys 0.40
```

마지막 인자를 2 · 4 · 8 · 16으로 바꿔 보면: 1.90 · 1.06 · 0.82 · 0.87초. 4까지 직선, 4 → 8은 1.3배(하이퍼스레딩), 16은 오히려 느리다.

---

## ③ JFR — 어디에 CPU를 쓰는가, 무엇을 할당하는가

JFR(Java Flight Recorder)은 JDK에 들어 있는 저부하 프로파일러다. `settings=profile`은 샘플링을 촘촘하게 한다.

```bash
JAVA_OPTS=-XX:StartFlightRecording=filename=build/obrc/v1.jfr,settings=profile \
  docs/notes/one-billion-rows/run.sh V1Bytes build/obrc/m100m.txt > /dev/null
```

```bash
~/.sdkman/candidates/java/21.0.10-amzn/bin/jfr view hot-methods \
  build/obrc/v1.jfr
```

```text
Method                                                    Samples Percent
--------------------------------------------------------- ------- -------
com.example.demo.notes.obrc.V1Bytes.main(String[])            171  26.93%
java.lang.String.<init>(Charset, byte[], int, int)            138  21.73%
java.util.HashMap.computeIfAbsent(Object, Function)           101  15.91%
java.util.HashMap.hash(Object)                                 79  12.44%
java.lang.String.<init>(byte[], int, int, Charset)             57   8.98%
java.lang.StringLatin1.hashCode(byte[])                        50   7.87%
```

(열 너비는 줄였다.) `String` 생성과 `HashMap`이 거의 70%다.

```bash
~/.sdkman/candidates/java/21.0.10-amzn/bin/jfr view allocation-by-class \
  build/obrc/v1.jfr
```

```text
Object Type                                        Allocation Pressure
-------------------------------------------------- -------------------
byte[]                                                          52.32%
java.lang.String                                                47.68%
```

```bash
~/.sdkman/candidates/java/21.0.10-amzn/bin/jfr summary build/obrc/v1.jfr
```

이벤트 개수 중 두 줄만 보면:

```text
jdk.ObjectAllocationSample               2640         37279
jdk.GarbageCollection                      55          1160
```

같은 걸 `V0Baseline`, `V3OwnHashTable`로 바꿔 돌린 결과:

| 버전 | hot method 상위                                                                                               | 할당 샘플 | GC  |
| ---- | ------------------------------------------------------------------------------------------------------------- | --------- | --- |
| V0   | parseDouble 14% · substring 13% · split 12% · readJavaFormatString 12% · readLine 12% · TreeMap 9% · UTF-8 7% | —         | —   |
| V1   | main 27% · String 생성 22+9% · HashMap 16+12% · hashCode 8%                                                   | 2,640     | 55  |
| V3   | work 58% · `ArraysSupport.mismatch`(이름 비교) 39%                                                            | 20        | 1   |

V3는 할당이 사라졌고, 남은 비용은 이름 비교 → V5에서 8바이트씩 비교로 바꾼다.

> GUI로 보고 싶으면 JDK Mission Control(JMC)로 `.jfr` 파일을 열면 된다(별도 설치).

---

## ④ GC 로그 · GC 바꾸기 · Epsilon

### GC 로그

```bash
JAVA_OPTS="-Xlog:gc:file=build/obrc/gc-V2Parallel.log:uptime" \
  docs/notes/one-billion-rows/run.sh V2Parallel build/obrc/m100m.txt > /dev/null
```

```bash
head -3 build/obrc/gc-V2Parallel.log
```

```text
[0.007s] Using G1
[0.162s] GC(0) Pause Young (Normal) (G1 Evacuation Pause) 40M->17M(130M) 2.234ms
[0.222s] GC(1) Pause Young (Normal) (G1 Evacuation Pause) 92M->17M(130M) 0.927ms
```

- `:uptime`은 줄 앞 장식을 JVM 시작 후 시간만 남긴다(기본은 `[시간][info][gc]`).
- `40M->17M(130M)`: GC 전 사용량 → 후 사용량(힙 크기). 매번 17M로 돌아간다 = 살아남는 객체가 거의 없다.
- 마지막 숫자가 앱이 멈춘 시간.

몇 번, 합계 몇 ms인지:

```bash
grep -c Pause build/obrc/gc-V2Parallel.log
```

```text
47
```

```bash
awk '/Pause/{gsub("ms","",$NF); s+=$NF} END{print s " ms"}' \
  build/obrc/gc-V2Parallel.log
```

```text
41.926 ms
```

2.5초 중 2%가 안 된다. 여러 번 돌리면 46~48회, 39~57ms 사이에서 오간다. V3 · V5로 같은 걸 하면 `Using G1` 한 줄뿐이다 — GC 0회.

### GC 바꾸기

```bash
JAVA_OPTS="-XX:+UseSerialGC" \
  docs/notes/one-billion-rows/bench.sh V2Parallel build/obrc/m100m.txt 1
```

`-XX:+UseParallelGC`, (기본 G1), `-XX:+UseZGC`, `-XX:+UseZGC -XX:+ZGenerational`로 바꿔 가며 받은 real:

| GC         | real |
| ---------- | ---- |
| Serial     | 2.36 |
| Parallel   | 2.96 |
| G1 (기본)  | 2.38 |
| ZGC        | 4.13 |
| 세대형 ZGC | 4.14 |

### Epsilon — 회수하지 않는 GC

쓰레기를 많이 만드는 V2는 죽는다.

```bash
JAVA_OPTS="-XX:+UnlockExperimentalVMOptions -XX:+UseEpsilonGC -Xlog:gc::u" \
  docs/notes/one-billion-rows/run.sh V2Parallel build/obrc/m100m.txt
```

```text
[0.008s] Using Epsilon
[0.008s] Consider setting -Xms equal to -Xmx to avoid resizing hiccups
[0.008s] Consider enabling -XX:+AlwaysPreTouch to avoid memory commit hiccups
[0.284s] Heap: 2048M reserved, 128M (6.25%) committed, 104M (5.08%) used
...
[2.446s] Heap: 2048M reserved, 2048M (100.00%) committed, 1949M (95.18%) used
Terminating due to java.lang.OutOfMemoryError: Java heap space
```

힙 최대값(2GB = RAM 8GB의 1/4, JVM 기본값)을 2.4초 만에 다 썼다 — 초당 1GB 가까이 쓰레기를 만든다. 결과는 출력되지 않고 종료 코드 3으로 끝난다.
할당이 없는 V3 · V6는 멀쩡히 끝난다:

```bash
JAVA_OPTS="-XX:+UnlockExperimentalVMOptions -XX:+UseEpsilonGC" \
  docs/notes/one-billion-rows/bench.sh V3OwnHashTable build/obrc/m100m.txt 3
```

```text
V3OwnHashTable #1  real  1.52s  user   9.62s  sys  0.50s  rss    57MB  OK
V3OwnHashTable #2  real  1.46s  user   8.71s  sys  0.49s  rss    55MB  OK
V3OwnHashTable #3  real  1.45s  user   9.05s  sys  0.48s  rss    55MB  OK
```

기본 G1로 바로 이어 돌린 값은 1.43~1.59초 — 잡음 범위 안이다. GC가 안 돌면 GC 종류는 상관없다.

---

## ⑤ JIT — 컴파일 로그 · 인라이닝 · deopt · 컴파일러 고르기

로그가 길어지지 않게 1스레드 · 1천만 행으로 돌린다.

### 컴파일 로그

```bash
JAVA_OPTS="-XX:+PrintCompilation" \
  docs/notes/one-billion-rows/run.sh V6ReadSwar build/obrc/m10m.txt 1 \
  | grep -E 'fastLine|V6ReadSwar::work' | sed 's/com.example.demo.notes.obrc.//'
```

```text
85   43       3       V5Swar::fastLine (249 bytes)
88   50       4       V5Swar::fastLine (249 bytes)
93   53 % !   3       V6ReadSwar::work @ 120 (141 bytes)
94   54   !   3       V6ReadSwar::work (141 bytes)
97   55 % !   4       V6ReadSwar::work @ 120 (141 bytes)
99   43       3       V5Swar::fastLine (249 bytes)   made not entrant
108   53 % !   3       V6ReadSwar::work @ 120 (141 bytes)   made not entrant
153   55 % !   4       V6ReadSwar::work @ 120 (141 bytes)   made not entrant
167   56 % !   4       V6ReadSwar::work @ 120 (141 bytes)
177   57   !   4       V6ReadSwar::work (141 bytes)
191   54   !   3       V6ReadSwar::work (141 bytes)   made not entrant
```

| 열      | 뜻                                               |
| ------- | ------------------------------------------------ |
| 85      | JVM 시작 후 ms                                   |
| 43      | 컴파일 ID (같은 ID가 다시 나오면 그 버전의 소식) |
| `%`     | OSR — 루프 도중에 컴파일된 코드로 갈아탐         |
| `!`     | 예외 처리기가 있는 메서드                        |
| 3 / 4   | 계층: 3 = C1(프로파일링), 4 = C2                 |
| `@ 120` | OSR 진입 지점(바이트코드 위치)                   |

시각 · ID는 실행마다 조금 다르다. 순서(3 → 4 → C1 버전 made not entrant)는 같다.

### 인라이닝

```bash
JAVA_OPTS="-XX:+UnlockDiagnosticVMOptions -XX:+PrintInlining" \
  docs/notes/one-billion-rows/run.sh V6ReadSwar build/obrc/m10m.txt 1 \
  | grep -E '@ (132|232) ' \
  | sed -E 's/^ {30}//; s/com\.example\.demo\.notes\.obrc\.//'
```

```text
@ 232   V5Swar$Table::add (180 bytes)   callee is too large
@ 132   V5Swar::fastLine (249 bytes)   callee is too large
@ 132   V5Swar::fastLine (249 bytes)   callee is too large
@ 232   V5Swar$Table::add (180 bytes)   inline (hot)
@ 132   V5Swar::fastLine (249 bytes)   inline (hot)
  @ 232   V5Swar$Table::add (180 bytes)   inline (hot)
...
```

`sed`로 앞 공백과 패키지 이름을 지웠다. 들여쓰기가 한 단계 깊은 줄은 "인라인된 메서드 안에서 다시 인라인"이다.

앞쪽 "too large"는 C1(35바이트 한도), 뒤쪽 "inline (hot)"은 C2(자주 불리면 325바이트까지)다. 한도는 이렇게 확인한다:

```bash
~/.sdkman/candidates/java/21.0.10-amzn/bin/java -XX:+PrintFlagsFinal -version \
  | grep -E ' (C1MaxInlineSize|MaxInlineSize|FreqInlineSize) ' \
  | awk '{print $2, $3, $4}'
```

```text
C1MaxInlineSize = 35
FreqInlineSize = 325
MaxInlineSize = 35
```

### deopt의 이유 찾기

위 로그의 153ms `made not entrant`(C2가 만든 OSR 코드를 버림)가 왜 일어났는지:

```bash
JAVA_OPTS="-XX:+UnlockDiagnosticVMOptions -XX:+LogCompilation \
  -XX:LogFile=build/obrc/comp-v6.log" \
  docs/notes/one-billion-rows/run.sh V6ReadSwar build/obrc/m10m.txt 1 \
  > /dev/null
```

```bash
grep -A1 "uncommon_trap thread.*unstable_if" build/obrc/comp-v6.log \
  | grep -oE "(reason|action|compile_kind|bci|backedge_count)='[^']*'"
```

```text
reason='unstable_if'
action='reinterpret'
compile_kind='osr'
bci='125'
backedge_count='734362'
```

`bci='125'`가 무엇인지 바이트코드로:

```bash
~/.sdkman/candidates/java/21.0.10-amzn/bin/javap -c \
  -cp build/classes/java/main com.example.demo.notes.obrc.V6ReadSwar \
  | grep -A9 ' 120: lload' | cut -c1-64
```

```text
120: lload         10
122: lload         12
124: lcmp
125: ifge          140
128: lload         10
130: aload         8
132: invokestatic  #163                // Method com/exampl
135: lstore        10
137: goto          120
140: return
```

`125: ifge 140` = `while (p < end)`의 **탈출 분기**(132번은 `fastLine` 호출). 73만 번(`backedge_count`) 도는 동안 한 번도 탈출하지 않았으니 C2가 탈출 경로를 만들지 않았고, 첫 조각이 끝나는 순간 함정이 터졌다(concept 8-3절).

### 컴파일러 고르기

```bash
JAVA_OPTS="-XX:TieredStopAtLevel=1" \
  docs/notes/one-billion-rows/bench.sh V5Swar build/obrc/m100m.txt 2
```

`-XX:-TieredCompilation`(C2만), `JAVA=~/.sdkman/candidates/java/21.0.2-graal/bin/java`(Graal JIT)로 바꿔 가며 받은 real:

| 설정      | V3   | V5   |
| --------- | ---- | ---- |
| 기본      | 1.55 | 0.84 |
| C1만      | 1.56 | 1.30 |
| C2만      | 1.60 | 0.79 |
| Graal JIT | 1.99 | 0.87 |

인터프리터만:

```bash
JAVA_OPTS="-Xint" \
  docs/notes/one-billion-rows/bench.sh V5Swar build/obrc/m1m.txt 1
```

1M 행에서 V5 0.89초(기본 0.13초), V3 0.27초(기본 0.17초). 인터프리터에선 V5가 더 느리다 — Unsafe가 인트린식이 아니게 된다.

---

## ⑥ 10억 행 — mmap vs read()

13.3GB, 28초 걸린다. 디스크 여유 15GB 이상일 때만.

```bash
docs/notes/one-billion-rows/run.sh CreateMeasurements 1000000000 \
  build/obrc/m1b.txt
```

```text
완료: build/obrc/m1b.txt (13,280,539,013 bytes, 28.1초)
```

정답은 V3의 출력으로 만들었다(V0는 5분 넘게 걸린다 — 아래 표). V3와 V5의 출력이 같은 것을 확인한 뒤 썼고, 나중에 돌린 V0의 출력도 이 정답과 같았다.

```bash
docs/notes/one-billion-rows/run.sh V3OwnHashTable build/obrc/m1b.txt \
  > build/obrc/m1b.expected
```

### mmap(V5)은 page fault가 얼마나 나나

`/usr/bin/time -l`은 page fault 수도 보여 준다.

```bash
/usr/bin/time -l docs/notes/one-billion-rows/run.sh V5Swar \
  build/obrc/m1b.txt 2>&1 >/dev/null \
  | grep -E ' real |maximum resident|page faults'
```

```text
25.60 real        36.59 user        28.78 sys
   3211173888  maximum resident set size
      3246607  page faults
```

324만 번 ≈ 13.3GB ÷ 4KB. 같은 명령에서 `V5Swar`를 `V6ReadSwar`, `V3OwnHashTable`로 바꾸면(세 줄을 한 줄로 요약):

```text
V6:     8.62 real   39.40 user   8.85 sys   maxRSS 312MB   page faults   430
V3:    14.10 real   90.82 user   6.45 sys   maxRSS  63MB   page faults 2,732
```

`bench.sh`로 정리한 결과:

```bash
docs/notes/one-billion-rows/bench.sh V6ReadSwar build/obrc/m1b.txt 3
```

```text
V6ReadSwar     #1  real  8.29s  user  39.38s  sys  8.59s  rss   295MB  OK
V6ReadSwar     #2  real  8.14s  user  39.18s  sys  9.02s  rss   297MB  OK
V6ReadSwar     #3  real  8.24s  user  39.69s  sys  8.98s  rss   297MB  OK
```

| 버전 | real        | 비고                               |
| ---- | ----------- | ---------------------------------- |
| V0   | 316.14s     | 1회. 1억 행의 10.5배 — 그대로 선형 |
| V3   | 14.10–14.21 | read(), 느린 파서                  |
| V5   | 23.39–27.14 | mmap: sys 26~31초                  |
| V6   | 8.14–8.29   | read() + V5 파서                   |

### 디스크 자체의 속도

```bash
dd if=build/obrc/m1b.txt of=/dev/null bs=8m
```

마지막 줄:

```text
13280539013 bytes transferred in 4.270089 secs (3110131665 bytes/sec)
```

디스크만 읽으면 4.3초(3.1GB/s). V6는 8.2초 → 병목은 아직 CPU다.

---

## ⑦ GraalVM 네이티브 이미지

GraalVM 21.0.2가 SDKMAN에 깔려 있다고 가정한다(`native-image` 포함). 빌드에 1분, 메모리 0.8GB를 쓴다.

```bash
~/.sdkman/candidates/java/21.0.2-graal/bin/native-image -O3 -march=native \
  -cp build/classes/java/main -o build/obrc/v6-native \
  com.example.demo.notes.obrc.V6ReadSwar
```

마지막 부분:

```text
Produced artifacts:
 .../build/obrc/v6-native (executable)
Finished generating 'v6-native' in 57.1s.
```

`bench.sh`의 `native`는 `NATIVE` 경로의 실행 파일을 돌린다:

```bash
NATIVE=build/obrc/v6-native docs/notes/one-billion-rows/bench.sh native \
  build/obrc/m1m.txt 3
```

```text
native         #1  real  0.45s  user   0.10s  sys  0.15s  rss   262MB  OK
native         #2  real  0.08s  user   0.09s  sys  0.15s  rss   262MB  OK
native         #3  real  0.08s  user   0.10s  sys  0.15s  rss   262MB  OK
```

run1의 0.45초는 새 실행 파일을 처음 열 때 macOS가 검사하는 시간으로 보인다(이후 0.08초). 같은 파일을 JIT(V6)로 돌리면 0.17초.

```bash
NATIVE=build/obrc/v6-native docs/notes/one-billion-rows/bench.sh native \
  build/obrc/m100m.txt 3
```

```text
native         #1  real  0.90s  user   3.97s  sys  1.08s  rss   263MB  OK
native         #2  real  0.82s  user   4.22s  sys  0.90s  rss   263MB  OK
native         #3  real  0.76s  user   4.16s  sys  0.72s  rss   263MB  OK
```

| 데이터  | JIT (V6)  | 네이티브  |
| ------- | --------- | --------- |
| 1M 행   | 0.17      | 0.08      |
| 1억 행  | 0.83–0.95 | 0.76–0.82 |
| 10억 행 | 8.14–8.29 | 7.58–8.12 |

짧을수록 네이티브가 유리하고(JVM 시작 · 워밍업 없음), 길어지면 비슷해진다.

---

## 정리 · 뒷정리

| 단계 | 확인한 것                                                                          |
| ---- | ---------------------------------------------------------------------------------- |
| ①②   | V0 30초 → V5 0.87초 (35배), 출력은 전부 V0와 같다                                  |
| ③    | JFR: V1은 String · HashMap이 70%, V3는 할당 샘플 2,640 → 20                        |
| ④    | GC 멈춤 합계는 수십 ms뿐. Epsilon으로 V2가 초당 1GB 가까이 쓰레기를 만드는 걸 확인 |
| ⑤    | C1 → C2 교대, OSR, 인라이닝 한도, 루프 탈출 분기에서의 deopt                       |
| ⑥    | RAM보다 큰 파일: mmap 25초 vs read() 8초. 디스크는 4.3초 → CPU가 병목              |
| ⑦    | 네이티브 이미지: 짧은 실행에서 2배, 긴 실행에서 비슷                               |

데이터 · 로그 · 네이티브 실행 파일을 합치면 14GB 정도 된다. 다 봤으면 지운다(필요하면 [같은 방법](#데이터-생성-방식--지워도-똑같이-다시-만든다)으로 똑같이 다시 만든다):

```bash
rm -rf build/obrc
```

`./gradlew clean`도 `build/` 전체를 지우므로 같이 사라진다.
