# 배치가 느릴 때 — 실습 런북

[concept.md](concept.md)의 실험을 따라 돌리는 절차와 원본 출력이다. 출력은 이 맥에서 받은 그대로다. 시나리오마다 처음부터 끝까지 세 번(**실행** 1 · 2 · 3, 실행마다 JVM을 새로 띄운다) 돌렸다. 한 실행 안에서 같은 일을 되풀이하는 단위는 **라운드**다.

## 목차

0. [준비](#0-준비)
1. [① cpu — 주문 줄 검사 배치](#-cpu--주문-줄-검사-배치)
2. [② db — 고객 이름 붙이기 배치](#-db--고객-이름-붙이기-배치)
3. [③ lock — 스레드 8개로 나눈 배치](#-lock--스레드-8개로-나눈-배치)
4. [④ 떠 있는 프로세스에 붙기](#-떠-있는-프로세스에-붙기)
5. [정리](#정리)

## 0. 준비

레포 루트에서 돌린다. Gradle은 JAVA_HOME 17로 돌고, 실험은 toolchain JDK 21로 뜬다. `jfr` · `jcmd`는 **JDK 21의 것**을 쓴다(17의 `jfr`에는 `view`가 없다). 먼저 JDK 21이 어디 있는지 찾는다. sdkman이면 이렇게 본다.

```bash
ls ~/.sdkman/candidates/java/
```

나온 이름(이 맥은 `21.0.10-amzn`)으로 `bin` 폴더를 변수에 담는다. 셸마다 문법이 다르다. 아래 명령들은 모두 `$J21`로 쓴다.

```bash
J21=~/.sdkman/candidates/java/21.0.10-amzn/bin        # zsh · bash
```

```bash
set J21 ~/.sdkman/candidates/java/21.0.10-amzn/bin    # fish
```

```bash
$J21/jfr --version
```

시나리오는 셋이다. 코드는 `src/prof/java/com/example/demo/notes/prof/`(Spring 없는 순수 Java)다.

| 시나리오 | 하는 일                                        | 필요한 것           |
| -------- | ---------------------------------------------- | ------------------- |
| `cpu`    | 주문 줄 20만 개 검사 + 보고서 한 줄씩, 5라운드 | 없음                |
| `db`     | 주문 2만 건에 고객 이름 붙이기, 3라운드        | MySQL(Docker, 3313) |
| `lock`   | 주문 줄 20만 개를 스레드 8개로, 3라운드        | 없음                |

```bash
./gradlew -q profLab -Pscenario=cpu
```

옵션은 `-P`로 준다.

| 옵션                      | 뜻                                                          |
| ------------------------- | ----------------------------------------------------------- |
| `-Pvariant=slow`          | 느린 판만 돌린다(`fast`는 고친 판만, 기본 `both`)           |
| `-Pjfr=build/prof/x.jfr`  | JFR로 기록한다(`settings=profile`)                          |
| `-Psock0` · `-Pmon0`      | `-Pjfr`와 함께. 소켓 읽기 · 잠금 대기 이벤트의 문턱을 0으로 |
| `-Pap=cpu` · `-Pap=wall`  | async-profiler로 기록한다(아래에서 받는다)                  |
| `-Pout=build/prof/x.html` | `-Pap`의 결과 파일. `.collapsed`면 텍스트                   |
| `-Pjvm='...'`             | JVM 옵션을 더한다(시스템 속성 등)                           |

**프로파일은 예열 뒤만 기록한다.** `-Pjfr` · `-Pap`을 주면 라운드가 늘고, 앞 몇 라운드는 기록하지 않고 흘려보낸다(`cpu` 3 + 기록 7, `db` 2 + 기록 2, `lock` 2 + 기록 4). JVM이 막 떴을 때는 같은 일이 몇 배 느려서(노트 3-1), 처음부터 기록하면 예열 구간이 그림을 차지한다. 프로파일러를 처음 켜는 비용(JFR은 CPU를 수 초 쓴다)도 시간을 재기 전에 미리 치른다. 코드는 `Recorder.java`다.

출력의 핵심 열은 **벽시계 ms**(걸린 시간)와 **CPU ms**(프로세스 전체가 쓴 CPU 시간, JIT · GC 스레드 몫 포함)다. `결과` 열은 만든 보고서의 해시다. 느린 판과 고친 판이 **같은 결과**를 냈는지 확인하는 용도다.

### async-profiler (3 · 4절의 불꽃 그래프 · wall 모드)

JDK에 없는 도구라 따로 받는다. 맥용 zip이 560KB다. [공식 GitHub 릴리스 v4.6](https://github.com/async-profiler/async-profiler/releases/tag/v4.6)에서 `async-profiler-4.6-macos.zip`을 `build/tools/`에 받는다. 브라우저로 받아도 되고, `gh`가 있으면 아래처럼 받는다(`gh auth login`이 돼 있어야 한다). `build/` 아래라 커밋되지 않는다.

```bash
gh release download v4.6 -R async-profiler/async-profiler \
  -p 'async-profiler-4.6-macos.zip' -D build/tools
cd build/tools
shasum -a 256 async-profiler-4.6-macos.zip
unzip -q async-profiler-4.6-macos.zip
cd ../..
```

sha256은 `646540c3c852d7fa7e43bbc4f090a193b7bfaf62d0954b42e98eae09edf36113`이어야 한다. 리눅스 서버라면 `linux-x64.tar.gz`를 받는다. `-Pap`은 이 안의 `bin/asprof`로 실험 JVM 자신에게 붙는다(경로는 `Recorder.java`의 `prof.asprof`).

## ① cpu — 주문 줄 검사 배치

```bash
./gradlew -q profLab -Pscenario=cpu
```

판마다 다섯 라운드씩 번갈아 돈다(느린 판 → 정규식만 고침 → format만 고침 → 고친 판). 노트 3절은 1라운드와 5라운드를 쓴다.

**실행 1**

```text
# profLab cpu · JDK 21 · 코어 8 · pid 88674
## 3절 · 주문 줄 200,000개 검사 + 보고서 한 줄씩, 5라운드
  판         벽시계 ms  CPU ms CPU÷벽시계  결과
  느린 판 1       1447    3036       2.10   -8931584286956326340
  정규식만 1       432     893       2.07   -8931584286956326340
  format만 1       255     515       2.02   -8931584286956326340
  고친 판 1        107     156       1.46   -8931584286956326340
  느린 판 2        383     554       1.45   -8931584286956326340
  정규식만 2       291     377       1.30   -8931584286956326340
  format만 2       187     332       1.78   -8931584286956326340
  고친 판 2         89     178       2.00   -8931584286956326340
  느린 판 3        371     424       1.14   -8931584286956326340
  정규식만 3       290     293       1.01   -8931584286956326340
  format만 3       159     162       1.02   -8931584286956326340
  고친 판 3         92      92       1.00   -8931584286956326340
  느린 판 4        385     386       1.00   -8931584286956326340
  정규식만 4       287     290       1.01   -8931584286956326340
  format만 4       159     163       1.03   -8931584286956326340
  고친 판 4        102     103       1.01   -8931584286956326340
  느린 판 5        369     375       1.02   -8931584286956326340
  정규식만 5       287     289       1.01   -8931584286956326340
  format만 5       162     164       1.01   -8931584286956326340
  고친 판 5         88      90       1.02   -8931584286956326340
```

**실행 2**

```text
# profLab cpu · JDK 21 · 코어 8 · pid 88939
## 3절 · 주문 줄 200,000개 검사 + 보고서 한 줄씩, 5라운드
  판         벽시계 ms  CPU ms CPU÷벽시계  결과
  느린 판 1       1479    3099       2.10   -8931584286956326340
  정규식만 1       406     794       1.96   -8931584286956326340
  format만 1       251     478       1.90   -8931584286956326340
  고친 판 1        106     156       1.47   -8931584286956326340
  느린 판 2        387     602       1.56   -8931584286956326340
  정규식만 2       292     377       1.29   -8931584286956326340
  format만 2       183     323       1.77   -8931584286956326340
  고친 판 2         87     173       1.99   -8931584286956326340
  느린 판 3        363     416       1.15   -8931584286956326340
  정규식만 3       283     286       1.01   -8931584286956326340
  format만 3       156     158       1.01   -8931584286956326340
  고친 판 3         90      93       1.03   -8931584286956326340
  느린 판 4        363     366       1.01   -8931584286956326340
  정규식만 4       282     287       1.02   -8931584286956326340
  format만 4       158     161       1.02   -8931584286956326340
  고친 판 4         87      88       1.01   -8931584286956326340
  느린 판 5        359     363       1.01   -8931584286956326340
  정규식만 5       284     287       1.01   -8931584286956326340
  format만 5       157     160       1.02   -8931584286956326340
  고친 판 5         85      87       1.02   -8931584286956326340
```

**실행 3**

```text
# profLab cpu · JDK 21 · 코어 8 · pid 89155
## 3절 · 주문 줄 200,000개 검사 + 보고서 한 줄씩, 5라운드
  판         벽시계 ms  CPU ms CPU÷벽시계  결과
  느린 판 1       1361    2871       2.11   -8931584286956326340
  정규식만 1       452     928       2.05   -8931584286956326340
  format만 1       255     538       2.11   -8931584286956326340
  고친 판 1        111     223       2.01   -8931584286956326340
  느린 판 2        390     621       1.59   -8931584286956326340
  정규식만 2       295     418       1.42   -8931584286956326340
  format만 2       162     263       1.62   -8931584286956326340
  고친 판 2         90     173       1.92   -8931584286956326340
  느린 판 3        359     376       1.05   -8931584286956326340
  정규식만 3       291     294       1.01   -8931584286956326340
  format만 3       162     165       1.02   -8931584286956326340
  고친 판 3         88      89       1.01   -8931584286956326340
  느린 판 4        360     364       1.01   -8931584286956326340
  정규식만 4       290     295       1.02   -8931584286956326340
  format만 4       159     162       1.02   -8931584286956326340
  고친 판 4         89      90       1.01   -8931584286956326340
  느린 판 5        359     363       1.01   -8931584286956326340
  정규식만 5       289     291       1.01   -8931584286956326340
  format만 5       159     162       1.02   -8931584286956326340
  고친 판 5         86      87       1.01   -8931584286956326340
```

### JFR로 기록하고 보기 (노트 3-2 · 3-3)

느린 판만 기록한다. 출력에 기록을 켜고 끈 줄이 찍힌다(실행 1과 같은 설정으로 다시 돌린 예).

```bash
./gradlew -q profLab -Pscenario=cpu -Pvariant=slow \
  -Pjfr=build/prof/cpu-slow.jfr
```

```text
# profLab cpu · JDK 21 · 코어 8 · pid 89574
## 3절 · 주문 줄 200,000개 검사 + 보고서 한 줄씩, 10라운드
  판         벽시계 ms  CPU ms CPU÷벽시계  결과
  느린 판 1       1126    2374       2.11   -8931584286956326340
  느린 판 2        511    1037       2.03   -8931584286956326340
  느린 판 3        416     512       1.23   -8931584286956326340
  — 4라운드부터 기록 (jfr → cpu-slow.jfr)
  느린 판 4        386     406       1.05   -8931584286956326340
  느린 판 5        392     401       1.02   -8931584286956326340
  느린 판 6        387     398       1.03   -8931584286956326340
  느린 판 7        392     399       1.02   -8931584286956326340
  느린 판 8        392     400       1.02   -8931584286956326340
  느린 판 9        383     390       1.02   -8931584286956326340
  느린 판 10       392     399       1.02   -8931584286956326340
  — 기록 끝
```

```bash
$J21/jfr view --width 78 hot-methods build/prof/cpu-slow.jfr
```

실행 1의 앞부분이다.

```text

                     Java Methods that Executes the Most

Method                                                        Samples Percent
------------------------------------------------------------- ------- -------
java.util.regex.Pattern.atom()                                     12   6.42%
java.util.regex.Matcher.reset()                                    12   6.42%
java.text.DecimalFormat.applyPattern(String, boolean)              10   5.35%
java.lang.String.indexOf(int, int)                                 10   5.35%
java.util.regex.Pattern$BmpCharProperty.match(...)                 10   5.35%
java.util.regex.Pattern$BmpCharPropertyGreedy.match(...)           10   5.35%
java.util.Arrays.fill(byte[], byte)                                 8   4.28%
java.lang.StringBuilder.<init>()                                    8   4.28%
java.util.regex.Pattern.closure(Pattern$Node)                       7   3.74%
```

| 실행 | 1등 (self)                                                       |
| ---- | ---------------------------------------------------------------- |
| 1    | `Pattern.atom()` · `Matcher.reset()` 12장 6.42% (공동)           |
| 2    | `java.util.regex.Pattern$BmpCharProperty.match(...)` 21장 11.05% |
| 3    | `java.util.regex.Pattern$BmpCharProperty.match(...)` 20장 11.43% |

`DecimalFormat.applyPattern`이 누구에게 불렸는지는 스택을 찍어 본다. `%,d`를 찍을 때마다 `Formatter`가 숫자 형식 객체를 새로 만든다(맨 위부터, 줄임).

```bash
$J21/jfr print --events jdk.ExecutionSample --stack-depth 64 \
  build/prof/cpu-slow.jfr | grep -A9 'DecimalFormat.applyPattern' | head
```

```text
java.text.DecimalFormat.applyPattern(String, boolean)
java.text.DecimalFormat.<init>(String, DecimalFormatSymbols)
sun.util.locale.provider.NumberFormatProviderImpl.getInstance(...)
sun.util.locale.provider.NumberFormatProviderImpl.getNumberInstance(...)
java.text.NumberFormat.getInstance(...)
java.text.NumberFormat.getInstance(Locale, NumberFormat$Style, int)
java.text.NumberFormat.getNumberInstance(Locale)
java.util.Formatter$FormatSpecifier.localizedMagnitude(...)
java.util.Formatter$FormatSpecifier.print(Formatter, long, Locale)
```

**포함으로 세기** — 사진(`jdk.ExecutionSample`)마다 스택 전체를 찍어 `awk`로 센다. 한 사진 안에 같은 메서드가 여러 번 나와도 한 번만 센다(`a` · `b` · `c` 깃발). 내 코드에 쓸 때는 `/.../` 안의 이름을 내 메서드로 바꾼다.

```bash
$J21/jfr print --events jdk.ExecutionSample --stack-depth 64 \
  build/prof/cpu-slow.jfr \
  | awk '/^jdk.ExecutionSample/ { n++; a = b = c = 0 }
      /CpuBatch.slow/ && !c   { c = 1; s++ }
      /String.format\(/ && !a { a = 1; f++ }
      /Pattern.compile/ && !b { b = 1; p++ }
      END { print "사진", n, "· slow()", s, "· format", f, "· compile", p }'
```

```text
실행 1  사진 187 · slow() 187 · format 116 · compile 42
실행 2  사진 190 · slow() 190 · format 102 · compile 44
실행 3  사진 175 · slow() 175 · format 103 · compile 36
```

기록한 사진이 모두 `slow()` 안이다(예열 뒤만 기록했으니). `format` 62.0% · 53.7% · 58.9%, `compile` 22.5% · 23.2% · 20.6%. 7라운드(약 2.6초)를 10ms마다 찍었다면 260장쯤이어야 하는데 그보다 적다. JDK 21의 JFR은 자바 코드를 실행 중인 순간만 찍고, JVM 안쪽 코드를 실행 중인 순간은 버린다.

### async-profiler로 불꽃 그래프 (노트 3-4)

0절에서 받아 둔 async-profiler를 붙인다. `-Pap`은 모드(`cpu` · `wall`), `-Pout`은 결과 파일이다. `.html`이면 불꽃 그래프, `.collapsed`면 한 줄에 스택 하나인 텍스트다.

```bash
./gradlew -q profLab -Pscenario=cpu -Pvariant=slow \
  -Pap=cpu -Pout=build/prof/cpu-slow.html
open build/prof/cpu-slow.html
```

```text
# profLab cpu · JDK 21 · 코어 8 · pid 89586
## 3절 · 주문 줄 200,000개 검사 + 보고서 한 줄씩, 10라운드
  판         벽시계 ms  CPU ms CPU÷벽시계  결과
  느린 판 1       1498    3154       2.11   -8931584286956326340
  느린 판 2        462     916       1.98   -8931584286956326340
  느린 판 3        404     426       1.05   -8931584286956326340
  — 4라운드부터 기록 (ap-cpu → cpu-slow.html)
  느린 판 4        367     377       1.03   -8931584286956326340
  느린 판 5        376     385       1.02   -8931584286956326340
  느린 판 6        368     378       1.03   -8931584286956326340
  느린 판 7        363     374       1.03   -8931584286956326340
  느린 판 8        362     373       1.03   -8931584286956326340
  느린 판 9        367     378       1.03   -8931584286956326340
  느린 판 10       371     381       1.03   -8931584286956326340
  — 기록 끝
```

브라우저에서 왼쪽 위 돋보기(Search, `Ctrl+F`)를 누르고 `String.format`을 넣으면 오른쪽 아래에 `Matched:` 비율이 뜬다. 실행 1의 기록에서 53.73%였다(분모는 그래프 전체).

숫자로 세려면 `.collapsed`로 받는다. 줄 끝의 숫자가 그 스택의 사진 수다.

```bash
./gradlew -q profLab -Pscenario=cpu -Pvariant=slow \
  -Pap=cpu -Pout=build/prof/cpu-slow.collapsed
awk '{ t += $NF }
     /CpuBatch.slow/ { s += $NF }
     /CpuBatch.slow.*String.format/  { f += $NF }
     /CpuBatch.slow.*Pattern.compile/ { p += $NF }
     END { print "전체", t, "· slow()", s, "· format", f, "· compile", p }' \
  build/prof/cpu-slow.collapsed
```

```text
실행 1  전체 268 · slow() 245 · format 144 · compile 43
실행 2  전체 263 · slow() 242 · format 139 · compile 42
실행 3  전체 268 · slow() 247 · format 109 · compile 58
```

`slow()` 안에서 format 58.8% · 57.4% · 44.1%, compile 17.6% · 17.4% · 23.5%. 실행 3의 format이 낮게 나왔다. 사진 250장 안팎이면 이 정도는 흔들린다. `전체`와 `slow()`의 차이는 JIT 컴파일러 · GC 같은 JVM 스레드의 몫이다.

## ② db — 고객 이름 붙이기 배치

MySQL을 띄운다. 처음 한 번 고객 5,000명을 채운다.

```bash
cd docs/notes/profiling
docker compose up -d --wait
cd ../../..
./gradlew -q profLab -Pscenario=db
```

**실행 1**

```text
# profLab db · JDK 21 · 코어 8 · pid 88701
## 4절 · 주문 20,000건에 고객 이름 붙이기 (고객 5,000명), 3라운드
  판         벽시계 ms  CPU ms CPU÷벽시계  결과
  느린 판 1       9293    4792       0.52   -7359225115005425124
  고친 판 1        132     247       1.87   -7359225115005425124
  느린 판 2       7493    1725       0.23   -7359225115005425124
  고친 판 2         75     135       1.80   -7359225115005425124
  느린 판 3       7550    1013       0.13   -7359225115005425124
  고친 판 3         70      96       1.37   -7359225115005425124
```

**실행 2**

```text
# profLab db · JDK 21 · 코어 8 · pid 88951
## 4절 · 주문 20,000건에 고객 이름 붙이기 (고객 5,000명), 3라운드
  판         벽시계 ms  CPU ms CPU÷벽시계  결과
  느린 판 1       8546    4388       0.51   -7359225115005425124
  고친 판 1        128     242       1.89   -7359225115005425124
  느린 판 2       7596    1868       0.25   -7359225115005425124
  고친 판 2         78     146       1.87   -7359225115005425124
  느린 판 3       9675    1327       0.14   -7359225115005425124
  고친 판 3         73     103       1.41   -7359225115005425124
```

**실행 3**

```text
# profLab db · JDK 21 · 코어 8 · pid 89167
## 4절 · 주문 20,000건에 고객 이름 붙이기 (고객 5,000명), 3라운드
  판         벽시계 ms  CPU ms CPU÷벽시계  결과
  느린 판 1       8506    4681       0.55   -7359225115005425124
  고친 판 1        129     232       1.80   -7359225115005425124
  느린 판 2       7529    1621       0.22   -7359225115005425124
  고친 판 2         75     140       1.87   -7359225115005425124
  느린 판 3       7334     993       0.14   -7359225115005425124
  고친 판 3         70      92       1.31   -7359225115005425124
```

실행 2의 느린 판 3라운드(9,675ms)는 혼자 튀었다. 이유는 확인하지 않았다.

**TLS를 끄고** (노트 4-1) — 드라이버 기본값은 TLS다. 끈 판도 세 번 돌렸다.

```bash
./gradlew -q profLab -Pscenario=db -Pjvm=-Dprof.nossl=true
```

| 실행 | TLS 켬: 느린 판 3라운드 | CPU ÷ 벽시계 | TLS 끔: 느린 판 3라운드 | CPU ÷ 벽시계 |
| ---- | ----------------------- | ------------ | ----------------------- | ------------ |
| 1    | 7,550ms                 | 0.13         | 7,191ms                 | 0.13         |
| 2    | 9,675ms                 | 0.14         | 7,041ms                 | 0.14         |
| 3    | 7,334ms                 | 0.14         | 7,081ms                 | 0.14         |

### JFR (노트 4-2 · 4-3 · 4-4)

느린 판을 2라운드 예열한 뒤 3 · 4라운드만 기록한다.

```bash
./gradlew -q profLab -Pscenario=db -Pvariant=slow \
  -Pjfr=build/prof/db-slow.jfr
$J21/jfr view --width 78 hot-methods build/prof/db-slow.jfr
$J21/jfr view --width 78 native-methods build/prof/db-slow.jfr
$J21/jfr summary build/prof/db-slow.jfr \
  | grep -E 'ExecutionSample|NativeMethodSample|SocketRead '
```

실행 1이다.

```text

                     Java Methods that Executes the Most

Method                                                        Samples Percent
------------------------------------------------------------- ------- -------
com.mysql.cj.jdbc.result.ResultSetImpl.<init>(...)                  2   8.00%
com.mysql.cj.protocol.a.NativePacketPayload.readInteger(...)        2   8.00%
java.nio.ByteBuffer.limit(int)                                      2   8.00%
com.mysql.cj.jdbc.result.ResultSetImpl.next()                       2   8.00%
sun.security.ssl.SSLSocketImpl$AppInputStream.read(...)             2   8.00%
```

```text

                     Waiting or Executing Native Methods

Method                                                        Samples Percent
------------------------------------------------------------- ------- -------
sun.nio.ch.SocketDispatcher.read0(FileDescriptor, long, int)      679  98.69%
sun.nio.ch.SocketDispatcher.write0(FileDescriptor, long, int)       9   1.31%
```

| 실행 | `ExecutionSample` | `NativeMethodSample` | `SocketRead` | `read0` 비율 |
| ---- | ----------------- | -------------------- | ------------ | ------------ |
| 1    | 25                | 688                  | 0            | 98.69%       |
| 2    | 17                | 668                  | 0            | 98.80%       |
| 3    | 23                | 671                  | 0            | 98.66%       |

`hot-methods`의 1등은 실행 2 `HashMap.getNode`, 실행 3 `DbBatch.slow`였다. 자바 코드 샘플이 수십 장뿐이라 1등은 우연에 가깝다.

**문턱을 0으로** (노트 4-4) — `-Psock0`이면 `jdk.SocketRead` 하나만 문턱을 0으로 덮는다. 명령행으로 JFR을 켤 때는 `-XX:StartFlightRecording=...,settings=profile,jdk.SocketRead#threshold=0ms`처럼 쓴다.

```bash
./gradlew -q profLab -Pscenario=db -Pvariant=slow \
  -Pjfr=build/prof/db-t0.jfr -Psock0
$J21/jfr summary build/prof/db-t0.jfr | grep 'SocketRead '
```

같은 조건(JFR 켬, 예열 뒤 2라운드 기록)에서 문턱만 다르다.

| 실행 | 문턱 | 3라운드 · 4라운드 벽시계 | 4라운드 CPU | `SocketRead` | 파일        |
| ---- | ---- | ------------------------ | ----------- | ------------ | ----------- |
| 1    | 10ms | 7,628 · 7,461ms          | 905ms       | 0            | 449,250 B   |
| 1    | 0ms  | 7,726 · 7,736ms          | 1,113ms     | 80,000       | 3,768,462 B |
| 2    | 10ms | 7,550 · 7,339ms          | 862ms       | 0            | 444,563 B   |
| 2    | 0ms  | 7,696 · 7,620ms          | 1,114ms     | 80,000       | 3,759,532 B |
| 3    | 10ms | 7,461 · 7,279ms          | 851ms       | 0            | 443,474 B   |
| 3    | 0ms  | 7,679 · 7,597ms          | 1,064ms     | 80,000       | 3,775,036 B |

쿼리 4만 번에 두 건씩이다. TLS를 끄고(`-Pjvm=-Dprof.nossl=true`) 문턱 0으로 돌려도 80,000 · 80,000 · 80,000건으로 같았다.

### async-profiler — cpu 모드와 wall 모드 (노트 4-2 · 4-3)

```bash
./gradlew -q profLab -Pscenario=db -Pvariant=slow \
  -Pap=wall -Pout=build/prof/db-wall.collapsed
./gradlew -q profLab -Pscenario=db -Pvariant=slow \
  -Pap=cpu -Pout=build/prof/db-cpu.collapsed
awk '/^com\/example\/demo\/notes\/prof\/ProfLab.main/ {
       t += $NF; if ($0 ~ /read0/) r += $NF }
     END { print "main", t, "· read0", r }' build/prof/db-wall.collapsed
```

wall 모드는 CPU를 쓰지 않는 스레드까지 모두 찍으니, main 스레드의 줄(`ProfLab.main`으로 시작)만 센다. 기록한 두 라운드(약 15초)에 main이 300장 안팎이니, 이 맥의 wall 모드는 약 50ms마다 찍었다.

| 실행 | wall: main · `read0` | cpu: main · `read0` |
| ---- | -------------------- | ------------------- |
| 1    | 295 · 268 (90.8%)    | 208 · 75 (36.1%)    |
| 2    | 293 · 270 (92.2%)    | 180 · 75 (41.7%)    |
| 3    | 297 · 278 (93.6%)    | 195 · 80 (41.0%)    |

### 스레드 덤프 여러 장 (노트 4-3)

느린 판을 돌려 두고, 다른 터미널에서 0.5초 간격으로 10장 찍는다. pid는 실험 출력 첫 줄에 있다. 반복문은 fish와 zsh의 문법이 달라서 `sh -c`로 감쌌다. `<pid>` 자리에 번호를 넣는다(꺾쇠까지 지운다).

```bash
sh -c 'for i in $(seq 10); do
  "$0" "$1" Thread.print > build/prof/dump-$i.txt; sleep 0.5
done' $J21/jcmd <pid>
```

main 스레드의 맨 위 프레임이 소켓 읽기인 장을 센다.

```bash
grep -h -A2 '^"main"' build/prof/dump-*.txt | grep -c read0
```

한 실행 찍었다. 10장 모두 맨 위가 `sun.nio.ch.SocketDispatcher.read0`였다(`10`). 첫 장의 main 스레드(경로 · 줄 번호 일부를 줄였다):

```text
"main" #1 [4355] prio=5 os_prio=31 cpu=1905.48ms elapsed=7.56s
    ... runnable
   java.lang.Thread.State: RUNNABLE
    at sun.nio.ch.SocketDispatcher.read0(Native Method)
    at sun.nio.ch.SocketDispatcher.read(SocketDispatcher.java:47)
    at sun.nio.ch.NioSocketImpl.tryRead(NioSocketImpl.java:256)
    ...
    at java.net.Socket$SocketInputStream.read(Socket.java:1099)
    at sun.security.ssl.SSLSocketInputRecord.read(...)
    ...
    at com.mysql.cj.protocol.FullReadInputStream.readFully(...)
    ...
    at com.example.demo.notes.prof.DbBatch.slow(DbBatch.java:62)
```

두 장의 머리를 견주면 그 사이에 main이 CPU를 쓴 비율이 나온다.

```bash
grep -h '^"main"' build/prof/dump-1.txt build/prof/dump-10.txt \
  | grep -o 'cpu=[0-9.]*ms elapsed=[0-9.]*s'
```

```text
cpu=1905.48ms elapsed=7.56s
cpu=2639.94ms elapsed=13.64s
```

(2639.94 − 1905.48) ÷ (13.64 − 7.56) ÷ 1000 = 734 ÷ 6,080 = 0.12.

## ③ lock — 스레드 8개로 나눈 배치

```bash
./gradlew -q profLab -Pscenario=lock
```

라운드마다 1스레드 → 8스레드 느린 판 → 8스레드 고친 판 순서다. 노트 5절은 3라운드를 쓴다.

**실행 1**

```text
# profLab lock · JDK 21 · 코어 8 · pid 88723
## 5절 · 주문 줄 200,000개를 스레드 1 · 8개로, 보고서 한 곳에 모으기, 3라운드
  판         벽시계 ms  CPU ms CPU÷벽시계  결과
  1스레드 1        774    1659       2.14   200000줄
  느린 판 1        475    1450       3.05   200000줄
  고친 판 1        209    1597       7.64   200000줄
  1스레드 2        313     606       1.94   200000줄
  느린 판 2        294     582       1.98   200000줄
  고친 판 2         79     557       7.05   200000줄
  1스레드 3        226     229       1.01   200000줄
  느린 판 3        283     548       1.94   200000줄
  고친 판 3         61     460       7.54   200000줄
```

**실행 2**

```text
# profLab lock · JDK 21 · 코어 8 · pid 88983
## 5절 · 주문 줄 200,000개를 스레드 1 · 8개로, 보고서 한 곳에 모으기, 3라운드
  판         벽시계 ms  CPU ms CPU÷벽시계  결과
  1스레드 1        921    1949       2.12   200000줄
  느린 판 1        469    1429       3.05   200000줄
  고친 판 1        220    1663       7.56   200000줄
  1스레드 2        287     588       2.05   200000줄
  느린 판 2        268     682       2.54   200000줄
  고친 판 2         63     452       7.17   200000줄
  1스레드 3        300     268       0.89   200000줄
  느린 판 3        254     500       1.97   200000줄
  고친 판 3         60     429       7.15   200000줄
```

**실행 3**

```text
# profLab lock · JDK 21 · 코어 8 · pid 89179
## 5절 · 주문 줄 200,000개를 스레드 1 · 8개로, 보고서 한 곳에 모으기, 3라운드
  판         벽시계 ms  CPU ms CPU÷벽시계  결과
  1스레드 1        825    1757       2.13   200000줄
  느린 판 1        520    1592       3.06   200000줄
  고친 판 1        173    1250       7.23   200000줄
  1스레드 2        269     548       2.04   200000줄
  느린 판 2        262     557       2.13   200000줄
  고친 판 2        108     519       4.81   200000줄
  1스레드 3        230     231       1.00   200000줄
  느린 판 3        271     523       1.93   200000줄
  고친 판 3         59     451       7.64   200000줄
```

**고친 판만 따로** (노트 5절의 순서 주의) — 세 번 모두 12라운드까지 돌렸다(초안 때 측정, 고친 판 코드는 그 뒤 바뀌지 않았다).

```bash
./gradlew -q profLab -Pscenario=lock -Pvariant=fast \
  -Pjvm=-Dprof.rounds=12
```

| 실행 | 1라운드 | 3   | 6   | 9   | 12  |
| ---- | ------- | --- | --- | --- | --- |
| 1    | 779     | 557 | 417 | 118 | 114 |
| 2    | 775     | 572 | 311 | 113 | 94  |
| 3    | 626     | 541 | 145 | 138 | 87  |

### JFR (노트 5-2)

느린 판을 2라운드 예열한 뒤 4라운드만 기록한다.

```bash
./gradlew -q profLab -Pscenario=lock -Pvariant=slow \
  -Pjfr=build/prof/lock-slow.jfr
$J21/jfr view --width 78 contention-by-site build/prof/lock-slow.jfr
```

```text

No events found for 'Contention by Site'.
```

세 번 모두 이랬다(`jdk.JavaMonitorEnter` 0건). 문턱을 0으로 내린다.

```bash
./gradlew -q profLab -Pscenario=lock -Pvariant=slow \
  -Pjfr=build/prof/lock-m0.jfr -Pmon0
$J21/jfr view --width 78 contention-by-site build/prof/lock-m0.jfr
```

실행 1이다(맨 아랫줄은 JFR 자기 일이다).

```text

                              Contention by Site

StackTrace                                            Count     Avg.     Max.
---------------------------------------------------- ------ -------- --------
com.example.demo.notes.prof.LockBatch$Report.addS... 48,823 0.132 ms  6.01 ms
jdk.jfr.internal.PlatformRecorder.periodicTask()          1 0.783 ms 0.783 ms
```

| 실행 | `addSlow` 대기 건수 | 평균      | 최대    | 파일        |
| ---- | ------------------- | --------- | ------- | ----------- |
| 1    | 48,823              | 0.132 ms  | 6.01 ms | 1,619,593 B |
| 2    | 79,607              | 0.0815 ms | 4.17 ms | 2,273,575 B |
| 3    | 68,510              | 0.113 ms  | 9.00 ms | 2,046,215 B |

초안에서는 JVM 시작부터 기록했고(예열 라운드 포함, 문턱 10ms), 그때는 97 ~ 126건 · 평균 29.5 ~ 30.9ms · 최대 70.3 ~ 83.6ms가 나왔다. 그 대기는 예열 중의 것이었다.

### 스레드 덤프 (노트 5-1)

8스레드 느린 판만 길게 돌린다.

```bash
./gradlew -q profLab -Pscenario=lock -Pvariant=slow8 \
  -Pjvm=-Dprof.rounds=60
```

다른 터미널에서 0.3초 간격으로 다섯 장 찍고, 장마다 `pool-` 스레드의 상태를 센다.

```bash
sh -c 'for i in $(seq 5); do
  "$0" "$1" Thread.print > build/prof/ldump-$i.txt; sleep 0.3
done' $J21/jcmd <pid>
sh -c 'for f in build/prof/ldump-*.txt; do
  grep -A1 "^\"pool-" "$f" | grep -o "State: [A-Z_]*" \
    | sort | uniq -c | tr -s " \n" " "; echo; done'
```

한 실행 찍었다.

```text
 7 State: BLOCKED 1 State: RUNNABLE
 6 State: BLOCKED 1 State: RUNNABLE 1 State: WAITING
 7 State: BLOCKED 1 State: RUNNABLE
 7 State: BLOCKED 1 State: RUNNABLE
 7 State: BLOCKED 1 State: RUNNABLE
```

`WAITING` 하나는 일을 먼저 끝내고 풀에서 다음 일을 기다리던 스레드다(`LinkedBlockingQueue.take` ← `ThreadPoolExecutor.getTask`). 첫 장에서 잠금을 쥔 스레드(맨 위 몇 줄 생략, `java.base@21.0.10/` 줄임):

```text
    at java.util.Formatter$FormatSpecifier.print(Formatter.java:3377)
    ...
    at java.util.Formatter.format(Formatter.java:2791)
    at java.util.Formatter.format(Formatter.java:2728)
    at java.lang.String.format(String.java:4379)
    at com.example.demo.notes.prof.LockBatch$Report.addSlow(
        LockBatch.java:23)
    - locked <0x0000000786400108> (a ...LockBatch$Report)
```

## ④ 떠 있는 프로세스에 붙기

②의 느린 판을 돌려 두고 다른 터미널에서 붙었다(한 실행, 초안 때 측정).

```bash
$J21/jcmd <pid> JFR.start \
  duration=5s settings=profile filename=$PWD/build/prof/attach.jfr
build/tools/async-profiler-4.6-macos/bin/asprof -d 5 -e wall -t \
  -o collapsed -f $PWD/build/prof/attach-wall.collapsed <pid>
```

`filename`은 대상 JVM 기준 경로라 절대 경로로 준다. 결과: JFR `native-methods`의 `read0` 199장 · 96.60%, asprof wall 모드 main 101장 중 `read0` 85.1%(`-t`를 주면 줄 맨 앞이 `[main tid=...]`라 `/\[main/`으로 센다). 이 JDK(21.0.10)에서는 asprof가 붙을 때 대상 JVM에 경고가 찍히지 않았다(따로 띄운 작은 JVM에 붙여 확인).

## 정리

```bash
cd docs/notes/profiling
docker compose down -v
cd ../../..
rm -rf build/prof
```

`build/tools/`의 async-profiler는 지워도 된다. 다시 받으면 된다.
