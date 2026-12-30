# 재배치 · happens-before · 안전한 공개 — 런북

[concept.md](concept.md)의 실험을 돌리는 절차와, 2026-12-24에 이 맥에서 얻은 출력이다. 건수는 기계와 그날의 부하에 따라 달라진다. **0이냐 아니냐**, 그리고 **어느 설정에서 나오냐**를 본다.

## 준비

- JDK 21 toolchain(레포 기본), Gradle은 JAVA_HOME 17로 띄운다(레포 규칙).
- 다른 무거운 일을 끄고 돌린다. JCStress는 논리 CPU 8개를 모두 쓴다(출력의 `Hardware CPUs in use: 8`).
- 처음 한 번은 의존성을 받는다(인터넷 필요).

받는 것: `org.openjdk.jcstress:jcstress-core` 0.16

- **무엇**: OpenJDK가 만든 동시성 테스트 도구. 두 스레드를 수억 번 동시에 출발시키고 나온 결과 조합을 센다.
- **왜**: `@JCStressTest`를 보고 실행 코드를 만드는 애너테이션 처리기와 실행기가 이 jar 하나에 들어 있다.
- **어디에만**: 소스 세트 `jmm`. 레포 앱(`DemoApplication`)에는 들어가지 않는다.

## 파일

모두 `src/jmm/java/com/example/demo/notes/jmm/` 아래에 있다.

| 파일                  | 절    | 하는 일                                                    |
| --------------------- | ----- | ---------------------------------------------------------- |
| `StoreBuffer.java`    | 1 · 2 | 쓰고 상대를 읽기 — `Plain` · `AcquireRelease` · `Volatile` |
| `MessagePassing.java` | 3     | 채우고 깃발 — `Plain` · `VolatileReady`                    |
|                       | 3     | 확인 실험 — `ReaderLoadLoadFence` · `BothFences`           |
|                       | 3-1   | 해 볼 거리 — `FlagFirst` · `VolatileData`                  |
| `LostUpdate.java`     | 4     | `++` 한 번씩 — `Plain` · `Volatile` · `Atomic`             |
| `LazyInit.java`       | 4-1   | 없으면 만든다 — `Plain` · `PlainFlag` · `Synchronized`     |
| `Publication.java`    | 5     | 객체 공개 — `Plain` · `Final`                              |

## 명령

```bash
./gradlew -q jmmLab -Pargs='-v'
./gradlew -q jmmLab -Ptest=StoreBuffer -Pargs='-v'
./gradlew -q jmmLab -Ptest=MessagePassing.Plain -Pargs='-v'
./gradlew -q jmmLab -Ptest='MessagePassing.(Reader|Both)' -Pargs='-v'
./gradlew -q jmmLab -Ptest=MessagePassing.VolatileReady -Pargs='-v'
./gradlew -q jmmLab -Ptest=MessagePassing.FlagFirst -Pargs='-v'
./gradlew -q jmmLab -Ptest=MessagePassing.VolatileData -Pargs='-v'
./gradlew -q jmmLab -Ptest=LostUpdate -Pargs='-v'
./gradlew -q jmmLab -Ptest=LazyInit -Pargs='-v'
./gradlew -q jmmLab -Ptest=Publication -Pargs='-v'
```

| 옵션                  | 뜻                                                                                  |
| --------------------- | ----------------------------------------------------------------------------------- |
| (`-Ptest` 없음)       | 테스트 전부                                                                         |
| `-Ptest=정규식`       | 돌릴 테스트 이름(JCStress의 `-t`). `StoreBuffer`면 세 클래스가 다 돈다              |
| `-Pargs='-v'`         | 모든 테스트의 합계표와 설정별 결과를 찍는다                                         |
| `-Pargs='-m default'` | quick보다 오래 돈다. 기본은 quick([build.gradle](../../../build.gradle)의 `jmmLab`) |

**`-v`를 빼면** 관심 결과(`Interesting`)가 나온 테스트만 표가 찍힌다. 통과한 테스트는 표 없이 `Failed tests: No matches`(실패 없음 = 통과)와 `All remaining tests: N matching test results` 개수만 나온다. 이 노트의 1회차가 그렇게 돌았다.

Publication을 넣기 전, 테스트 10개 전부를 한 번에 돌리는 데 **1분 7초** 걸렸다(1회차, `-v` 없이).

끝나면 HTML 보고서가 `build/jmm/results/index.html`에 생긴다. 테스트마다 설정별 표가 들어 있어서 `-v` 출력보다 보기 편하다. 같은 폴더(`build/jmm/`)에 결과 원본 `jcstress-results-*.bin.gz`도 남는다.

### 돌린 회차

| 이름              | 돌린 테스트                                                                    |
| ----------------- | ------------------------------------------------------------------------------ |
| 1회차             | 전부(Publication · 확인 실험 빼고 10개), `-v` 없이                             |
| 2회차             | 같은 10개, `-v`                                                                |
| MP 3회차          | `MessagePassing.Plain`만                                                       |
| 확인 A · B        | `MessagePassing.Plain` · `ReaderLoadLoadFence`, `LazyInit.Plain` · `PlainFlag` |
| 확인 C · D        | `ReaderLoadLoadFence` · `BothFences`                                           |
| 변형 1 · 2        | `FlagFirst` · `VolatileData`                                                   |
| Publication 1 · 2 | `Publication` 둘                                                               |

