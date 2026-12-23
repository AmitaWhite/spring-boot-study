# 컨테이너 안의 JVM 런북 — 실험을 직접 돌려 보기

[concept.md](concept.md)의 숫자를 만든 실험을 다시 돌리는 절차다. 명령, 출력, 걸리는 시간, 결과가 흔들리는 곳을 적었다.

> **먼저 읽으면 좋은 것**
>
> - [concept.md](concept.md) — 이 런북의 결과를 해석한 본문. 특히 concept 2-6절의 실험 장치와 함정
> - [02. 운영체제 6 · 7절](../basics/02-os.md#6-가상-메모리--vsz와-rss-중-무엇이-실제-사용량일까) — RSS · 페이지 캐시
> - 용어가 막히면 [용어집](../basics/glossary.md#컨테이너-jvm)

> **이 런북의 출력은 어느 실행인가**
>
> - 모두 2026-12-15 18시 33분부터 19시 18분께까지 돌렸다. see → watch → touch → offheap → oom → native → (touch 확인) → startup → burst → gc 순서다.
> - `CtrLab`의 표는 한 줄이 100 ~ 160칸이라, 여기에는 **열 일부와 일부 줄만** 옮겼다. 줄인 곳에는 `…`를 적었다. 전체 출력은 실행하면 터미널에 나오고, 같은 값이 `build/ctr-runs/<시나리오>.tsv`에 남는다.

## 목차

- [0. 준비](#0-준비)
- [1. 무엇을 고정했나](#1-무엇을-고정했나)
- [2. see — JVM이 보는 것](#2-see--jvm이-보는-것)
- [3. watch — 실행 중에 제한 바꾸기](#3-watch--실행-중에-제한-바꾸기)
- [4. oom — 두 가지 죽음](#4-oom--두-가지-죽음)
- [5. native — 힙 밖 메모리와 페이지 캐시](#5-native--힙-밖-메모리와-페이지-캐시)
- [6. offheap — 힙은 멀쩡한데 죽는다](#6-offheap--힙은-멀쩡한데-죽는다)
- [7. touch — 예약과 실제로 쓴 것](#7-touch--예약과-실제로-쓴-것)
- [8. burst — 쿼터의 절벽](#8-burst--쿼터의-절벽)
- [9. gc — CPU 1개에서의 GC](#9-gc--cpu-1개에서의-gc)
- [10. startup — CPU 수와 시작 시간](#10-startup--cpu-수와-시작-시간)
- [11. 손으로 확인하기](#11-손으로-확인하기)
- [12. 문제 해결](#12-문제-해결)
- [13. 걸린 시간 · 정리](#13-걸린-시간--정리)
- [14. 검토 뒤 확인 실험](#14-검토-뒤-확인-실험)

---

## 0. 준비

**필요한 것**

- Docker. 이 맥은 OrbStack이다(`orb start`로 켠다). Docker Desktop도 된다. 다만 VM의 CPU · 메모리가 다르면 제한 없는 조건의 값이 달라진다.
- 이미지 `eclipse-temurin:21-jdk` **한 번 받기**(약 477MB, 이 노트는 21.0.13.1). 다른 이미지는 쓰지 않는다.

  ```bash
  docker pull eclipse-temurin:21-jdk
  ```

- Gradle은 JDK 17로 띄우고, 실험 코드는 툴체인 JDK 21로 빌드된다 — 이 프로젝트의 공통 규칙이다. `web` · `actuator`는 레포 앱과 같은 라이브러리라 새로 받을 것이 없다.
- 호스트 포트는 `127.0.0.1:18190`만 쓴다(oom · native). 8080은 쓰지 않는다.
- 다른 무거운 프로그램을 끈다. 특히 8 · 9 · 10절(burst · gc · startup)은 CPU 시간을 재서, 같은 맥에서 브라우저 등이 돌면 흔들린다.

이 문서의 명령은 레포 루트(클론한 폴더, `build.gradle`이 있는 곳)에서 실행한다. fish · zsh 모두에서 도는 `env` 형태를 쓴다.

```bash
env JAVA_HOME=$HOME/.sdkman/candidates/java/17.0.18-amzn \
  ./gradlew -q ctrLab -Pscenario=see
```

`JAVA_HOME`은 이 맥의 sdkman 경로다. 자기 JDK 17 경로로 바꿔 쓴다. 아래에서는 짧게 `./gradlew -q ctrLab ...`으로 적는다.

**`ctrLab`이 하는 일**

1. `ctrDist` 작업이 `src/ctr`의 클래스와 라이브러리를 `build/ctr/app/`에 모은다. `bootJar`가 레포 앱 jar를 만든다.
2. 받아 둔 이미지로 컨테이너를 하나 만들고 `docker cp`로 위 파일들을 넣은 뒤 `docker commit`해서 `ctr-lab:local` 이미지를 만든다. `docker build`를 쓰지 않으니 네트워크에 묻지 않는다.
3. 시나리오마다 `ctr-lab-`으로 시작하는 컨테이너를 띄우고, 끝나면 지운다. 시작할 때도 남은 `ctr-lab-*` 컨테이너를 지운다(그 이름의 다른 컨테이너가 있으면 같이 지워지니 주의).

**옵션 넘기기** — `--ct.이름=값`을 `-Pargs='...'` 안에 띄어쓰기로 넣는다. 조건 이름에 공백이 있으면 `_`로 쓴다.

```bash
./gradlew -q ctrLab -Pscenario=touch \
  -Pargs='--ct.reps=3 --ct.arms=480m_+_PreTouch,500m_+_PreTouch'
```

| 옵션                      | 기본값                              | 쓰는 곳                                                           |
| ------------------------- | ----------------------------------- | ----------------------------------------------------------------- |
| `--ct.reps`               | see 2 · gc 5 · startup 6 · 나머지 3 | 반복 횟수(라운드)                                                 |
| `--ct.arms`               | 전부                                | oom · offheap · touch · gc 중 일부 조건만                         |
| `--ct.mem`                | oom 512m · native 768m              | 메모리 제한                                                       |
| `--ct.gb` · `--ct.live`   | 4 · 100                             | gc의 총 할당 GB · 살아 있는 데이터 MB. **이 노트는 `--ct.gb=16`** |
| `--ct.loads` · `--ct.n`   | `2x40,8x20,8x30` · 100              | burst의 일(스레드 × CPU ms) · 폭주 횟수                           |
| `--ct.cpus` · `--ct.apps` | `0.5,1,2,4` · `ctr,demo`            | startup의 쿼터 · 앱                                               |

## 1. 무엇을 고정했나

- **스왑은 끈다.** 메모리를 다루는 시나리오는 `--memory-swap`을 `-m`과 같게 주고, 컨테이너가 뜨면 `memory.swap.max`가 0인지 확인한다. 0이 아니면 멈춘다. 예외는 oom의 `90% 스왑 기본` 한 조건이다(기본값이 어떤지 보여 주려고).
- **cpuset은 `0,2`다.** 이 VM에서 CPU 0 · 1은 한 물리 코어의 하이퍼스레드 둘이다. 확인은 11절.
- **라운드마다 조건 순서를 섞는다.** 씨앗은 `SplittableRandom`으로 흩는다(연속된 씨앗으로 `Random`을 만들면 첫 섞기가 같아지는 문제를 관측 비용 노트에서 겪었다).
- **burst는 폭주 사이를 300 ~ 399ms로 흔든다.** 100ms의 배수로 쉬면 폭주가 쿼터 주기의 같은 자리에서만 시작한다.
- **gc의 GC 로그는 컨테이너 안 파일로 쓴 뒤 읽는다.** 표준 출력으로 내면 결과 줄 한가운데 GC 로그가 끼어들 수 있다(첫 실행에서 두 줄이 그렇게 깨져서, 고치고 다시 돌렸다).
- **startup은 JVM 안에서 잰 Boot의 `Started … in X seconds`를 쓴다.** `docker run`의 벽시계에는 컨테이너를 만드는 시간이 섞인다.

## 2. see — JVM이 보는 것

```bash
./gradlew -q ctrLab -Pscenario=see
```

조건 23개를 2번씩 띄운다. 약 0.4분. 출력(열 일부, 일부 줄):

```text
조건                      JVM 옵션          CPU 힙MB GC     병렬GC JIT 공용풀
-m 256m --cpus=2                              2  126 Serial      0   2      1
-m 512m --cpus=2                              2  128 Serial      0   2      1
-m 1700m --cpus=2                             2  426 Serial      0   2      1
-m 1800m --cpus=2                             2  450 G1          2   2      1
-m 2g --cpus=1.5                              2  512 G1          2   2      1
-m 2g --cpus=4 --cpuset-cpus=0                1  512 Serial      0   2      1
-m 2g --cpu-shares=512                        8  512 G1          8   4      7
-m 2g --cpus=1            ActiveProcessor…=8  8  512 G1          8   4      7
-m 2g                     ActiveProcessor…=3  3  512 G1          3   2      2
-m 512m --cpus=2          -UseContainerSup…   8  998 G1          8   4      7
…
(같은 조건을 2번씩 띄웠다. 다르면 표 아래에 적는다. …)
```

실제 출력에는 동시 GC 스레드 · `cpu.max` · `swap.max` 열이 더 있다. 23줄 중 21줄을 concept 3-1절 표에 옮겼다(`--cpuset-cpus=0-3` 줄과 제한이 전혀 없는 줄은 표 아래 문장으로 적었다).

**읽는 법**

- 표 아래에 "반복 사이에 값이 달랐다"는 줄이 없으면 2번 모두 같았다는 뜻이다. 이 실행에는 없었다.
- Serial 줄의 병렬 GC 0은 "쓰지 않는 값"이다.
- `swap.max` 열은 `--memory-swap`을 주지 않은 이 시나리오에서 모두 메모리 제한과 같았다(예: `-m 512m` → 512). concept 2-6절의 스왑 함정이다.

## 3. watch — 실행 중에 제한 바꾸기

```bash
./gradlew -q ctrLab -Pscenario=watch
```

`--cpus=4 -m 1g`로 띄운 JVM이 10ms마다 CPU 수를 보고, 바깥에서 `docker update --cpus=1` → `--cpus=2.5`로 바꾼다. 3회, 약 0.4분. 출력(1회분):

```text
WATCH start cpus=4 pgc=0 fj=3
  #1 --cpus=1: update 명령 104ms, 그 뒤 JVM이 보기까지 53ms | WATCH change
     cpus=4->1 cpuMax=100000/100000 pgc=0 fj=3
  #1 --cpus=2.5: update 명령 102ms, 그 뒤 JVM이 보기까지 7ms | WATCH change
     cpus=1->3 cpuMax=250000/100000 pgc=0 fj=3
```

(한 줄이 길어 줄을 바꿔 실었다.) `pgc`는 병렬 GC 스레드 수(`-m 1g`라 Serial, 0), `fj`는 공용 풀 크기다. 2 · 3회의 "JVM이 보기까지"는 47 · 40ms(→1)와 0 · 4ms(→2.5)였다.

## 4. oom — 두 가지 죽음

```bash
./gradlew -q ctrLab -Pscenario=oom
```

`CtrApp`을 `-m 512m --cpus=2`로 띄우고 `/leak?mb=8`을 실패할 때까지 부른다. 조건 6개 × 3라운드, 약 2분. 출력(열 일부, 1라운드):

```text
조건             힙MB 쌓은MB cur MB 스왑MB 결말                        종료
90% 스왑 기본     462    432    511     40 자바 OOM, 프로세스 살아 있음    0
50%               256    232    391      0 자바 OOM, 프로세스 살아 있음    0
90%               462    376    504      0        죽음: 커널 OOM kill   137
75%               384    352    470      0 자바 OOM, 프로세스 살아 있음    0
50% + ExitOnOOM   256    232    347      0     죽음: 자바 OOM 뒤 종료     3
25%               128    104    222      0 자바 OOM, 프로세스 살아 있음    0
```

실제 출력에는 `OOMKilled` · `health` · `oom_kill` · 걸린 초 열이 더 있다. 살아 있는 조건은 모두 health 200 · `oom_kill` 0, 137 조건은 `OOMKilled=true`였다. 자바 OOM 로그 첫 줄은 `build/ctr-runs/oom.tsv`의 마지막 열에 남는다.

**읽는 법**

- `쌓은MB`는 concept의 "붙잡은 양"이다(마지막으로 성공한 `/leak` 응답의 `held`).
- `cur MB`는 앱이 응답에 실어 보낸 `memory.current`의 최댓값이다. 죽은 조건은 죽기 직전 응답까지의 값이다.
- 살아 있는 조건의 "종료" 0은 `docker inspect`의 값이다. 프로세스가 아직 돌고 있어서 종료 코드가 없다는 뜻이다(종료 코드 0으로 끝났다는 뜻이 아니다).
- 3라운드 모두 결말이 같았다. 수치의 범위는 concept 4-1절 표에 있다.

## 5. native — 힙 밖 메모리와 페이지 캐시

```bash
./gradlew -q ctrLab -Pscenario=native
```

Serial · G1을 3번씩, 약 1.5분. 출력(1회분, Serial):

```text
## Serial (기본) #1
cgroup · proc (MB): {memory.current=169, stat.anon=148, stat.file=18,
  stat.kernel=0, stat.kernel_stack=0, stat.sock=0, stat.shmem=0, RSS=172}
  NMT 범주                        예약 MB      커밋 MB
  Java Heap                     192.0       35.2
  Class                        1025.0        5.8
  Thread                         28.1        2.7
  Code                          243.5       19.6
  GC                              0.7        0.1
  …
  Symbol                         12.2       12.2
  Metaspace                      64.2       32.1
  Total                        1585.8      124.6
1GB 파일을 쓴 뒤: memory.current 765MB · anon 155824128 ·
  file 644853760 · oom_kill 0 · health 200
```

(첫 줄과 마지막 줄은 길어서 줄을 바꿔 실었다.) G1은 `GC` 줄이 예약 40.3 · 커밋 37.3MB, `Total` 커밋이 159.6 ~ 161.9MB였다.

**읽는 법**

- `stat.kernel` 등은 MB로 내림해서 0이다. 작다는 뜻이지 없다는 뜻이 아니다.
- `Class` 예약 1025MB는 압축 클래스 포인터용으로 **예약만** 한 주소 공간이다. 커밋은 5.8MB다. 예약은 메모리를 쓰지 않는다(concept 2-4 · 7절).
- "1GB 파일을 쓴 뒤"의 anon · file은 바이트다. `oom_kill`은 `memory.events`의 값이다.
- 이 실행의 출력에는 `Shared class space`(CDS) 줄이 없다. 그 줄만 끝에 `readonly=0KB`가 더 붙어서 `CtrLab`의 정규식이 놓쳤다(측정 뒤에 고쳤다). `Total`에는 들어 있고, `Total` − 나머지 범주 = 12.8MB가 6번 모두 같았다. 손으로 본 값도 같다(11절).

## 6. offheap — 힙은 멀쩡한데 죽는다

```bash
./gradlew -q ctrLab -Pscenario=offheap
```

조건 3개 × 3회, 약 0.2분. 출력(1라운드, 마지막 줄 일부):

```text
direct 상한 1g  HELD mb=480 cur=505 rss=525 heapUsedMb=1          137  true
스레드 2000개   THREADS n=2000 curBeforeMb=17 curAfterMb=76
                perThreadKb=30 rss=38->96                           0 false
direct 기본     JAVA_OOM held=123 cur=144 msg=Cannot reserve 1048576
                bytes of direct buffer memory (allocated: 128983040,
                limit: 129761280)                                   1 false
```

(긴 줄은 줄을 바꿔 실었다.) 끝의 두 열은 종료 코드와 `OOMKilled`다. 3라운드 모두 같은 줄이 나왔다(direct 1g만 `cur` 504 ~ 505).

## 7. touch — 예약과 실제로 쓴 것

```bash
./gradlew -q ctrLab -Pscenario=touch
```

조건 5개 × 3회. 이 노트는 처음 4개 조건으로 돌리고(약 0.6분), 뒤에 `500m + PreTouch`를 더해 480 · 500만 다시 돌렸다(약 0.2분, 0절의 옵션 예). 출력(열 일부):

```text
조건             cur  rss heapCommittedMb heapMaxMb   종료 OOMKilled
기본              17   37               7       123      0 false
Xms=Xmx 400m      18   38             386       386      0 false
400m + PreTouch  424  445             386       386      0 false
480m + PreTouch  505  525             464       464      0 false
500m + PreTouch  (출력 없음)                           137 true
```

실제 출력은 `IDLE cur=… rss=… anonMb=… heapCommittedMb=… heapMaxMb=…` 한 줄이다. `500m + PreTouch`는 2초를 기다리기 전에 죽어서 줄이 없다.

## 8. burst — 쿼터의 절벽

```bash
./gradlew -q ctrLab -Pscenario=burst
```

조건 3개 × 일 3개 × 3라운드, **약 21분**. 출력(1라운드, 순서는 섞여 나온다):

```text
조건                  일   CPU ms   p50   p90  최대 막힘/회 막힌 ms/회
쿼터 2 (주기 100ms)  2x40    81.7  40.4  41.1  43.2   0.00       0.0
쿼터 2 (주기 100ms)  8x20   162.4  33.6  38.3  40.6   0.00       0.0
쿼터 2 (주기 10ms)   2x40    81.7  40.5  41.4  43.4   0.14       0.1
쿼터 2 (주기 10ms)   8x30   243.1 119.3 123.7 130.4  11.32     396.7
cpuset 0,2           8x20   161.8  82.2  84.5  86.8   0.00       0.0
cpuset 0,2           8x30   242.0 121.3 124.5 129.2   0.00       0.0
cpuset 0,2           2x40    81.5  41.0  44.6  51.4   0.00       0.0
쿼터 2 (주기 100ms)  8x30   242.7  80.6 112.6 119.7   0.79     124.6
쿼터 2 (주기 10ms)   8x20   162.9  79.7  82.7 146.1   7.51     237.3
```

**읽는 법**

- `CPU ms`는 폭주 하나에 컨테이너가 쓴 CPU 시간(`cpu.stat`의 `usage_usec` 증가분 ÷ 폭주 수)이다. 일(k × w)보다 약 1.5 ~ 3ms 많은 것은 측정 스레드 · JVM 자신의 몫이다.
- `막힌 ms/회`는 `throttled_usec` 증가분 ÷ 폭주 수다. CPU마다 막힌 시간을 더한 값이라 벽시계(p50)보다 클 수 있다(주기 10ms `8x30`: p50 119ms, 막힌 397ms).
- `주기 10ms 8x20`의 최대 146.1ms는 3라운드 중 이 한 번만 컸다(다른 두 번 85.1 · 88.8ms). 원인은 가르지 않았다.

## 9. gc — CPU 1개에서의 GC

```bash
./gradlew -q ctrLab -Pscenario=gc -Pargs='--ct.gb=16'
```

조건 5개 × 5회, 약 2.4분. 출력(1라운드):

```text
조건                  벽시계 s   CPU s  멈춤 수  멈춤 합 ms  멈춤 최대  막힌 ms
G1 + AP=8                 8.87    8.83      326        5658       97.6    14514
Serial · cpuset 1개       2.76    2.77      271        1663       62.8        0
Serial (기본)             2.82    2.79      271        1672       60.6       38
G1 · cpuset 1개           5.36    5.36      287        2756       51.2        0
G1                        5.32    5.29      309        3461       67.7      538
```

(이 표는 80칸이 넘지 않아 그대로 실었다.) 이 노트의 가장 큰 해석(GC 스레드 8개가 쿼터에서 느린 이유)은 검토 뒤 14절의 확인 실험으로 갈랐다.

**읽는 법**

- `AP=8`은 `-XX:ActiveProcessorCount=8`(JVM이 보는 CPU 수를 8로 덮어씀)이다. G1 줄은 모두 `-XX:+UseG1GC`로 고른 것이다(CPU 1개면 기본은 Serial).
- `CPU s`는 프로세스 CPU 시간이다. 벽시계와 거의 같은 것은 CPU 1개 몫을 꽉 채워 썼다는 뜻이다.
- `--ct.gb`를 주지 않으면 4GB라 1 ~ 2초에 끝나고, JIT가 데워지는 시간이 크게 섞인다. 그래서 16GB로 돌렸다.
- gc는 두 번 돌렸다. 첫 실행(18:40)은 `-Xlog:gc`를 표준 출력으로 내서 결과 줄 두 개가 GC 로그와 섞여 깨졌다. GC 로그를 파일로 돌린 뒤 다시 돌린 것(19:16)이 위 표다. 두 실행의 Serial (기본)은 2.90 ~ 2.96초와 2.82 ~ 2.87초로, 실행 사이에 약 3% 차이가 났다.

## 10. startup — CPU 수와 시작 시간

```bash
./gradlew -q ctrLab -Pscenario=startup
```

앱 2개 × 쿼터 4개 × 6라운드, **약 11.5분**. 출력(2라운드, 순서는 섞여 나온다):

```text
앱       CPU  회  Started s  JVM 뜬 뒤 s   막힘  막힌 ms
ctr        1   2      5.684        6.271     65     7451
ctr        2   2      2.661        2.952     27     1071
demo       2   2       7.51        8.187     72     2476
ctr        4   2      2.096        2.381      0        0
demo       4   2      6.482        7.018      3       29
demo       1   2     16.206       17.599    177    21083
demo     0.5   2     43.698        47.31    479    85015
ctr      0.5   2     14.899       16.436    171    29031
```

**읽는 법**

- `ctr`은 `CtrApp`, `demo`는 레포 앱이다. `JVM 뜬 뒤 s`는 `Started` 줄의 `process running for` 값이다.
- `막힘` · `막힌 ms`는 `Started` 줄을 본 직후에 읽은 `cpu.stat`이다. 컨테이너가 뜬 뒤 누적이다.
- 1라운드는 버리라고 표에 적었지만, 이 실행에서는 1라운드도 다른 라운드와 차이가 없었다(예: demo 0.5 → 44.70초, 2 ~ 6라운드 43.50 ~ 44.30초).

## 11. 손으로 확인하기

`CtrLab` 없이도 같은 값을 볼 수 있다.

**JVM이 본 값** — 리눅스에서만 나오는 `-XshowSettings:system`:

```bash
docker run --rm --cpus=2 -m 2g --memory-swap 2g eclipse-temurin:21-jdk \
  java -XshowSettings:system -version
```

```text
Operating System Metrics:
    Provider: cgroupv2
    Effective CPU Count: 2
    CPU Period: 100000us
    CPU Quota: 200000us
    CPU Shares: -1
    …
    Memory Limit: 2.00G
    Memory Soft Limit: 0.00K
    Memory & Swap Limit: 2.00G
```

**하이퍼스레드 짝** — 어느 CPU끼리 한 코어인가:

```bash
docker run --rm eclipse-temurin:21-jdk \
  cat /sys/devices/system/cpu/cpu0/topology/thread_siblings_list
```

이 VM은 `0-1`이었다(2 → `2-3`, 4 → `4-5`, 6 → `6-7`). JVM도 이 VM을 하이퍼스레드로 읽는다. `jcmd <pid> VM.info`의 `CPU:` 줄(앞부분):

```text
CPU: total 8 (initial active 8) (4 cores per cpu, 2 threads per core)
```

다만 14절의 확인 실험에서 `0,1`과 `0,2`는 같은 속도였다. VM의 짝 정보가 맥의 물리 배치를 보장하지는 않는다.

**VM 자체** — 커널 버전 · 메모리 · 스왑 · 커널 시작 옵션:

```bash
docker run --rm eclipse-temurin:21-jdk sh -c \
  'uname -r; grep -E "MemTotal|SwapTotal" /proc/meminfo; cat /proc/cmdline'
```

```text
7.0.14-orbstack-…
MemTotal:        4081988 kB
SwapTotal:       5130556 kB
… cgroup.memory=nokmem,nosocket … isolcpus=7 …
```

`cgroup.memory=nokmem,nosocket`은 커널 메모리(커널 스택 · 소켓 버퍼 등)를 cgroup에 매기지 않는다는 뜻이고, `isolcpus=7`은 CPU 7을 보통의 스케줄에서 뺀다는 뜻이다(concept 2-6절).

**3-2절 확인** — CPU 3개로 덮어도 G1인가:

```bash
docker run --rm -m 2g --memory-swap 2g eclipse-temurin:21-jdk \
  java -XX:ActiveProcessorCount=3 -XX:+PrintFlagsFinal -version \
  | grep -E ' (UseG1GC|UseSerialGC) '
```

`UseG1GC = true`면 하이퍼스레드 조건이 쓰이지 않은 것이다.

**NMT 전체 출력** — oom · native와 같은 앱을 손으로 띄울 때는 `ctr-lab:local` 이미지(한 번 `ctrLab`을 돌리면 생긴다)를 쓴다.

```bash
docker run -d --name ctr-lab-hand -m 768m --memory-swap 768m \
  ctr-lab:local java -XX:NativeMemoryTracking=summary \
  -cp '/app/classes:/app/lib/*' com.example.demo.notes.ctr.app.CtrApp
docker exec ctr-lab-hand jcmd -J-Xmx16m 1 VM.native_memory summary
docker rm -f ctr-lab-hand
```

이렇게 손으로 본 출력에는 `CtrLab`이 놓친 CDS 줄이 있었다(앞부분, 1회).

```text
Total: reserved=1651203KB, committed=146767KB
-                 Java Heap (reserved=196608KB, committed=38332KB)
-        Shared class space (reserved=16384KB, committed=12924KB, …)
```

## 12. 문제 해결

| 증상                                                       | 원인과 대처                                                                                                                          |
| ---------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------ |
| `스왑이 꺼지지 않았다: memory.swap.max=…`                  | 스왑 제한을 지원하지 않는 커널이거나 Docker 설정이다. concept의 수치(4 · 5 · 6 · 7절)는 스왑이 꺼진 상태를 전제로 한다               |
| `기다린 줄이 안 나왔다: READY`                             | 앱이 90초 안에 뜨지 않았다. `docker logs ctr-lab-oom`으로 원인을 본다. 메모리 제한이 너무 작으면 시작 중에 죽는다                    |
| 조건 이름으로 고른 `--ct.arms`가 아무것도 안 돌린다        | 이름의 공백을 `_`로 썼는지 본다. `-Pargs`는 공백으로 쪼개진다                                                                        |
| 셸 변수에 명령을 담아 돌렸더니 `no such file or directory` | zsh는 따옴표 없는 변수를 공백으로 쪼개지 않는다. 함수로 감싸거나 명령을 그대로 쓴다(이 노트를 만들며 겪었다, [review.md](review.md)) |
| 남은 `ctr-lab-*` 컨테이너                                  | `docker ps -a --filter name=^ctr-lab-`로 보고 `docker rm -f <이름>`. 다음 `ctrLab` 실행도 시작할 때 지운다                           |
| burst · gc · startup 값이 크게 다르다                      | 같은 맥에서 다른 프로그램이 CPU를 쓰는지 본다. OrbStack VM의 CPU 수가 8이 아니면 쿼터 조건의 값이 달라진다                           |

## 13. 걸린 시간 · 정리

| 시나리오          | 이 맥에서 걸린 시간 |
| ----------------- | ------------------- |
| see               | 0.4분               |
| watch             | 0.4분               |
| oom               | 2.0분               |
| native            | 1.5분               |
| offheap           | 0.2분               |
| touch (5조건)     | 0.6분 + 확인 0.2분  |
| burst             | 21.0분              |
| gc (`--ct.gb=16`) | 2.4분               |
| startup           | 11.5분              |
| 14절 확인 실험    | 약 18분             |

9절까지 모두 합쳐 약 40분이다(이미지 만들기 · Gradle 시작은 시나리오마다 몇 초씩 더 든다).

**정리** — 실험이 끝나면 `ctr-lab-*` 컨테이너는 남지 않는다. 만든 이미지 `ctr-lab:local`(약 500MB)과 받은 이미지는 남는다. 필요 없으면 지운다.

```bash
docker image rm ctr-lab:local
```

```bash
docker image rm eclipse-temurin:21-jdk
```

## 14. 검토 뒤 확인 실험

3인 검토의 지적 중 결론을 바꿀 수 있는 것을 2026-12-15 20시 40분 ~ 58분에 한 번에 확인했다(약 18분). `CtrLab`의 시나리오가 아니라 손으로 쓴 셸 스크립트였다. 핵심 명령만 옮긴다. 결과와 해석은 concept 4-3 · 5-2 · 6 · 7 · 8-3 · 9 · 10절에 있다. `CP`는 `'/app/classes:/app/lib/*'`, 패키지는 `com.example.demo.notes.ctr`를 줄여 `…ctr`로 적었다.

**GC 스레드가 원인인가** (concept 9절, 각 3회):

```bash
docker run --rm -m 512m --memory-swap 512m --cpuset-cpus=2 ctr-lab:local \
  java -Xmx256m -XX:+UseG1GC -XX:ActiveProcessorCount=8 \
  -cp '/app/classes:/app/lib/*' com.example.demo.notes.ctr.box.GcWork 16 100
```

`--cpuset-cpus=2`를 `--cpus=1`로, `ActiveProcessorCount=8`을 `ParallelGCThreads=8`로 바꿔 같은 일을 돌렸다. 마지막 두 인자(16 · 100)를 16 · 10으로 바꾸면 살아 있는 데이터 10MB, `-m 1g -Xmx768m`이면 큰 힙이다. 결과(1회분, 줄 일부):

```text
G1+AP8 cpuset2   wallS=5.74 cpuS=5.73 throttled=0
G1+PGC8 cpus1    wallS=8.69 cpuS=8.67 throttled=87 throttledMs=17150
Serial live10    wallS=2.30
G1 live10        wallS=1.89
```

**계산량을 고정한 폭주** (concept 8-3절) — `W.java`는 스레드 k개가 각자 같은 횟수의 정수 계산을 하는 폭주를 70번 되풀이하고, 앞 10번을 버린 벽시계를 요약한다. 맥에 아래 파일을 만들고 표준 입력으로 컨테이너에 넣는다(이미지 안에 파일을 만들지 않으려고).

```java
import java.util.*;

public class W {
  public static void main(String[] a) throws Exception {
    int k = Integer.parseInt(a[0]);
    long it = Long.parseLong(a[1]);
    int n = a.length > 2 ? Integer.parseInt(a[2]) : 60;
    double[] ms = new double[n];
    Random rnd = new Random(29);
    for (int r = 0; r < n + 10; r++) {
      Thread[] ts = new Thread[k];
      long t0 = System.nanoTime();
      for (int i = 0; i < k; i++) {
        ts[i] = new Thread(() -> {
          long x = 1;
          for (long j = 0; j < it; j++) {
            x ^= x << 13; x ^= x >>> 7; x ^= x << 17;
          }
          if (x == 42) System.out.print("");
        });
        ts[i].start();
      }
      for (Thread t : ts) t.join();
      if (r >= 10) ms[r - 10] = (System.nanoTime() - t0) / 1e6;
      Thread.sleep(300 + rnd.nextInt(100));
    }
    Arrays.sort(ms);
    System.out.printf("W k=%d it=%d p50=%.1f p90=%.1f max=%.1f%n",
        k, it, ms[n / 2], ms[(int) (n * 0.9)], ms[n - 1]);
  }
}
```

```bash
docker run --rm -i --cpus=2 eclipse-temurin:21-jdk \
  sh -c 'cat > /tmp/W.java; java /tmp/W.java 8 10000000 60' < W.java
```

```text
W k=8 it=10000000 p50=64.7 p90=100.6 max=110.4
```

`--cpus=2` 대신 `--cpuset-cpus=0,2`(p50 87.2), 스레드 2개로 `--cpuset-cpus=0,1` · `0,2`(둘 다 28.5)도 돌렸다.

**배경 일이 있을 때** (concept 8-3절):

```bash
docker run --rm -m 1g --memory-swap 1g --cpus=2 ctr-lab:local sh -c \
  "yes > /dev/null & java -cp '/app/classes:/app/lib/*' \
  com.example.demo.notes.ctr.box.Burst 8 20 100"
```

**OOM 경계 · G1** (concept 4-3절) — 4절처럼 `CtrApp`을 띄우고(`-XX:MaxRAMPercentage=80` 등), `READY`가 보이면 실패할 때까지 `/leak?mb=8`을 부른다. G1 75%는 그 뒤 30초 동안 `/ping` · `/actuator/health`를 15초 제한으로 불렀다. 둘 다 응답이 없었다.

**힙 밖 내역** (concept 5-2절) — 5절처럼 띄우고 `/ping` 3,000번 뒤:

```bash
docker exec <이름> sh -c 'grep -E "^(VmRSS|RssAnon|RssFile)" /proc/1/status'
```

`docker run`에 `-e MALLOC_ARENA_MAX=2`를 더한 것과 비교했다.

**시작의 CPU 시간** (concept 10절) — 레포 앱을 `--cpus=0.5`로 띄우고, 로그에 `Started`가 보이면 바로 읽는다.

```bash
docker exec <이름> cat /sys/fs/cgroup/cpu.stat
```

C1만 쓰는 조건은 `java -XX:TieredStopAtLevel=1 -jar /app/demo.jar`다. 결과(1회분, 줄 일부):

```text
0.5     Started 42.322s (running for 46.646)  usage_usec 23763121
1       Started 16.802s (running for 18.32)   usage_usec 18782565
0.5 C1  Started 19.297s (running for 21.156)  usage_usec 10844463
```