1회차 말고는 모두 `-v`로 돌렸다. `MessagePassing.Plain`은 1 · 2회차 · MP 3회차 · 확인 A · B로 모두 다섯 번(concept 3절의 "다섯 번"), `ReaderLoadLoadFence`는 확인 A ~ D로 네 번이다.

### 출력 머리 — 무서워 보이는 줄

맨 앞에 `[N/A]` 줄과 자바 예외가 몇 개 찍힌다(`taskset` 없음, `UseBiasedLocking` 옵션 없음, `@Contended` 검사 중 `NullPointerException`). JCStress가 바로 위에 `all failures are non-fatal`이라고 적어 둔 대로, 환경을 살피는 단계의 실패라 결과와 상관없다. 이 맥에서는 스레드를 코어에 묶는 기능도 못 쓴다(출력의 `"NONE" affinity mode`).

그 아래 설정 덩어리에서 모드를 확인한다(2회차).

```text
  Test configuration:
    Test preset mode: "quick"
    Hardware CPUs in use: 8
    Spinning style: Thread.onSpinWait()
    Test selection: ".*"
    Forks per test: 1 normal, 1 stress
    Iterations per fork: 5
    Time per iteration: 200 ms
```

### 컴파일 설정 14가지

JCStress는 actor 메서드마다 인터프리터 · C1 · C2 중 하나를 정해 돌린다(`Compilation: split`). 설정 하나마다 JVM을 하나씩 띄우고(포크 1개), 그 안에서 200ms씩 5번 반복한다. `Forks per test: 1 normal, 1 stress`는 "설정마다 포크 하나"라는 뜻이다. 테스트 하나에 JVM이 14개 뜬다.

- 보통 설정: actor 둘 × 셋 = **9가지**
- stress 설정: C2가 낀 조합 **5가지**. C2가 명령을 배치하는 순서를 일부러 무작위로 흔드는 옵션(`-XX:+StressLCM -XX:+StressGCM -XX:+StressIGVN -XX:+StressCCP`)을 켠다. 출력의 `JVM args:` 줄에 보인다.

stress 설정은 무작위 배치를 고르는 시드를 포크마다 하나 받는다(`JVM args:` 줄의 `-XX:StressSeed=…`). 포크가 하나니 시드도 하나다. 그래서 stress 칸의 건수는 그 시드 하나의 일화로 읽는다. 회차마다 크게 흔들리는 이유다.

단서 하나. "인터프리터" 설정은 **actor 메서드**를 해석한다는 뜻이다. actor 안에서 부르는 다른 메서드(`VarHandle` · `Unsafe` 안쪽 등)는 따로 컴파일됐을 수 있다(추정, 확인하지 않음). ②의 `AcquireRelease` 인터프리터끼리 칸이 0이 아닌 것도 이것으로 본다.

`-v`로 돌리면 설정 하나가 이렇게 찍힌다. `StoreBuffer.Plain`의 인터프리터끼리 설정이다(2회차).

```text
.......... [OK] com.example.demo.notes.jmm.StoreBuffer.Plain

  Scheduling class:
    a: package group free, core group free
    b: package group free, core group free

  CPU allocation: unspecified

  Compilation: split
    a: Interpreter
    b: Interpreter

  Fork: #1

  RESULT    SAMPLES     FREQ       EXPECT  DESCRIPTION
    0, 0    246,323    1.44%  Interesting  둘 다 상대의 쓰기를 못 봤다
    0, 1  9,728,984   56.87%   Acceptable  순서대로 돈 결과
    1, 0  7,124,559   41.65%   Acceptable  순서대로 돈 결과
    1, 1      6,297    0.04%   Acceptable  순서대로 돈 결과
```

(`JVM args:` 줄은 80열을 넘어서 뺐다.) `Compilation:` 아래 줄이 actor 이름(`a`, `b`, `writer`, `reader`)과 그 actor가 돈 방식이다. 설정별 표는 이 덩어리들을 모아 만든다. 아래 표의 설정 이름은 `첫째 actor/둘째 actor`이고, `(stress)`가 붙으면 stress 설정이다.

맨 끝의 `RUN RESULTS:`가 요약이다. `Interesting tests`(관심 결과가 나온 테스트), `Failed tests`(`Forbidden`이 나온 테스트), `All remaining tests`(나머지) 순서다.

## ① 1절 — 결과표 (`StoreBuffer.Plain`)

1회차.

```text
.......... [OK] com.example.demo.notes.jmm.StoreBuffer.Plain

  Results across all configurations:

  RESULT      SAMPLES     FREQ       EXPECT  DESCRIPTION
    0, 0    5,778,165    1.00%  Interesting  둘 다 상대의 쓰기를 못 봤다
    0, 1  285,880,137   49.61%   Acceptable  순서대로 돈 결과
    1, 0  284,544,913   49.38%   Acceptable  순서대로 돈 결과
    1, 1       22,209   <0.01%   Acceptable  순서대로 돈 결과
```

2회차.

```text
.......... [OK] com.example.demo.notes.jmm.StoreBuffer.Plain

  Results across all configurations:

  RESULT      SAMPLES     FREQ       EXPECT  DESCRIPTION
    0, 0    5,290,468    0.96%  Interesting  둘 다 상대의 쓰기를 못 봤다
    0, 1  279,628,934   50.71%   Acceptable  순서대로 돈 결과
    1, 0  266,437,360   48.32%   Acceptable  순서대로 돈 결과
    1, 1       36,368   <0.01%   Acceptable  순서대로 돈 결과
```

## ② 2절 — 설정별 `(0, 0)`과 release · acquire · volatile

`StoreBuffer.Plain`의 `(0, 0)` 건수. 설정은 `a/b` 순서다. 14가지 모두 0이 아니다.

| 설정 (a/b)             | 1회차     | 2회차     |
| ---------------------- | --------- | --------- |
| 인터프리터/인터프리터  | 229,443   | 246,323   |
| C1/인터프리터          | 74,517    | 101,986   |
| C2/인터프리터          | 72,325    | 85,770    |
| C2/인터프리터 (stress) | 50,575    | 103,222   |
| 인터프리터/C1          | 94,811    | 82,941    |
| C1/C1                  | 242,860   | 257,752   |
| C2/C1                  | 615,285   | 503,858   |
| C2/C1 (stress)         | 407,869   | 486,513   |
| 인터프리터/C2          | 80,480    | 77,832    |
| 인터프리터/C2 (stress) | 44,815    | 49,681    |
| C1/C2                  | 620,888   | 508,874   |
| C1/C2 (stress)         | 1,239,073 | 320,578   |
| C2/C2                  | 1,185,858 | 1,554,741 |
| C2/C2 (stress)         | 819,366   | 910,397   |

설정마다 한 판이 걸리는 시간이 달라 전체 판 수가 다르다. 건수끼리 바로 비교하지 않는다. 인터프리터끼리 설정의 비율은 1.32% · 1.44%다.

`StoreBuffer.AcquireRelease` 1회차.

```text
.......... [OK] com.example.demo.notes.jmm.StoreBuffer.AcquireRelease

  Results across all configurations:

  RESULT      SAMPLES     FREQ       EXPECT  DESCRIPTION
    0, 0    1,837,517    0.56%  Interesting  release · acquire로는 막지 못한다
    0, 1  163,986,007   50.03%   Acceptable  순서대로 돈 결과
    1, 0  160,790,591   49.06%   Acceptable  순서대로 돈 결과
    1, 1    1,150,787    0.35%   Acceptable  순서대로 돈 결과
```

2회차.

```text
.......... [OK] com.example.demo.notes.jmm.StoreBuffer.AcquireRelease

  Results across all configurations:

  RESULT      SAMPLES     FREQ       EXPECT  DESCRIPTION
    0, 0    1,929,046    0.59%  Interesting  release · acquire로는 막지 못한다
    0, 1  159,600,842   48.69%   Acceptable  순서대로 돈 결과
    1, 0  165,488,943   50.49%   Acceptable  순서대로 돈 결과
    1, 1      758,392    0.23%   Acceptable  순서대로 돈 결과
```

설정별 `(0, 0)` 비율을 `Plain`과 견준다(2회차, 보통 설정만).

| 설정                  | `Plain`       | `AcquireRelease`    |
| --------------------- | ------------- | ------------------- |
| C2/C2                 | 2.25%         | 1.59%               |
| C1/C2 · C2/C1         | 0.95% · 0.87% | 0.13% · 0.08%       |
| C1/C1                 | 0.43%         | 0 (19,986,451판 중) |
| 인터프리터/인터프리터 | 1.44%         | 0.03% (4,105건)     |

C2끼리는 `Plain`에 가깝고, C2가 없는 칸은 거의 0이다. JDK 21.0.10의 `jdk/internal/misc/Unsafe.java`(JDK `src.zip`)를 보면 `putIntRelease`는 `putIntVolatile`을, `getIntAcquire`는 `getIntVolatile`을 부른다. C2가 아닌 경로에서는 release · acquire가 실제로는 `volatile`로 돈 것으로 본다. 그래서 `AcquireRelease`의 인터프리터 칸 숫자는 "CPU가 바꿨다"의 증거로 쓰지 않는다. CPU의 증거는 `Plain`의 인터프리터 칸이다. 1회차의 인터프리터끼리 칸은 41건이었다(위 "컴파일 설정 14가지"의 단서).

`StoreBuffer.Volatile` 2회차. 1회차는 `-v` 없이 돌려 숫자가 안 찍혔고, `Failed tests: No matches`로 통과했다.

```text
.......... [OK] com.example.demo.notes.jmm.StoreBuffer.Volatile

  Results across all configurations:

  RESULT      SAMPLES     FREQ      EXPECT  DESCRIPTION
    0, 0            0    0.00%   Forbidden  volatile이면 나오면 안 된다
    0, 1  133,582,120   46.79%  Acceptable  순서대로 돈 결과
    1, 0  148,625,489   52.06%  Acceptable  순서대로 돈 결과
    1, 1    3,298,519    1.16%  Acceptable  순서대로 돈 결과
```

인터프리터끼리 설정도 14,384,097판 중 `(0, 0)`이 0이고, `(1, 1)`은 1.29%다. C2끼리 설정의 `(1, 1)`은 1.85%다.

## ③ 3절 — 채우고 깃발 (`MessagePassing.Plain`)

1회차(`-v` 없이).

```text
.......... [OK] com.example.demo.notes.jmm.MessagePassing.Plain

  Results across all configurations:

  RESULT      SAMPLES     FREQ       EXPECT  DESCRIPTION
    0, 0  274,162,877   45.85%   Acceptable  순서대로 본 결과
   0, 42      254,722    0.04%   Acceptable  순서대로 본 결과
    1, 0       69,817    0.01%  Interesting  ready는 봤는데 data는 못 봤다
   1, 42  323,505,315   54.10%   Acceptable  순서대로 본 결과
```

2회차.

```text
.......... [OK] com.example.demo.notes.jmm.MessagePassing.Plain

  Results across all configurations:

  RESULT      SAMPLES     FREQ       EXPECT  DESCRIPTION
    0, 0  259,952,053   44.97%   Acceptable  순서대로 본 결과
   0, 42      289,525    0.05%   Acceptable  순서대로 본 결과
    1, 0       56,604   <0.01%  Interesting  ready는 봤는데 data는 못 봤다
   1, 42  317,750,599   54.97%   Acceptable  순서대로 본 결과
```

MP 3회차.

```text
.......... [OK] com.example.demo.notes.jmm.MessagePassing.Plain

  Results across all configurations:

  RESULT      SAMPLES     FREQ       EXPECT  DESCRIPTION
    0, 0  283,749,546   45.81%   Acceptable  순서대로 본 결과
   0, 42      358,424    0.06%   Acceptable  순서대로 본 결과
    1, 0       64,236    0.01%  Interesting  ready는 봤는데 data는 못 봤다
   1, 42  335,254,790   54.12%   Acceptable  순서대로 본 결과
```

확인 A · B의 `Plain`.

```text
  RESULT      SAMPLES     FREQ       EXPECT  DESCRIPTION
    0, 0  268,463,760   47.01%   Acceptable  순서대로 본 결과
   0, 42      297,901    0.05%   Acceptable  순서대로 본 결과
    1, 0       34,336   <0.01%  Interesting  ready는 봤는데 data는 못 봤다
   1, 42  302,258,793   52.93%   Acceptable  순서대로 본 결과
```

```text
  RESULT      SAMPLES     FREQ       EXPECT  DESCRIPTION
    0, 0  273,670,969   44.42%   Acceptable  순서대로 본 결과
   0, 42      335,955    0.05%   Acceptable  순서대로 본 결과
    1, 0       61,529   <0.01%  Interesting  ready는 봤는데 data는 못 봤다
   1, 42  341,998,548   55.51%   Acceptable  순서대로 본 결과
```

설정별 `(1, 0)` 건수. `-Pargs='-v'`로 돌리면 설정마다 `Compilation:` 아래에 `writer`와 `reader`가 무엇으로 돌았는지 나온다. 설정은 `writer/reader` 순서이고, reader 기준으로 묶었다.

| 설정 (writer/reader)   | 1회차  | 2회차  | MP 3회차 |
| ---------------------- | ------ | ------ | -------- |
| 인터프리터/인터프리터  | (0)    | 0      | 0        |
| C1/인터프리터          | (0)    | 0      | 0        |
| C2/인터프리터          | (0)    | 0      | 0        |
| C2/인터프리터 (stress) | (0)    | 0      | 0        |
| 인터프리터/C1          | (0)    | 0      | 0        |
| C1/C1                  | (0)    | 0      | 0        |
| C2/C1                  | (0)    | 0      | 0        |
| C2/C1 (stress)         | (0)    | 0      | 0        |
| 인터프리터/C2          | 1,514  | 991    | 1,238    |
| 인터프리터/C2 (stress) | 346    | 0      | 0        |
| C1/C2                  | 17,300 | 29,017 | 35,914   |
| C1/C2 (stress)         | 10,820 | 8,410  | 8        |
| C2/C2                  | 10,566 | 18,182 | 27,076   |
| C2/C2 (stress)         | 29,271 | 4      | 0        |

`(0)`: 1회차는 `-v` 없이 돌려 `(1, 0)`이 나온 설정만 찍혔다. 찍히지 않은 설정은 0건이다.

확인 A · B에서 reader가 C2인 칸. reader가 인터프리터 · C1인 8칸은 두 번 모두 0이다.

| 설정 (writer/reader)   | 확인 A | 확인 B |
| ---------------------- | ------ | ------ |
| 인터프리터/C2          | 574    | 911    |
| 인터프리터/C2 (stress) | 487    | 1,949  |
| C1/C2                  | 25,312 | 32,470 |
| C1/C2 (stress)         | 0      | 4,990  |
| C2/C2                  | 7,926  | 21,208 |
| C2/C2 (stress)         | 37     | 1      |

다섯 번 모두, 0이 아닌 칸은 reader가 C2다. reader가 C2인 6칸 중 나온 칸은 회차마다 4 ~ 6칸이고, 0인 칸은 모두 stress 칸이다. "reader가 C2일 때만 나온다"까지가 이 표가 말하는 것이다.

reader가 C1인 설정 하나(2회차, writer C2)와 C2인 설정 하나(2회차, writer C1)의 끝부분.

```text
  Compilation: split
    writer: C2
    reader: C1

  RESULT     SAMPLES     FREQ       EXPECT  DESCRIPTION
    0, 0  22,724,136   38.43%   Acceptable  순서대로 본 결과
   0, 42      16,521    0.03%   Acceptable  순서대로 본 결과
    1, 0           0    0.00%  Interesting  ready는 봤는데 data는 못 봤다
   1, 42  36,393,314   61.54%   Acceptable  순서대로 본 결과
```

```text
  Compilation: split
    writer: C1
    reader: C2

  RESULT     SAMPLES     FREQ       EXPECT  DESCRIPTION
    0, 0  36,898,272   49.72%   Acceptable  순서대로 본 결과
   0, 42      43,291    0.06%   Acceptable  순서대로 본 결과
    1, 0      29,017    0.04%  Interesting  ready는 봤는데 data는 못 봤다
   1, 42  37,236,671   50.18%   Acceptable  순서대로 본 결과
```

(두 덩어리 모두 사이의 `JVM args` · `Fork` 줄은 뺐다)

## ④ 3절 — 확인 실험 (`ReaderLoadLoadFence` · `BothFences`)

`ReaderLoadLoadFence`는 reader의 두 읽기 사이에 `VarHandle.loadLoadFence()`, `BothFences`는 거기에 writer의 두 쓰기 사이 `VarHandle.storeStoreFence()`까지 넣었다. `loadLoadFence`는 x86에서 기계어를 내지 않고 컴파일러만 묶는다(노트를 만들며 따로 확인). `storeStoreFence`도 x86은 쓰기끼리 순서를 원래 지키므로, 컴파일러를 묶는 것이 주된 효과로 본다.

```bash
./gradlew -q jmmLab -Ptest='MessagePassing.(Reader|Both)' -Pargs='-v'
```

`ReaderLoadLoadFence` 확인 A.

```text
.......... [OK] com.example.demo.notes.jmm.MessagePassing.ReaderLoadLoadFence

  Results across all configurations:

  RESULT      SAMPLES     FREQ       EXPECT  DESCRIPTION
    0, 0  258,018,243   45.25%   Acceptable  순서대로 본 결과
   0, 42      412,059    0.07%   Acceptable  순서대로 본 결과
    1, 0           11   <0.01%  Interesting  ready는 봤는데 data는 못 봤다
   1, 42  311,791,012   54.68%   Acceptable  순서대로 본 결과
```

확인 B · C · D의 `(1, 0)` 줄.

```text
    1, 0           13   <0.01%  Interesting  ready는 봤는데 data는 못 봤다
    1, 0            2   <0.01%  Interesting  ready는 봤는데 data는 못 봤다
    1, 0            0    0.00%  Interesting  ready는 봤는데 data는 못 봤다
```

0이 아닌 칸은 이것뿐이다. 나머지 칸은 네 번 모두 0이다. reader가 C2인 6칸도 모두 0이다.

| 설정 (writer/reader) | A   | B   | C   | D   |
| -------------------- | --- | --- | --- | --- |
| C2/C1 (stress)       | 11  | 13  | 0   | 0   |
| C2/C2 (stress)       | 0   | 0   | 2   | 0   |

남은 건 writer가 C2인 stress 칸이다. 쓰는 쪽에서도 C2가 무작위 배치 중에 드물게 두 쓰기를 바꾼 것으로 본다.

`BothFences` 확인 C · D.

```text
.......... [OK] com.example.demo.notes.jmm.MessagePassing.BothFences

  Results across all configurations:

  RESULT      SAMPLES     FREQ       EXPECT  DESCRIPTION
    0, 0  261,039,095   45.61%   Acceptable  순서대로 본 결과
   0, 42      540,151    0.09%   Acceptable  순서대로 본 결과
    1, 0            0    0.00%  Interesting  ready는 봤는데 data는 못 봤다
   1, 42  310,695,949   54.29%   Acceptable  순서대로 본 결과
```

```text
  RESULT      SAMPLES     FREQ       EXPECT  DESCRIPTION
    0, 0  264,046,115   45.73%   Acceptable  순서대로 본 결과
   0, 42      508,904    0.09%   Acceptable  순서대로 본 결과
    1, 0            0    0.00%  Interesting  ready는 봤는데 data는 못 봤다
   1, 42  312,875,760   54.18%   Acceptable  순서대로 본 결과
```

## ⑤ 3-1 — 깃발을 volatile로, 그리고 해 볼 거리 둘

`VolatileReady` 2회차. 1회차는 통과(`Failed tests: No matches`).

```text
.......... [OK] com.example.demo.notes.jmm.MessagePassing.VolatileReady

  Results across all configurations:

  RESULT      SAMPLES     FREQ      EXPECT  DESCRIPTION
    0, 0  290,730,922   76.10%  Acceptable  순서대로 본 결과
   0, 42      415,085    0.11%  Acceptable  순서대로 본 결과
    1, 0            0    0.00%   Forbidden  ready가 volatile이면 나오면 안 된다
   1, 42   90,900,129   23.79%  Acceptable  순서대로 본 결과
```

(a) `FlagFirst`(`ready = 1; data = 42;`, `ready`는 `volatile`) 변형 1 · 2.

```text
.......... [OK] com.example.demo.notes.jmm.MessagePassing.FlagFirst

  Results across all configurations:

  RESULT      SAMPLES     FREQ       EXPECT  DESCRIPTION
    0, 0  339,537,283   80.32%   Acceptable  순서대로 본 결과
   0, 42       80,390    0.02%   Acceptable  순서대로 본 결과
    1, 0    1,861,862    0.44%  Interesting  깃발이 먼저라 data가 아직 없다
   1, 42   81,261,355   19.22%   Acceptable  순서대로 본 결과
```

```text
  RESULT      SAMPLES     FREQ       EXPECT  DESCRIPTION
    0, 0  323,111,470   78.54%   Acceptable  순서대로 본 결과
   0, 42       79,049    0.02%   Acceptable  순서대로 본 결과
    1, 0    1,802,813    0.44%  Interesting  깃발이 먼저라 data가 아직 없다
   1, 42   86,389,739   21.00%   Acceptable  순서대로 본 결과
```

두 번 모두 14가지 설정 전부에서 `(1, 0)`이 나왔다. 인터프리터끼리 칸은 52,279건(0.31%) · 53,743건(0.33%)이다.

(b) `VolatileData`(`volatile int data; int ready;`) 변형 1 · 2.

```text
.......... [OK] com.example.demo.notes.jmm.MessagePassing.VolatileData

  Results across all configurations:

  RESULT      SAMPLES     FREQ       EXPECT  DESCRIPTION
    0, 0  326,585,176   78.62%   Acceptable  순서대로 본 결과
   0, 42    2,141,190    0.52%   Acceptable  순서대로 본 결과
    1, 0        6,821   <0.01%  Interesting  data가 volatile이어도 …
   1, 42   86,677,361   20.87%   Acceptable  순서대로 본 결과
```

```text
  RESULT      SAMPLES     FREQ       EXPECT  DESCRIPTION
    0, 0  337,315,294   79.58%   Acceptable  순서대로 본 결과
   0, 42    2,187,331    0.52%   Acceptable  순서대로 본 결과
    1, 0        6,674   <0.01%  Interesting  data가 volatile이어도 …
   1, 42   84,359,880   19.90%   Acceptable  순서대로 본 결과
```

(`(1, 0)` 줄의 설명 열은 80열에 맞춰 끝을 줄였다. 원래는 "data가 volatile이어도 깃발이 일반이면")

`(1, 0)`이 나온 칸은 두 번 모두 reader가 C2인 6칸이다. 나머지 8칸은 0이다.

| 설정 (writer/reader)   | 변형 1 | 변형 2 |
| ---------------------- | ------ | ------ |
| 인터프리터/C2          | 571    | 75     |
| 인터프리터/C2 (stress) | 349    | 54     |
| C1/C2                  | 2,130  | 2,545  |
| C1/C2 (stress)         | 520    | 551    |
| C2/C2                  | 1,937  | 1,740  |
| C2/C2 (stress)         | 1,314  | 1,709  |

## ⑥ 4절 — `++` 한 번씩 (`LostUpdate`)

1회차.

```text
.......... [OK] com.example.demo.notes.jmm.LostUpdate.Plain

  Results across all configurations:

  RESULT      SAMPLES     FREQ       EXPECT  DESCRIPTION
       1    9,703,569    1.44%  Interesting  하나를 잃었다
       2  665,486,482   98.56%   Acceptable  둘 다 반영

.......... [OK] com.example.demo.notes.jmm.LostUpdate.Volatile

  Results across all configurations:

  RESULT      SAMPLES     FREQ       EXPECT  DESCRIPTION
       1    3,863,092    1.20%  Interesting  volatile이어도 잃는다
       2  317,579,832   98.80%   Acceptable  둘 다 반영
```

2회차.

```text
.......... [OK] com.example.demo.notes.jmm.LostUpdate.Plain

  Results across all configurations:

  RESULT      SAMPLES     FREQ       EXPECT  DESCRIPTION
       1    7,819,620    1.14%  Interesting  하나를 잃었다
       2  678,297,197   98.86%   Acceptable  둘 다 반영

.......... [OK] com.example.demo.notes.jmm.LostUpdate.Volatile

  Results across all configurations:

  RESULT      SAMPLES     FREQ       EXPECT  DESCRIPTION
       1    3,922,014    1.21%  Interesting  volatile이어도 잃는다
       2  319,158,271   98.79%   Acceptable  둘 다 반영

.......... [OK] com.example.demo.notes.jmm.LostUpdate.Atomic

  Results across all configurations:

  RESULT      SAMPLES     FREQ      EXPECT  DESCRIPTION
       1            0    0.00%   Forbidden  원자적이면 나오면 안 된다
       2  266,720,890  100.00%  Acceptable  둘 다 반영
```

`Atomic`은 1회차에도 통과했다. `Plain` · `Volatile`의 `1`은 두 회차 모두 14가지 설정 전부에서 나왔다. 인터프리터끼리도 나온다. JIT와 상관없이 세 단계 사이에 끼어들 틈이 있다는 뜻이다.

## ⑦ 4-1 — 없으면 만든다 (`LazyInit`)

`Plain`(공유 `AtomicInteger` 카운터로 셈) 1회차.

```text
.......... [OK] com.example.demo.notes.jmm.LazyInit.Plain

  Results across all configurations:

  RESULT      SAMPLES     FREQ       EXPECT  DESCRIPTION
    1, 1  159,017,744   83.40%   Acceptable  한 번 만들고 같이 썼다
    2, 0   30,854,456   16.18%  Interesting  두 번 만들고 서로 다른 걸 받았다
    2, 1      793,535    0.42%  Interesting  두 번 만들었다
```

2회차.

```text
.......... [OK] com.example.demo.notes.jmm.LazyInit.Plain

  Results across all configurations:

  RESULT      SAMPLES     FREQ       EXPECT  DESCRIPTION
    1, 1  159,371,997   82.85%   Acceptable  한 번 만들고 같이 썼다
    2, 0   32,191,469   16.74%  Interesting  두 번 만들고 서로 다른 걸 받았다
    2, 1      791,367    0.41%  Interesting  두 번 만들었다

.......... [OK] com.example.demo.notes.jmm.LazyInit.Synchronized

  Results across all configurations:

  RESULT      SAMPLES     FREQ      EXPECT  DESCRIPTION
    1, 1  143,726,117  100.00%  Acceptable  한 번 만들고 같이 썼다
    2, 0            0    0.00%   Forbidden  synchronized면 나오면 안 된다
    2, 1            0    0.00%   Forbidden  synchronized면 나오면 안 된다
```

`Synchronized`는 1회차에도 통과했다.

확인 A · B. `PlainFlag`는 카운터 없이, 만든 스레드가 자기 필드(`madeA` · `madeB`)에 1을 적는다.

```text
.......... [OK] com.example.demo.notes.jmm.LazyInit.PlainFlag

  Results across all configurations:

  RESULT      SAMPLES     FREQ       EXPECT  DESCRIPTION
    1, 1  313,244,465   91.58%   Acceptable  한 번 만들고 같이 썼다
    2, 0   28,449,251    8.32%  Interesting  두 번 만들었다
    2, 1      352,652    0.10%  Interesting  두 번 만들었다

.......... [OK] com.example.demo.notes.jmm.LazyInit.Plain

  Results across all configurations:

  RESULT      SAMPLES     FREQ       EXPECT  DESCRIPTION
    1, 1  168,639,960   83.66%   Acceptable  한 번 만들고 같이 썼다
    2, 0   31,936,460   15.84%  Interesting  두 번 만들고 서로 다른 걸 받았다
    2, 1      994,661    0.49%  Interesting  두 번 만들었다
```

(확인 A. 출력 순서를 바꿔 실었다)

확인 B.

```text
  PlainFlag
    1, 1  303,453,315   91.70%   Acceptable  한 번 만들고 같이 썼다
    2, 0   27,126,709    8.20%  Interesting  두 번 만들었다
    2, 1      344,287    0.10%  Interesting  두 번 만들었다
  Plain
    1, 1  170,172,196   84.70%   Acceptable  한 번 만들고 같이 썼다
    2, 0   29,985,814   14.92%  Interesting  두 번 만들고 서로 다른 걸 받았다
    2, 1      757,774    0.38%  Interesting  두 번 만들었다
```

(두 테스트의 표를 줄여 붙였다)

"두 번 만들었다"(`2, 0` + `2, 1`)를 모으면 이렇다.

| 테스트      | 회차별                            |
| ----------- | --------------------------------- |
| `Plain`     | 16.60% · 17.15% · 16.33% · 15.30% |
| `PlainFlag` | 8.42% · 8.30%                     |

설정별 편차가 크다. 몇 칸만 골랐다.

| 설정                  | `Plain` (2회차) | `PlainFlag` (확인 A) |
| --------------------- | --------------- | -------------------- |
| C1/C1                 | 33.25%          | 23.20%               |
| C2/C2                 | 32.68%          | 19.11%               |
| 인터프리터/인터프리터 | 8.22%           | 1.69%                |
| C2/인터프리터         | 0.02%           | 0.49%                |

한쪽이 인터프리터면 두 actor의 속도 차가 커서 겹치는 판이 드문 것으로 본다(확인하지 않음).

`(2, 1)`은 두 번 만들었는데 결국 같은 객체를 받은 경우다. `get()`의 마지막 `return cache`가 필드를 다시 읽으니, 먼저 만든 쪽이 나중에 덮어쓴 객체를 돌려받은 것으로 보인다. 다만 `Plain`의 인터프리터끼리 칸에서는 두 회차 모두 0건이었다. 이 설명이 모든 칸에 맞는지는 확인하지 않았다.

## ⑧ 5절 — 객체 공개 (`Publication`)

Publication 1.

```text
.......... [OK] com.example.demo.notes.jmm.Publication.Final

  Results across all configurations:

  RESULT      SAMPLES     FREQ      EXPECT  DESCRIPTION
      -1  277,570,743   58.06%  Acceptable  안 걸렸거나 다 보였다
       0            0    0.00%   Forbidden  final 필드는 비어 보이면 안 된다
      42  200,507,837   41.94%  Acceptable  안 걸렸거나 다 보였다

.......... [OK] com.example.demo.notes.jmm.Publication.Plain

  Results across all configurations:

  RESULT      SAMPLES     FREQ       EXPECT  DESCRIPTION
      -1  268,748,871   57.95%   Acceptable  안 걸렸거나 다 보였다
       0            0    0.00%  Interesting  객체는 보이는데 값이 비었다
      42  195,039,021   42.05%   Acceptable  안 걸렸거나 다 보였다
```

Publication 2.

```text
.......... [OK] com.example.demo.notes.jmm.Publication.Final

  Results across all configurations:

  RESULT      SAMPLES     FREQ      EXPECT  DESCRIPTION
      -1  274,331,696   58.66%  Acceptable  안 걸렸거나 다 보였다
       0            0    0.00%   Forbidden  final 필드는 비어 보이면 안 된다
      42  193,357,529   41.34%  Acceptable  안 걸렸거나 다 보였다

.......... [OK] com.example.demo.notes.jmm.Publication.Plain

  Results across all configurations:

  RESULT      SAMPLES     FREQ       EXPECT  DESCRIPTION
      -1  271,724,475   57.12%   Acceptable  안 걸렸거나 다 보였다
       0            0    0.00%  Interesting  객체는 보이는데 값이 비었다
      42  203,977,316   42.88%   Acceptable  안 걸렸거나 다 보였다
```

`Plain`의 `0`은 `Interesting`으로 표시했지만 한 번도 안 나와서, `RUN RESULTS`에서 `Interesting tests: No matches`로 나온다. `-v`가 없으면 두 테스트 모두 표가 안 찍힌다. 이 맥에서는 테스트가 아무것도 알려 주지 않는다는 것이 이 실험의 결과다(concept 5절, 음성 대조군).

## ⑨ 모아 보기

관심 결과(`Interesting` 또는 `Forbidden`)의 비율이나 건수다. `통과`는 `-v` 없이 돌려 숫자 없이 `Forbidden`이 안 나왔다는 뜻이다.

| 테스트                         | 결과       | 회차별                                       |
| ------------------------------ | ---------- | -------------------------------------------- |
| `StoreBuffer.Plain`            | `0, 0`     | 1.00% · 0.96%                                |
| `StoreBuffer.AcquireRelease`   | `0, 0`     | 0.56% · 0.59%                                |
| `StoreBuffer.Volatile`         | `0, 0`     | 통과 · 0                                     |
| `MessagePassing.Plain`         | `1, 0`     | 69,817 · 56,604 · 64,236 · 34,336 · 61,529건 |
| `ReaderLoadLoadFence`          | `1, 0`     | 11 · 13 · 2 · 0건                            |
| `BothFences`                   | `1, 0`     | 0 · 0                                        |
| `MessagePassing.VolatileReady` | `1, 0`     | 통과 · 0                                     |
| `FlagFirst`                    | `1, 0`     | 0.44% · 0.44%                                |
| `VolatileData`                 | `1, 0`     | 6,821 · 6,674건                              |
| `LostUpdate.Plain`             | `1`        | 1.44% · 1.14%                                |
| `LostUpdate.Volatile`          | `1`        | 1.20% · 1.21%                                |
| `LostUpdate.Atomic`            | `1`        | 통과 · 0                                     |
| `LazyInit.Plain`               | 두 번 만듦 | 16.60% · 17.15% · 16.33% · 15.30%            |
| `LazyInit.PlainFlag`           | 두 번 만듦 | 8.42% · 8.30%                                |
| `LazyInit.Synchronized`        | 두 번 만듦 | 통과 · 0                                     |
| `Publication.Plain`            | `0`        | 0 · 0                                        |
| `Publication.Final`            | `0`        | 0 · 0                                        |

## 정리

실험이 끝나도 지울 것은 없다. 소스 세트 `jmm`은 기본 `./gradlew test`와 레포 앱에 들어가지 않는다. 결과는 `build/jmm/`에 남고 `./gradlew clean`으로 지워진다. 받은 jar는 Gradle 캐시(`~/.gradle/caches`)에 남는다.
