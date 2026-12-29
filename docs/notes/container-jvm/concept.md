# 컨테이너 안의 JVM — 메모리 · GC · CPU 제한

컨테이너에 `-m 512m --cpus=2`를 주면, 그 안의 JVM은 "나는 메모리 512MB, CPU 2개짜리 기계에 있다"고 믿고 크기를 정한다. 힙을 얼마로 잡을지, GC(쓰레기 수거, 안 쓰는 객체를 치우는 일)를 무엇으로 할지, GC · JIT(자주 도는 코드를 실행 중에 기계어로 번역하는 컴파일러) · 공용 풀 스레드를 몇 개 둘지가 모두 이 두 숫자에서 나온다. 그리고 제한을 넘으면 두 가지 다른 방식으로 죽는다. 자바가 `OutOfMemoryError`를 던지거나, 커널이 아무 말 없이 프로세스를 죽인다(종료 코드 137 = 128 + 9, 9번 신호 SIGKILL로 죽었다는 뜻. [Bash 매뉴얼 Exit Status](https://www.gnu.org/software/bash/manual/html_node/Exit-Status.html) · [man 7 signal](https://man7.org/linux/man-pages/man7/signal.7.html)).

이 노트는 그 값들을 잰다. 다루는 질문은 여덟 가지다(1절은 읽기 전에 찍어 보는 질문, 2절은 기초, 11 · 12절은 할 수 있다와 복습용 정리).

- **3절 JVM이 보는 것** — 제한을 주면 힙 · GC · 스레드 수가 어떻게 정해지나. 실행 중에 바꾸면?
- **4절 두 가지 죽음** — 같은 누수 앱이 언제는 자바 OOM(`OutOfMemoryError`, OOM = Out Of Memory)으로, 언제는 137로 끝나나.
- **5절 힙 밖 메모리** — 힙 말고 무엇이 메모리를 쓰나. 파일을 쓰면 제한에 잡히나.
- **6절 힙은 멀쩡한데 죽는다** — direct 버퍼와 스레드 스택은 `-Xmx` 밖이다.
- **7절 예약과 실제로 쓴 것** — `-Xms=-Xmx`면 시작부터 메모리를 다 차지하나.
- **8절 쿼터의 절벽** — `--cpus=2`와 "CPU 2개"는 같은가.
- **9절 CPU 1개에서의 GC** — JVM이 Serial GC(한 스레드가 앱을 멈추고 치우는 GC)를 고르는 대로 두는 게 나은가.
- **10절 CPU 수와 시작 시간** — CPU 0.5개면 Spring Boot가 몇 초에 뜨나.

이 노트를 위해 받은 것은 Docker 이미지 `eclipse-temurin:21-jdk` 하나다. 앱은 맥에서 빌드해 그 이미지에 복사해 넣었다.

예제는 절마다 다른 작은 프로그램이다. 실험마다 컨테이너를 새로 띄우고 그 안에서 하나를 돌린다. JVM이 본 값을 한 줄로 찍는 `Probe`(3절), web + actuator만 있는 작은 Spring Boot 앱 `CtrApp`(4 · 5 · 10절), 메모리를 일부러 쓰는 `Hog`(6 · 7절), CPU를 몰아 쓰는 폭주를 되풀이하는 `Burst`(8절), 정해진 양을 할당하는 `GcWork`(9절)다. 10절에서는 레포 앱(`DemoApplication`)도 띄운다.

> **먼저 읽으면 좋은 것**
>
> - [02. 운영체제 6 · 7절](../basics/02-os.md#6-가상-메모리--vsz와-rss-중-무엇이-실제-사용량일까) — 가상 메모리 · RSS · 스왑 · 페이지 캐시. 5 · 7절이 이 위에 서 있다 (**가장 중요**)
> - [03. JVM 4 · 6절](../basics/03-jvm.md#4-jvm-메모리-구조--힙--스택--그-밖) — 힙 · 스택 · 메타스페이스와 GC 종류
> - [배포 생명주기 노트 2-2 · 2-5절](../deploy/concept.md#2-2-신호--sigterm과-sigkill) — 종료 코드 137(SIGKILL)과 시작 시간. 4 · 10절에서 다시 만난다
> - (심화, 선택) [1BRC 노트](../one-billion-rows/concept.md) — JIT · GC · 스레드 수에 따른 확장. 9 · 10절의 배경. 안 읽어도 [basics 03 JVM](../basics/03-jvm.md)이면 따라올 수 있다
> - [스레드 모델 노트](../thread-model/concept.md) — Tomcat 스레드 풀과 가상 스레드. 3절의 "스레드 수가 CPU 수에서 나온다"와 이어진다
> - 용어가 막히면 [용어집](../basics/glossary.md#컨테이너-jvm)

**실험 환경** (측정일 2026-12-15)

- MacBook Pro 2018 — Intel i5-8259U(4코어 8스레드), RAM 8GB, macOS 15.8.3, 전원 연결
- Docker는 OrbStack이다. 맥 위에 리눅스 VM 하나를 띄우고 그 안에서 컨테이너를 돌린다. VM은 CPU 8개(하이퍼스레드 포함) · 메모리 3.9GB · 스왑 4.9GB · 리눅스 커널 7.0 · cgroup v2(커널이 프로세스 묶음마다 자원 몫을 정하는 장치, 2-1절)다
- 이미지 `eclipse-temurin:21-jdk` — JDK 21.0.13.1 (Temurin, Ubuntu 기반) · Spring Boot 3.5.15
- 실험마다 컨테이너를 새로 띄운다. 반복 횟수는 표마다 적었다. 장치와 함정은 [2-6절 실험 장치와 함정](#2-6-실험-장치와-함정)에 모았다

## 목차

- [1. 먼저 찍어 보기](#1-먼저-찍어-보기)
- [2. 기초 — 컨테이너 제한과 JVM](#2-기초--컨테이너-제한과-jvm)
  - [2-1. 컨테이너는 "작은 기계"가 아니다](#2-1-컨테이너는-작은-기계가-아니다)
  - [2-2. JVM은 시작할 때 몫을 읽고 크기를 정한다](#2-2-jvm은-시작할-때-몫을-읽고-크기를-정한다)
  - [2-3. 두 가지 OOM](#2-3-두-가지-oom)
  - [2-4. 힙 밖 메모리](#2-4-힙-밖-메모리)
  - [2-5. 쿠버네티스의 requests · limits는 무엇이 되나](#2-5-쿠버네티스의-requests--limits는-무엇이-되나)
  - [2-6. 실험 장치와 함정](#2-6-실험-장치와-함정)
- [3. JVM이 보는 것](#3-jvm이-보는-것)
  - [3-1. 제한마다 정해진 값](#3-1-제한마다-정해진-값)
  - [3-2. 하이퍼스레드 조건은 쓰이지 않는다](#3-2-하이퍼스레드-조건은-쓰이지-않는다)
  - [3-3. 실행 중에 제한을 바꾸면](#3-3-실행-중에-제한을-바꾸면)
- [4. 두 가지 죽음 — 자바 OOM과 137](#4-두-가지-죽음--자바-oom과-137)
  - [4-1. 실험](#4-1-실험)
  - [4-2. 읽는 법](#4-2-읽는-법)
  - [4-3. 확인 실험 — 경계와 G1](#4-3-확인-실험--경계와-g1)
- [5. 힙 밖 메모리는 어디로 가나](#5-힙-밖-메모리는-어디로-가나)
  - [5-1. 실험](#5-1-실험)
  - [5-2. 읽는 법](#5-2-읽는-법)
  - [5-3. 파일을 쓰면 제한에 잡히나](#5-3-파일을-쓰면-제한에-잡히나)
- [6. 힙은 멀쩡한데 죽는다](#6-힙은-멀쩡한데-죽는다)
- [7. 예약과 실제로 쓴 것](#7-예약과-실제로-쓴-것)
- [8. 쿼터의 절벽](#8-쿼터의-절벽)
  - [8-1. 실험](#8-1-실험)
  - [8-2. 읽는 법](#8-2-읽는-법)
  - [8-3. 확인 실험 — 계산량을 고정하면 · 배경 일이 있으면](#8-3-확인-실험--계산량을-고정하면--배경-일이-있으면)
- [9. CPU 1개에서의 GC](#9-cpu-1개에서의-gc)
- [10. CPU 수와 시작 시간](#10-cpu-수와-시작-시간)
- [11. 할 수 있다 · PR에서 물어볼 것](#11-할-수-있다--pr에서-물어볼-것)
- [12. 핵심 정리 (복습용)](#12-핵심-정리-복습용)
- [지금은 건너뛰어도 되는 것](#지금은-건너뛰어도-되는-것)
- [이 노트가 재지 못한 것](#이-노트가-재지-못한-것)
- [더 보기](#더-보기)

## 1. 먼저 찍어 보기

읽기 전에 아래 열세 질문에 답을 적는다. 숫자는 보기에서 고르거나 "몇 배쯤"으로 어림해도 된다. 맞혀야 하는 게 아니라, 틀린 곳이 이 노트에서 가장 오래 남는 곳이다. 답은 괄호 안의 절에서 하나씩 나오고, [12절](#12-핵심-정리-복습용)에서 한 번에 맞춰 본다.

처음 보는 용어(cgroup, 쿼터, 스로틀링, 커밋, NMT 등)는 [2절](#2-기초--컨테이너-제한과-jvm)과 [용어집](../basics/glossary.md#컨테이너-jvm)에 있다. 다만 2절은 1 ~ 4번의 규칙을 말해 버리니, 모르는 말이 있어도 짐작으로 먼저 적고 나서 읽는다.

**제한을 주면 JVM은**

1. `docker run -m 512m --cpus=2`로 띄운 JVM의 최대 힙은? (가) 약 128MB (나) 약 384MB (다) 512MB 거의 전부. `-m 256m`이면 그 절반일까? ([3-1절](#3-1-제한마다-정해진-값))
2. `-m 1g --cpus=4` 컨테이너에서 JVM이 고르는 GC는 Serial일까 G1일까? 메모리가 넉넉한 `-m 2g --cpus=1`이면? ([2-2](#2-2-jvm은-시작할-때-몫을-읽고-크기를-정한다) · [3-1절](#3-1-제한마다-정해진-값))
3. `--cpus=1.5`를 주면 JVM이 보는 CPU 수는 1일까 2일까? 쿠버네티스에서 CPU `requests`만 주고 `limits`를 안 주면, JVM의 GC 스레드 · 공용 풀 크기는 무엇을 따라갈까? ([3-1절](#3-1-제한마다-정해진-값))
4. 실행 중에 `docker update`로 CPU를 4개에서 1개로 줄이면, `Runtime.availableProcessors()`와 공용 풀 크기는 각각 바뀔까? ([3-3절](#3-3-실행-중에-제한을-바꾸면))

**메모리가 모자라면**

5. 512MB 컨테이너에서 메모리가 새는 웹 앱을 `MaxRAMPercentage` 25%(기본값)와 90%로 돌리면 각각 어떻게 끝날까? 자바 OOM이 나면 프로세스는 살아 있을까? 살아 있다면 `/actuator/health`(Spring Boot actuator가 주는 헬스 체크 주소)는 200일까? ([4절](#4-두-가지-죽음--자바-oom과-137))
6. 5번의 90%를 `--memory-swap` 없이(Docker 기본값) 돌리면 결말이 같을까? ([4-2절](#4-2-읽는-법))
7. web + actuator만 있는 작은 Spring Boot 앱이 힙 밖에 쓰는 메모리는 힙 사용량(약 35MB)보다 작을까, 클까? GC를 Serial에서 G1으로 바꾸면 힙 밖이 늘까, 줄까? ([5절](#5-힙-밖-메모리는-어디로-가나))
8. 768MB 컨테이너 안에서 1GB 파일을 쓰면 `memory.current`(이 컨테이너가 지금 쓰는 메모리)는 어떻게 될까? 컨테이너는 죽을까? ([5-3절](#5-3-파일을-쓰면-제한에-잡히나))
9. 최대 힙 128MB인 512MB 컨테이너에서 `-XX:MaxDirectMemorySize=1g`로 direct 버퍼를 계속 붙잡으면? 스레드 2,000개(스택 예약 합계 2GB)를 만들면? ([6절](#6-힙은-멀쩡한데-죽는다))
10. `-Xms400m -Xmx400m`으로 띄운 직후, `memory.current`는 400MB 근처일까, 수십 MB일까? ([7절](#7-예약과-실제로-쓴-것))

**CPU 제한을 주면**

11. 스레드 8개가 각자 CPU 시간 20ms씩 쓰는 일을 `--cpus=2`(쿼터)와 `--cpuset-cpus=0,2`(CPU 두 개에 묶기)에서 돌리면 어느 쪽이 빨리 끝날까? 일을 1.5배(각자 30ms)로 늘리면 `--cpus=2`의 p90(느린 쪽 10%가 시작되는 값)은? (가) 1.5배쯤 (나) 3배쯤 (다) 거의 그대로 ([8절](#8-쿼터의-절벽))
12. CPU 1개 쿼터에서 할당이 많은 일을 Serial과 G1으로 돌리면 어느 쪽이 빨리 끝날까? G1에 `-XX:ActiveProcessorCount=8`(JVM이 보는 CPU 수를 8로 덮기)을 더하면 빨라질까? ([9절](#9-cpu-1개에서의-gc))
13. CPU 1개 쿼터에서 17초에 뜨는 Spring Boot 앱이 `--cpus=0.5`면? (가) 17초쯤 (나) 2배인 34초쯤 (다) 2배보다 더 ([10절](#10-cpu-수와-시작-시간))

## 2. 기초 — 컨테이너 제한과 JVM

### 2-1. 컨테이너는 "작은 기계"가 아니다

컨테이너는 가상 머신이 아니다. 리눅스 커널 하나(맥에서는 Docker가 띄운 리눅스 VM의 커널)를 여러 프로세스가 같이 쓰고, 커널이 프로세스 묶음마다 **몫**을 정해 준다. 이 묶음을 **cgroup**(control group)이라고 부른다([커널 문서 Control Group v2](https://docs.kernel.org/admin-guide/cgroup-v2.html#introduction)). `docker run -m 512m --cpus=2`는 새 cgroup을 만들고 거기에 두 가지 상한을 적는 명령이다.

CPU 상한은 "주기(기본 100ms)마다 CPU 시간 몇 ms까지"라는 **쿼터**로 적는다. `--cpus=2`는 "100ms마다 200ms"다([Docker 문서 "Configure the default CFS scheduler"](https://docs.docker.com/engine/containers/resource_constraints/#configure-the-default-cfs-scheduler), 아래에서 자세히).

컨테이너 안에서 `/sys/fs/cgroup`을 열면 자기 cgroup의 파일이 보인다. 이 노트가 읽는 파일은 이것들이다(뜻은 커널 문서의 [Memory](https://docs.kernel.org/admin-guide/cgroup-v2.html#memory-interface-files) · [CPU](https://docs.kernel.org/admin-guide/cgroup-v2.html#cpu-interface-files) 인터페이스 파일 절).

| 파일                    | 뜻                                                                    | `-m 512m --cpus=2`일 때                                                |
| ----------------------- | --------------------------------------------------------------------- | ---------------------------------------------------------------------- |
| `memory.max`            | 메모리 상한 (바이트)                                                  | `536870912`                                                            |
| `memory.current`        | 지금 이 cgroup이 쓰는 메모리                                          | 프로세스 메모리 + 페이지 캐시                                          |
| `memory.stat`           | 그 내역. `anon`(프로세스가 직접 쓴 것), `file`(페이지 캐시) 등        |                                                                        |
| `memory.events`         | 사건 횟수. `oom_kill`이 커널이 죽인 횟수다                            |                                                                        |
| `memory.swap.max`       | 스왑 상한. 0이면 스왑을 못 쓴다                                       | `--memory-swap`(메모리 + 스왑 합계 상한)을 안 주면 `536870912` (2-6절) |
| `cpu.max`               | CPU 쿼터. "주기마다 이만큼 쓸 수 있다"                                | `200000 100000` (µs: 주기 100ms마다 200ms)                             |
| `cpu.stat`              | `nr_throttled`(쿼터를 다 써서 멈춘 횟수), `throttled_usec`(멈춘 시간) |                                                                        |
| `cpuset.cpus.effective` | 쓸 수 있는 CPU 번호 목록                                              | `0-7` (`--cpuset-cpus`를 주면 줄어든다)                                |
| `cpu.weight`            | 다툴 때의 몫 (상한이 아니다)                                          | `--cpu-shares`로 바뀐다                                                |

**CPU는 두 가지 방식으로 제한한다.**

- **쿼터 (`--cpus=2`)** — `cpu.max`에 "100ms(주기)마다 CPU 시간 200ms까지"라고 적는다. 어느 CPU에서 돌든 상관없고, 8개 CPU에 흩어져 동시에 돌아도 된다. 대신 한 주기의 200ms를 다 쓰면 **그 주기가 끝날 때까지 모든 스레드가 멈춘다**. 이것을 스로틀링(throttling)이라고 한다([커널 문서 CFS Bandwidth Control](https://docs.kernel.org/scheduler/sched-bwc.html)). [8절 쿼터의 절벽](#8-쿼터의-절벽)의 주제다.
- **cpuset (`--cpuset-cpus=0,2`)** — "0번과 2번 CPU에서만 돌아라"다. 시간 제한은 없다. 그 두 CPU를 다른 프로세스와 나눠 쓸 수는 있다.

**메모리는 하나다.** `memory.current`가 `memory.max`를 넘으려 하면 커널은 먼저 버릴 수 있는 것(페이지 캐시)을 버린다. 그래도 모자라면 cgroup 안의 프로세스 하나를 **SIGKILL로 죽인다**(OOM kill, 커널 문서의 [`memory.max`](https://docs.kernel.org/admin-guide/cgroup-v2.html#memory-interface-files)). 자바는 이 신호를 받을 기회가 없다. 그래서 스택 트레이스도, 로그 한 줄도 없이 종료 코드 137(128 + 9)로 끝난다.

### 2-2. JVM은 시작할 때 몫을 읽고 크기를 정한다

JDK 10부터([JDK 10 릴리스 노트](https://www.oracle.com/java/technologies/javase/10-relnote-issues.html). [8u191](https://www.oracle.com/java/technologies/javase/8u191-relnotes.html)에도 백포트, 즉 옛 버전의 업데이트에도 넣어 줬다) JVM은 컨테이너 안에 있다는 것을 안다(`-XX:+UseContainerSupport`, 기본 켜짐([JDK 21 `java` 명령 문서](https://docs.oracle.com/en/java/javase/21/docs/specs/man/java.html#advanced-runtime-options-for-java)). `-XX:+이름`은 켜기, `-XX:-이름`은 끄기, `-XX:이름=값`은 값 주기다). 시작할 때 cgroup 파일을 읽어 "이 기계의 메모리"와 "CPU 수"를 정하고, 이것으로 나머지를 정한다. 이것을 **인체공학**(ergonomics)이라고 부른다. JDK 21의 규칙은 이렇다(jdk21u 소스로 확인).

- **CPU 수** = min(호스트 CPU 수, cpuset의 CPU 수, ⌈쿼터 ÷ 주기⌉). `--cpus=1.5`는 2로 올림한다. `--cpu-shares`(`cpu.weight`)는 보지 않는다([JDK 19 릴리스 노트](https://www.oracle.com/java/technologies/javase/19-relnote-issues.html)의 JDK-8281181. 17 · 11 업데이트에도 백포트됐다).
- **최대 힙** = 메모리의 25%(`MaxRAMPercentage`). 단, 메모리가 작으면 바뀐다. JVM에는 "기본 최대 힙" 값(약 125MB)이 따로 있고, 이것과 비교한다([JDK 21 `java` 명령 문서](https://docs.oracle.com/en/java/javase/21/docs/specs/man/java.html#advanced-garbage-collection-options-for-java)의 `MaxRAMPercentage` · `MinRAMPercentage`).

  | 메모리         | 최대 힙                                   | 예 (3-1절)                 |
  | -------------- | ----------------------------------------- | -------------------------- |
  | 약 250MB 아래  | 50% (`MinRAMPercentage`)                  | —                          |
  | 약 250 ~ 500MB | 약 125MB로 고정 (정렬되어 126MB로 보인다) | 256MB → 126MB              |
  | 약 500MB 위    | 25%                                       | 512MB → 128MB, 1GB → 256MB |

- **GC** — "서버급 기계"면 G1, 아니면 Serial이다. 서버급은 **CPU 2개 이상이고 메모리가 1792MB(2GB − 256MB) 이상**인 기계다([GC 튜닝 가이드 2장 Ergonomics](https://docs.oracle.com/en/java/javase/21/gctuning/ergonomics1.html), [`os::is_server_class_machine()`](https://github.com/openjdk/jdk21u-dev/blob/jdk-21.0.13.1-ga/src/hotspot/share/runtime/os.cpp#L1895-L1925)). 그러니 `-m 1g` 컨테이너는 CPU가 몇 개든 Serial GC로 돈다.
- **스레드 수** — CPU 수에서 나오는 스레드는 이렇다(동시 GC는 `java` 문서의 `ConcGCThreads`, 캐리어는 [JEP 444](https://openjdk.org/jeps/444)).

  | 스레드                                | 하는 일                                     | CPU 수와의 관계                   |
  | ------------------------------------- | ------------------------------------------- | --------------------------------- |
  | 병렬 GC 스레드 (G1)                   | 앱을 멈추고 여럿이 나눠 치운다              | CPU 수 (8개까지는 그대로)         |
  | 동시 GC 스레드 (G1)                   | 앱과 함께 돌며 살아 있는 객체를 표시한다    | 병렬의 약 4분의 1                 |
  | JIT 컴파일러 스레드                   | 뜨거운 메서드를 기계어로 번역한다           | CPU 1 · 2개 → 2, 4개 → 3, 8개 → 4 |
  | 공용 풀 (`ForkJoinPool.commonPool()`) | 병렬 스트림 · `CompletableFuture`의 기본 풀 | CPU 수 − 1                        |
  | 캐리어 스레드                         | 가상 스레드를 태워 돌린다                   | CPU 수                            |

  Serial GC는 GC 스레드가 따로 없다(앱 스레드를 멈추고 한 스레드가 치운다).

**한 번 정한 크기는 바뀌지 않는다.** [`Runtime.availableProcessors()`](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/Runtime.html#availableProcessors%28%29)는 실행 중에도 cgroup을 다시 읽지만(약 20ms마다 캐시를 새로 고친다, [`cgroupSubsystem_linux.cpp`](https://github.com/openjdk/jdk21u-dev/blob/jdk-21.0.13.1-ga/src/hotspot/os/linux/cgroupSubsystem_linux.cpp#L634-L653)), 힙 · GC 종류 · 풀 크기는 시작할 때 정한 그대로다. [3-3절](#3-3-실행-중에-제한을-바꾸면)에서 공용 풀로 재 보면, CPU를 4개에서 1개로 줄여도 공용 풀은 3 그대로였다.

### 2-3. 두 가지 OOM

메모리가 모자랄 때 끝나는 길은 둘이다.

|             | 자바 OOM                                                    | 커널 OOM kill                                                                    |
| ----------- | ----------------------------------------------------------- | -------------------------------------------------------------------------------- |
| 누가        | JVM                                                         | 리눅스 커널                                                                      |
| 언제        | 힙(또는 direct 버퍼 상한)이 꽉 찼고 GC로도 못 비웠을 때     | cgroup 전체(힙 + 힙 밖 + 페이지 캐시 중 못 버리는 것)가 `memory.max`에 닿았을 때 |
| 무엇이 남나 | `java.lang.OutOfMemoryError: Java heap space` 스택 트레이스 | 아무것도. `docker inspect`의 `OOMKilled=true`, 종료 코드 137                     |
| 프로세스는  | **대개 살아 있다.** 예외는 그 스레드에서 던져질 뿐이다      | 죽는다                                                                           |

자바 OOM이 났는데 프로세스가 살아 있으면 더 곤란하다. 힙이 꽉 찬 채로 요청을 받고, 대부분 실패하면서도 헬스 체크는 통과할 수 있다. [4절](#4-두-가지-죽음--자바-oom과-137)에서 재 보면 자바 OOM 뒤에도 `/actuator/health`가 200이었다. `-XX:+ExitOnOutOfMemoryError`를 주면 첫 자바 OOM에서 바로 종료한다(종료 코드 3, [HotSpot `globals.hpp`](https://github.com/openjdk/jdk21u-dev/blob/jdk-21.0.13.1-ga/src/hotspot/share/runtime/globals.hpp#L844-L846)).

### 2-4. 힙 밖 메모리

`-Xmx`는 힙만 정한다. JVM 프로세스는 힙 말고도 이런 것들에 메모리를 쓴다(→ [03. JVM 4절 JVM 메모리 구조](../basics/03-jvm.md#4-jvm-메모리-구조--힙--스택--그-밖)).

- **메타스페이스 · 클래스** — 불러온 클래스의 정보. Spring Boot 앱은 수천 개를 불러온다.
- **코드 캐시** — JIT가 번역한 기계어.
- **스레드 스택** — 스레드마다 기본 1MB(x64 리눅스. Aarch64는 2MB, [JDK 21 `java` 명령 문서](https://docs.oracle.com/en/java/javase/21/docs/specs/man/java.html#extra-options-for-java)의 `-Xss`)를 **예약**한다. 실제로 손대는 양은 대개 훨씬 작다.
- **GC 자료 구조** — G1은 영역마다 기억 집합(remembered set, [GC 튜닝 가이드 7장 G1](https://docs.oracle.com/en/java/javase/21/gctuning/garbage-first-g1-garbage-collector1.html)) · 마킹 비트맵을 둔다. Serial은 거의 없다.
- **direct 버퍼** — `ByteBuffer.allocateDirect`. Netty · NIO가 쓴다. 상한(`MaxDirectMemorySize`)의 기본값은 최대 힙 크기다(정확히는 `Runtime.maxMemory()`, [JDK 21 `VM.java`](https://github.com/openjdk/jdk/blob/jdk-21-ga/src/java.base/share/classes/jdk/internal/misc/VM.java#L261)).
- **기타** — 심볼 표, JVM 자신의 코드(libjvm.so), C 라이브러리의 malloc 여유분.

**예약 · 커밋 · 손댐은 다르다.** 이 노트에서 가장 자주 헷갈리는 말이라 먼저 나눠 둔다.

| 단계           | 뜻                                               | 상자(`memory.current`) · RSS(프로세스가 물리 메모리에 올린 양)에 잡히나 |
| -------------- | ------------------------------------------------ | ----------------------------------------------------------------------- |
| 예약 (reserve) | 주소 공간만 잡는다. "이 범위는 내 것"            | 안 잡힌다                                                               |
| 커밋 (commit)  | "이만큼 쓰겠다"고 운영체제에 약속한다            | 아직 안 잡힌다                                                          |
| 손댐 (touch)   | 그 페이지에 처음 쓴다. 이때 물리 메모리가 붙는다 | **잡힌다**                                                              |

NMT(아래)와 JVM은 "커밋"을 세고, 상자를 채우는 것은 "손댄" 메모리다. 대개 커밋한 곳은 곧 손대서 둘이 비슷하지만, [7절](#7-예약과-실제로-쓴-것)의 `-Xms400m -Xmx400m`(커밋 386MB인데 `memory.current` 18MB)처럼 크게 다를 수 있다(→ [02. 운영체제 6-3절 페이지 폴트](../basics/02-os.md#6-3-페이지-폴트)).

JVM의 **NMT**(Native Memory Tracking, `-XX:NativeMemoryTracking=summary` + `jcmd <pid> VM.native_memory summary`)가 이 내역을 범주별로 보여 준다. 다만 JVM이 직접 기록하는 것만 센다([JDK 21 NMT 문서](https://docs.oracle.com/en/java/javase/21/vm/native-memory-tracking.html)). [5절](#5-힙-밖-메모리는-어디로-가나)에서 cgroup 값과 맞춰 보면 NMT 합계가 RSS보다 작았다.

### 2-5. 쿠버네티스의 requests · limits는 무엇이 되나

쿠버네티스도 같은 cgroup을 쓴다. 파드 설정은 이렇게 바뀐다(cgroup v2 기준, [쿠버네티스 문서 "How Pods with resource limits are run"](https://kubernetes.io/docs/concepts/configuration/manage-resources-containers/#how-pods-with-resource-limits-are-run)).

| 파드 설정              | cgroup                      | JVM이 보나              |
| ---------------------- | --------------------------- | ----------------------- |
| `limits.memory: 512Mi` | `memory.max`                | 본다 → 힙 · GC를 정한다 |
| `requests.memory`      | 없음 (주로 스케줄링에 쓴다) | 안 본다                 |
| `limits.cpu: "2"`      | `cpu.max` = `200000 100000` | 본다 → CPU 2개          |
| `requests.cpu: "500m"` | `cpu.weight`                | **안 본다** (JDK 19+)   |

그래서 CPU `limits` 없이 `requests`만 둔 파드는, 64코어 노드에서 JVM이 "CPU 64개"로 스레드 풀을 잡는다. [3-1절](#3-1-제한마다-정해진-값) 표의 `--cpu-shares=512` 줄(이 VM에서 JVM이 CPU 8개로 봤다)이 이 경우다.

쿠버네티스에서 cgroup은 더 여러 단계다(QoS 등급 · 파드 · 컨테이너. QoS 등급은 requests · limits를 어떻게 줬는지로 나눈 파드 등급이다, [쿠버네티스 문서 Pod Quality of Service Classes](https://kubernetes.io/docs/concepts/workloads/pods/pod-qos/)). 이 노트는 Docker 한 단계에서 쟀다.

### 2-6. 실험 장치와 함정

- **OrbStack VM은 진짜 리눅스 서버가 아니다.** 제한을 주지 않으면 JVM은 VM의 메모리(3.9GB)와 CPU(8개)를 본다. 맥의 8GB가 아니다. VM의 CPU 8개는 맥의 4코어 × 하이퍼스레드 2개이고, macOS와 같이 쓴다. 그래서 이 노트의 CPU 실험은 "전용 CPU"가 아니라 "나눠 쓰는 CPU" 위에서 잰 값이다.
- **스왑 함정** — Docker는 `--memory-swap`을 주지 않으면 **메모리 제한만큼 스왑을 더** 허락한다(`memory.swap.max` = 제한, [Docker 문서 "--memory-swap details"](https://docs.docker.com/engine/containers/resource_constraints/#--memory-swap-details)). 이 VM에는 스왑이 4.9GB 있다. 그러면 메모리 실험의 경계가 조용히 밀린다. 그래서 4절의 한 줄(기본값을 보여 주는 줄)만 빼고 모든 실험에 `--memory-swap`을 `-m`과 같게 주고, 시작할 때 `memory.swap.max`가 0인지 확인한다. 쿠버네티스 노드는 대개 스왑이 꺼져 있다(kubelet의 `failSwapOn` 기본값이 true다, [kubelet 설정 문서](https://kubernetes.io/docs/reference/config-api/kubelet-config.v1beta1/#kubelet-config-k8s-io-v1beta1-KubeletConfiguration)).
- **cpuset과 하이퍼스레드** — VM 안에서는 CPU 0과 1이 한 물리 코어의 하이퍼스레드 둘로 보인다(`/sys/devices/system/cpu/cpu0/topology/thread_siblings_list` = `0-1`). 그래서 cpuset 조건은 짝이 아닌 `0,2`로 했다. 그런데 검토 뒤 정해진 계산을 두 스레드로 돌려 보니 `0,1`과 `0,2`가 똑같았다(28.5ms, 2회씩). VM의 CPU는 macOS가 물리 코어에 그때그때 올리는 것이라, VM이 보여 주는 짝 정보가 실제 배치를 보장하지 않는다. 진짜 리눅스 서버라면 `0,1`은 "코어 1개 남짓"일 수 있다.
- **이 VM의 커널은 커널 메모리를 상자에 매기지 않는다** — 커널 시작 옵션에 `cgroup.memory=nokmem,nosocket`이 있다. 그래서 스레드의 커널 스택 · 소켓 버퍼 같은 커널 쪽 메모리가 `memory.current`에 잡히지 않는다([6절](#6-힙은-멀쩡한데-죽는다)의 스레드 2,000개에서 `memory.stat`의 `kernel_stack`이 0이었다). 보통의 리눅스 노드는 이것도 매긴다([커널 문서 Memory 절](https://docs.kernel.org/admin-guide/cgroup-v2.html#memory)이 커널 자료 구조 · TCP 소켓 버퍼를 센다고 적는다). 그래서 이 노트의 137 경계는 운영 노드보다 조금 너그럽다. 스레드 · 연결이 많은 앱일수록 차이가 크다.
- **CPU 7은 쉬는 칸이다** — 같은 시작 옵션에 `isolcpus=7`이 있다. 커널이 보통의 스레드를 CPU 7에 올리지 않는다. 그래서 쿼터 조건의 스레드는 사실상 CPU 7개에 흩어진다(JVM은 8개로 센다).
- **`jcmd`도 JVM이다.** 컨테이너 안에서 `jcmd`를 돌리면 그 프로세스도 같은 cgroup에 잡힌다. 5절의 NMT 실험은 cgroup 파일을 `jcmd`보다 먼저 읽었다.
- **이미지는 `docker build` 없이 만들었다.** 받아 둔 이미지로 컨테이너를 만들고 `docker cp`로 클래스 · 라이브러리 · 레포 앱 jar를 넣은 뒤 `docker commit`했다. 네트워크에 묻지 않으려고다.
- 장치는 `src/ctr`에 있다. 맥에서 도는 `CtrLab`이 컨테이너를 띄우고 결과를 모은다. 컨테이너 안에서는 `Probe`(3절) · `CtrApp`(4 · 5 · 10절, web + actuator만 있는 작은 Boot 앱) · `Hog`(6 · 7절) · `Burst`(8절) · `GcWork`(9절)가 돈다. 실행법은 [런북](runbook.md).

## 3. JVM이 보는 것

### 3-1. 제한마다 정해진 값

**실험 준비** — 조건마다 컨테이너를 새로 띄워 `Probe`가 JVM의 판단을 찍었다. `Probe`는 JVM이 본 CPU 수 · 최대 힙 · GC · 스레드 수와 cgroup 파일 값을 한 줄로 찍고 끝나는 작은 프로그램이다. 조건은 23개(시나리오 `see`)이고, 조건마다 2번 띄웠고, 두 번 모두 같았다. 2-2절의 인체공학 규칙대로라면 `-m 512m`의 최대 힙은 128MB(25%)이고, 메모리 1792MB 이상 · CPU 2개 이상에서만 G1이어야 한다.

**출력 읽는 법** — 이 노트의 실험은 모두 맥에서 `./gradlew -q ctrLab -Pscenario=<시나리오>`로 돌린다. `CtrLab`의 출력은 열 이름 줄(시나리오에 따라 그 앞에 설정을 밝히는 줄) 아래로 조건 하나에 한 줄씩 찍는 표다. 줄마다 왼쪽이 조건(`docker run` 옵션 · JVM 옵션), 오른쪽이 잰 값이다. 라운드를 도는 시나리오는 라운드마다 조건 줄이 다시 나오고, 순서를 섞는 시나리오는 섞인 순서대로 나온다. 이 노트의 표는 그 줄을 조건마다 모아 범위나 중앙값으로 옮긴 것이고, 열 이름은 풀어 썼다. `see`의 출력은 이렇다([런북 2절 see — JVM이 보는 것](runbook.md#2-see--jvm이-보는-것)에서 옮긴 일부. 실제로는 열이 더 있다).

```text
조건                      JVM 옵션          CPU 힙MB GC     병렬GC JIT 공용풀
-m 512m --cpus=2                              2  128 Serial      0   2      1
-m 1700m --cpus=2                             2  426 Serial      0   2      1
-m 1800m --cpus=2                             2  450 G1          2   2      1
```

`힙MB`가 아래 표의 최대 힙, `병렬GC`가 병렬 GC 스레드 수다.

**메모리를 바꾸면** (`--cpus=2`)

| 조건             | 최대 힙                | GC         | 병렬 GC 스레드 | 동시 GC 스레드 | JIT 스레드 | 공용 풀 |
| ---------------- | ---------------------- | ---------- | -------------- | -------------- | ---------- | ------- |
| `-m 256m`        | 126MB (49%)            | Serial     | —              | —              | 2          | 1       |
| `-m 512m`        | 128MB (25%)            | Serial     | —              | —              | 2          | 1       |
| `-m 1g`          | 256MB                  | Serial     | —              | —              | 2          | 1       |
| `-m 1700m`       | 426MB                  | **Serial** | —              | —              | 2          | 1       |
| `-m 1800m`       | 450MB                  | **G1**     | 2              | 1              | 2          | 1       |
| `-m 2g`          | 512MB                  | G1         | 2              | 1              | 2          | 1       |
| `-m 3g`          | 768MB                  | G1         | 2              | 1              | 2          | 1       |
| 메모리 제한 없음 | 998MB (VM 3.9GB의 25%) | G1         | 2              | 1              | 2          | 1       |

**CPU를 바꾸면** (`-m 2g`, 최대 힙은 모두 512MB)

| 조건                       | JVM이 본 CPU    | GC         | 병렬 GC | 동시 GC | JIT | 공용 풀 | `cpu.max`       |
| -------------------------- | --------------- | ---------- | ------- | ------- | --- | ------- | --------------- |
| `--cpus=0.5`               | 1               | **Serial** | —       | —       | 2   | 1       | `50000 100000`  |
| `--cpus=1`                 | 1               | **Serial** | —       | —       | 2   | 1       | `100000 100000` |
| `--cpus=1.5`               | **2** (올림)    | G1         | 2       | 1       | 2   | 1       | `150000 100000` |
| `--cpus=4`                 | 4               | G1         | 4       | 1       | 3   | 3       | `400000 100000` |
| `--cpuset-cpus=0`          | 1               | Serial     | —       | —       | 2   | 1       | `max 100000`    |
| `--cpuset-cpus=0,2`        | 2               | G1         | 2       | 1       | 2   | 1       | `max 100000`    |
| `--cpuset-cpus=0-3`        | 4               | G1         | 4       | 1       | 3   | 3       | `max 100000`    |
| `--cpus=4 --cpuset-cpus=0` | **1** (작은 쪽) | Serial     | —       | —       | 2   | 1       | `400000 100000` |
| `--cpu-shares=512`         | **8** (무시)    | G1         | 8       | 2       | 4   | 7       | `max 100000`    |
| CPU 제한 없음              | 8               | G1         | 8       | 2       | 4   | 7       | `max 100000`    |

**JVM 옵션으로 덮으면**

| 조건               | JVM 옵션                     | CPU   | 최대 힙   | GC     | 병렬 GC | 공용 풀 |
| ------------------ | ---------------------------- | ----- | --------- | ------ | ------- | ------- |
| `-m 2g --cpus=1`   | `-XX:ActiveProcessorCount=8` | 8     | 512MB     | G1     | 8       | 7       |
| `-m 2g`            | `-XX:ActiveProcessorCount=3` | 3     | 512MB     | G1     | 3       | 2       |
| `-m 512m --cpus=2` | `-XX:MaxRAMPercentage=75`    | 2     | 384MB     | Serial | —       | 1       |
| `-m 512m --cpus=2` | `-XX:-UseContainerSupport`   | **8** | **998MB** | G1     | 8       | 7       |

표에 없는 한 줄: 메모리 · CPU 제한이 모두 없으면 CPU 8 · 998MB · G1이다("메모리 제한 없음" · "CPU 제한 없음" 줄과 같다).

"—"는 Serial GC라 쓰지 않는 값이다(플래그는 0으로 찍힌다).

**읽는 법**

- **힙은 2-2절의 최대 힙 규칙 그대로다.** 256MB는 50%(128MB)가 아니라 기본 최대 힙(약 125MB, 정렬되어 126MB)이다. 512MB에서야 25%(128MB)가 그 값을 넘는다. 이 값은 JVM 플래그 `MaxHeapSize`다. 프로그램 안에서 `Runtime.maxMemory()`로 보면 Serial은 생존자 공간 하나를 빼서 조금 작게(128MB → 약 123MB) 보인다(→ [03. JVM 6-2절 세대](../basics/03-jvm.md#6-2-세대--대부분의-객체는-금방-죽는다)).
- **메모리 2GB 아래의 컨테이너는 거의 다 Serial GC다.** 1700MB는 Serial, 1800MB는 G1이다. 경계 1792MB는 CPU 수와 상관없다. 운영에서 흔한 `limits.memory: 1Gi` 파드는 GC를 지정하지 않으면 Serial로 돈다. 그것이 나쁜지는 [9절](#9-cpu-1개에서의-gc)에서 잰다. 일에 따라 Serial이 G1보다 두 배 빠르기도, G1이 더 빠르기도 했다.
- **CPU 1개도 Serial이다.** 메모리가 넉넉해도(`-m 2g --cpus=1`) CPU가 1개면 서버급이 아니다.
- **`--cpu-shares`는 무시된다.** 쿠버네티스에서 CPU `requests`만 준 파드가 이 경우다(2-5절 requests · limits 표). JVM은 VM 전체 CPU 8개로 GC · JIT · 공용 풀을 잡는다.
- **`-XX:-UseContainerSupport`를 주면 512MB 상자 안에서 힙을 998MB로 잡는다.** 컨테이너 지원이 없던 옛 JDK(8u191 이전)가 이랬다. 힙이 상자보다 크니, 힙이 다 차기 전에 커널이 죽인다.
- **`ActiveProcessorCount`는 쿼터를 이긴다.** `--cpus=1`인데 `-XX:ActiveProcessorCount=8`을 주면 GC 스레드 8개를 만든다. CPU 시간은 여전히 주기마다 100ms뿐이다. [9절](#9-cpu-1개에서의-gc)에서 재 보면 이 조합이 가장 느렸다(Serial의 약 3배).

### 3-2. 하이퍼스레드 조건은 쓰이지 않는다

**결론부터** — JDK 21에서는 하이퍼스레드여도 "CPU 2개 이상 · 메모리 1792MB 이상"이면 G1이다. 아래는 소스에 있는 조건이 왜 실제로는 쓰이지 않는지의 이야기다. 처음 읽을 때는 건너뛰어도 된다.

jdk21u의 `os::is_server_class_machine()`에는 조건이 하나 더 있다. CPU가 하이퍼스레드(코어당 스레드 2개)면 "CPU 수 ÷ 코어당 스레드 수"가 2 이상이어야 서버급이다. 이대로라면 하이퍼스레드 기계에서 `--cpus=2`나 `--cpus=3`은 Serial이어야 한다.

그런데 3-1절 표에서 `--cpus=1.5`(2개)도 `ActiveProcessorCount=3`도 G1이었다. JVM은 이 VM의 CPU를 "코어당 스레드 2개"로 읽는데도 그렇다(`jcmd VM.info`의 `CPU:` 줄에 `2 threads per core`가 찍힌다).

이유는 순서다. JDK 21에서 GC를 고르는 일(`Arguments::apply_ergo`)은 CPU 정보를 읽는 일(`VM_Version_init`)보다 **먼저** 돈다. x86에서 그보다 앞서 도는 `VM_Version::early_initialize()`는 비어 있다. 그래서 GC를 고를 때 "코어당 스레드 수"는 아직 기본값 1이고, 하이퍼스레드 조건은 늘 건너뛴다. 기획 단계에서 검토자 두 명이 이 코드를 읽고 "하이퍼스레드면 G1에 CPU 4개가 필요하다"고 예측했는데, 실행 순서를 보지 않아서 틀렸다([review.md](review.md)).

정리하면 JDK 21에서 G1이 골라지는 조건은 "CPU 2개 이상, 메모리 1792MB 이상"이다. AMD는 같은 x86 코드를 타서 결과가 같고, ARM64 등은 이 값("코어당 스레드 수")을 아예 설정하지 않아 마찬가지로 조건이 쓰이지 않는다(소스 기준, 재지는 않았다).

### 3-3. 실행 중에 제한을 바꾸면

**실험 준비** — `--cpus=4 -m 1g`로 띄운 JVM이 10ms마다 `availableProcessors()`를 보게 하고, 바깥에서 `docker update --cpus=1`, 이어서 `--cpus=2.5`로 바꿨다(3회, `Probe`의 watch 모드, 시나리오 `watch`). 2-2절의 "한 번 정한 크기는 바뀌지 않는다"대로라면 `availableProcessors()`는 새 값을 보고, 공용 풀은 시작할 때의 크기 그대로여야 한다.

| 바꾼 값            | JVM이 본 값 | `docker update`가 끝난 뒤 JVM이 보기까지 | 공용 풀  |
| ------------------ | ----------- | ---------------------------------------- | -------- |
| `--cpus=4` → `1`   | 4 → 1       | 40 · 47 · 53ms                           | 3 그대로 |
| `--cpus=1` → `2.5` | 1 → 3       | 0 · 4 · 7ms                              | 3 그대로 |

- `availableProcessors()`는 수십 ms 안에 새 값을 본다. `docker update` 명령 자체가 약 100ms 걸려서, 정확히 언제 cgroup 파일이 바뀌었는지는 이 장치로 가를 수 없다.
- **공용 풀은 시작할 때의 3(= 4 − 1)을 그대로 쓴다.** GC 스레드 수 · 힙 · GC 종류도 시작할 때 정해지면 바뀌지 않는다(소스 기준. 이 장치는 `-m 1g`라 Serial이어서 GC 스레드 수는 재지 못했다). 실행 중에 제한을 줄이면, JVM은 큰 기계용으로 만든 풀을 들고 작은 몫 안에서 돈다.
- **운영에서 이런 일이 생기는 때** — 쿠버네티스의 [in-place 리소스 변경](https://kubernetes.io/docs/tasks/configure-pod-container/resize-container-resources/)(파드를 다시 띄우지 않고 CPU · 메모리를 바꾸는 기능)이나, 시작할 때만 CPU를 더 주는 도구를 쓸 때다. 바뀐 값에 맞추려면 결국 JVM을 다시 띄워야 한다.

## 4. 두 가지 죽음 — 자바 OOM과 137

### 4-1. 실험

**실험 준비** — 예제가 3절의 `Probe`에서 웹 앱으로 바뀐다. 요청을 받는 스레드가 따로 있는 앱이어야 자바 OOM 뒤에 프로세스가 살아 있는지 볼 수 있어서다. `CtrApp`(web + actuator만 있는 작은 Boot 앱)을 `-m 512m --cpus=2`로 띄우고, `/leak?mb=8`을 계속 불렀다. 부를 때마다 1MB짜리 `byte[]` 8개를 static 목록에 붙잡는다(메모리 누수 흉내). 응답이 실패하면 멈추고, 1.5초 뒤에 컨테이너가 살아 있는지, 살아 있으면 `/actuator/health`가 무엇을 답하는지 봤다. `MaxRAMPercentage`만 바꿨다. 조건 6개 × 3라운드, 라운드마다 순서를 섞었다(시나리오 `oom`). 2-3절 두 가지 OOM대로라면 힙이 먼저 차면 자바 OOM, 힙 밖까지 합친 상자가 먼저 차면 137이어야 한다. 표의 "붙잡은 양"은 출력의 `쌓은MB`, "멈출 때 `memory.current`"는 `cur MB`(앱이 응답에 실어 보낸 값의 최댓값)다.

| 조건                           | 최대 힙 | 붙잡은 양   | 멈출 때 `memory.current`      | 결말 (3회 모두)                  | 종료 코드 | health  |
| ------------------------------ | ------- | ----------- | ----------------------------- | -------------------------------- | --------- | ------- |
| 25% (기본값)                   | 128MB   | 104MB       | 222 ~ 249MB                   | 자바 OOM, **프로세스 살아 있음** | —         | **200** |
| 50%                            | 256MB   | 232MB       | 346 ~ 391MB                   | 자바 OOM, 살아 있음              | —         | 200     |
| 75%                            | 384MB   | 352MB       | 470 ~ 488MB                   | 자바 OOM, 살아 있음              | —         | 200     |
| 90%                            | 462MB   | 376 ~ 384MB | 504 ~ 510MB                   | **커널 OOM kill**                | **137**   | —       |
| 90%, 스왑 기본값               | 462MB   | 432MB       | 511 ~ 512MB (+스왑 35 ~ 40MB) | 자바 OOM, 살아 있음              | —         | 200     |
| 50% + `ExitOnOutOfMemoryError` | 256MB   | 232MB       | 347 ~ 361MB                   | 자바 OOM 뒤 종료                 | **3**     | —       |

"스왑 기본값"만 `--memory-swap`을 주지 않았다. 나머지는 스왑을 껐다(2-6절 스왑 함정). 붙잡은 양은 마지막으로 성공한 응답의 값이다. 한 조건이 끝나기까지 1 ~ 3초였다.

자바 OOM의 로그는 이렇게 남았다(앞부분).

```text
ERROR 1 --- [io-18190-exec-3] o.a.c.c.C.[.[.[/].[dispatcherServlet] :
  Servlet.service() for servlet [dispatcherServlet] ... threw exception
  [Handler dispatch failed: java.lang.OutOfMemoryError: Java heap space]
```

`ExitOnOutOfMemoryError`는 한 줄만 남기고 끝났다.

```text
Terminating due to java.lang.OutOfMemoryError: Java heap space
```

137로 죽은 조건은 컨테이너 로그에 아무것도 남기지 않았다. `docker inspect`의 `OOMKilled`만 `true`였다.

### 4-2. 읽는 법

- **기본값(25%)에서는 커널이 아니라 자바가 먼저 멈춘다.** 힙 128MB가 다 찼을 때 cgroup은 222 ~ 249MB였다. 512MB까지 절반이 남는다. 대신 메모리의 4분의 3을 힙으로 쓰지 못한다.
- **90%는 힙이 다 차기 전에 죽는다.** 힙 462MB 중 376 ~ 384MB를 붙잡은 시점에 cgroup이 504 ~ 510MB였고, 다음 요청에서 커널이 죽였다. 힙에는 아직 약 80MB 자리가 남아 있었다. 자바는 "아직 여유가 있다"고 믿는데 상자가 먼저 찬 것이다.
- **75%는 이 앱에서는 살았다.** 기획 때는 137을 예상했다. 이 앱은 web + actuator뿐이라 힙 밖이 약 90MB(5절, NMT 기준)였고, 384 + 90 < 512라서 자바가 먼저 멈췄다. 클래스가 많은 실제 앱이나 스레드가 많은 앱이면 힙 밖이 더 크다. 75%가 안전한지는 **앱마다 재야** 한다. 경계는 75%와 90% 사이였다. 검토 뒤 80% · 85%를 더 재 보니 80%는 2번 중 1번, 85%는 2번 모두 137이었다([4-3절](#4-3-확인-실험--경계와-g1)).
- **자바 OOM 뒤에도 health는 200이다.** 힙은 여전히 꽉 차 있고(누수 목록을 붙잡고 있다), 새 할당이 큰 요청은 실패한다. 그런데 프로세스는 살아 있고, 작은 헬스 체크는 통과한다. 쿠버네티스는 이 파드를 정상으로 보고 계속 요청을 보낸다. 이런 "좀비"를 막는 가장 싼 방법이 `-XX:+ExitOnOutOfMemoryError`다. 첫 자바 OOM에서 종료 코드 3으로 끝나고, 쿠버네티스(또는 Docker의 재시작 정책)가 다시 띄운다. 다만 이 health 200은 Serial에서 OOM 1.5초 뒤에 한 번 부른 값이다. G1에서는 같은 누수가 **아무 요청에도 응답하지 않는** 좀비가 됐다([4-3절](#4-3-확인-실험--경계와-g1)). 어느 쪽이든 `ExitOnOutOfMemoryError`가 막는다.
- **스왑이 열려 있으면 137이 자바 OOM으로 바뀐다.** 같은 90%인데 `--memory-swap`을 주지 않으면 cgroup이 512MB에 닿은 뒤 35 ~ 40MB를 스왑으로 밀어냈고, 힙이 다 차서 자바 OOM으로 끝났다. 붙잡은 양도 432MB로 늘었다. 맥의 Docker Desktop · OrbStack에서 잰 메모리 경계가 스왑 없는 운영 노드에서는 맞지 않을 수 있다는 뜻이다. 이 실험에서는 느려지는 것도 보이지 않았다(끝나기까지 3초, 다른 조건은 1 ~ 2초).

### 4-3. 확인 실험 — 경계와 G1

검토자가 "경계가 75%와 90% 사이 어디인지 모르고, GC가 바뀌면 경계도 움직인다"고 짚어서 같은 방법으로 더 쟀다(각 2회).

**실험 준비** — 4-1과 같은 장치(`CtrApp`, `-m 512m --cpus=2`, 스왑 끔, 실패할 때까지 `/leak?mb=8`)에서 `MaxRAMPercentage`만 80 · 85%로 바꿨다. G1 75%는 GC를 G1로 바꾼 것이다(512MB 상자의 기본은 Serial이다).

| 조건       | 붙잡은 양   | 멈출 때 `memory.current` | 결말                                               |
| ---------- | ----------- | ------------------------ | -------------------------------------------------- |
| Serial 80% | 376MB       | 511MB                    | 1번은 **137**, 1번은 자바 OOM · health 200         |
| Serial 85% | 368 · 376MB | 511 · 512MB              | **137** (2번 모두)                                 |
| G1 75%     | **184MB**   | 397 · 492MB              | 자바 OOM, 프로세스는 running, health **응답 없음** |

- **이 앱 · Serial · 512MB의 경계는 80% 근처다.** 80%는 동전 던지기였다. 운영에서는 경계에서 한 칸 이상 떨어뜨려야 한다. 그리고 이 VM은 커널 메모리를 매기지 않으니(2-6절의 커널 메모리 항목) 운영 노드의 경계는 이보다 낮다.
- **G1은 184MB만 붙잡고 자바 OOM이 났다.** 이 힙에서 G1의 영역(region)은 1MB다. 1MB짜리 배열은 영역의 절반 이상이라 "거대 객체"(humongous)가 되고([GC 튜닝 가이드 7장 G1](https://docs.oracle.com/en/java/javase/21/gctuning/garbage-first-g1-garbage-collector1.html)의 Humongous Objects), 머리(header)까지 합치면 영역 하나를 넘어서 영역 두 개(2MB)를 차지한다. 184MB를 붙잡는 데 힙 약 368MB를 쓴 셈이다(영역 크기는 `-XX:+PrintFlagsFinal`의 `G1HeapRegionSize`로 확인했고, 두 배는 그로부터의 계산이다). 같은 비율이어도 GC와 객체 크기에 따라 힙을 쓰는 모양이 달라진다.
- **G1의 좀비는 health조차 답하지 않았다.** 한 번 더 띄워 30초 동안 지켜봤다. 자바 OOM이 Tomcat의 Poller 스레드(연결을 받아 일꾼에게 넘기는 스레드)까지 죽였다. 그 뒤 `/ping` · `/actuator/health` 모두 15초 안에 답하지 않았고, 프로세스는 CPU 180%로 GC만 돌았다. 그런데 컨테이너 상태는 `running`이었다. Docker만 쓰면 이 상태가 끝없이 간다. 쿠버네티스는 liveness 프로브(살아 있는지 주기적으로 묻고, 계속 실패하면 다시 띄우는 검사)가 있으면 결국 다시 띄우지만, 프로브 실패가 쌓이는 동안 요청은 실패한다.

## 5. 힙 밖 메모리는 어디로 가나

### 5-1. 실험

**실험 준비** — 4절과 같은 `CtrApp`을 `-m 768m --cpus=2`(스왑 끔)로 `-XX:NativeMemoryTracking=summary`를 켜고 띄웠다. 최대 힙은 192MB(25%)다. `/ping`을 3,000번 부르고 3초 쉰 뒤, cgroup 파일과 `/proc/1/status`의 RSS를 먼저 읽고 `jcmd 1 VM.native_memory summary`를 읽었다. GC는 Serial(기본)과 G1(`-XX:+UseG1GC`)을 3번씩, 번갈아 띄웠다(시나리오 `native`, 5-3절의 파일 쓰기도 같은 실행에서 한다).

**NMT 커밋량** (MB, 3회 범위)

| 범주                                 | Serial            | G1                | 무엇인가                                                                                                                                                                                           |
| ------------------------------------ | ----------------- | ----------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Java Heap                            | 34.8 ~ 37.6       | 34.0 ~ 35.0       | 힙 중 지금 커밋된 부분 (최대 192MB)                                                                                                                                                                |
| Metaspace + Class                    | 38.0              | 37.9 ~ 38.0       | 불러온 클래스의 정보                                                                                                                                                                               |
| Code                                 | 19.6 ~ 20.5       | 18.5 ~ 19.6       | JIT가 번역한 기계어                                                                                                                                                                                |
| Symbol                               | 12.2              | 12.2              | 클래스 · 메서드 이름 등 문자열 표                                                                                                                                                                  |
| Thread                               | 2.7 (예약 28.1)   | 2.8 (예약 34.1)   | 스레드 스택                                                                                                                                                                                        |
| **GC**                               | **0.1 ~ 0.2**     | **37.2 ~ 37.3**   | GC 자료 구조                                                                                                                                                                                       |
| Shared class space 등                | 12.8              | 12.8              | CDS 아카이브(미리 만든 클래스 데이터, → [배포 생명주기 노트 8-2절 AppCDS](../deploy/concept.md#8-2-appcds--클래스를-미리-읽어-둔-파일)) 등. Total − 나머지 범주로 계산했다(손으로 본 CDS는 12.6MB) |
| 그 밖 (Internal · NMT · Compiler 등) | 약 4              | 약 4              |                                                                                                                                                                                                    |
| **Total**                            | **124.6 ~ 127.9** | **159.6 ~ 161.9** |                                                                                                                                                                                                    |
| 그중 힙 밖 (Total − Java Heap)       | 약 90             | 약 125            |                                                                                                                                                                                                    |

**같은 순간의 cgroup · 프로세스 값** (MB)

|                                | Serial          | G1              |
| ------------------------------ | --------------- | --------------- |
| `memory.current`               | 163 · 169 · 217 | 157 · 181 · 188 |
| 그중 `anon` (프로세스가 쓴 것) | 148 · 156 · 158 | 153 · 156 · 160 |
| 그중 `file` (페이지 캐시)      | 4 · 18 · 57     | 0 · 18 · 33     |
| RSS                            | 172 · 178 · 182 | 177 · 179 · 184 |

### 5-2. 읽는 법

- **힙 밖이 힙보다 크다.** 이 앱은 힙을 35MB만 쓰는데, 힙 밖에 90MB(Serial)를 쓴다. 가장 큰 것은 클래스(38MB)와 JIT 코드(20MB)다. Spring Boot는 작은 앱도 클래스를 수천 개 불러온다. 4절에서 75%가 살아남은 것은 이 90 ~ 125MB가 512MB 안에 들어갔기 때문이다.
- **G1은 GC 자료 구조에 37MB를 더 쓴다.** 최대 힙 192MB에 대해서다. Serial은 0.1MB다. 메모리가 작은 컨테이너에서 JVM이 Serial을 고르는 이유 중 하나다. CPU 쪽 대가는 [9절](#9-cpu-1개에서의-gc)에서 잰다. CPU 1개에서 G1이 일에 따라 Serial보다 두 배 느리기도 했다.
- **스레드 스택은 예약과 커밋이 다르다.** 스레드 약 28개가 1MB씩 예약했지만 실제로 쓴 것은 2.7MB다. [6절](#6-힙은-멀쩡한데-죽는다)에서 스레드 2,000개(예약 2GB)를 만들어도 `memory.current`는 59MB만 늘었다.
- **NMT 합계는 RSS보다 작다.** Serial에서 47 ~ 57MB, G1에서 17 ~ 22MB 작았다. NMT는 JVM이 스스로 기록한 것만 센다. 검토 뒤 `/proc/1/status`로 RSS를 둘로 나눠 봤다(Serial, 1회). RSS 201MB 중 파일을 올린 부분(`RssFile`: libjvm.so · 모듈 이미지 · CDS 등)이 23MB, 나머지(`RssAnon`) 178MB였고, NMT 합계는 131MB였다. 파일 쪽 약 20MB와, malloc이 여유로 잡아 둔 아레나 등 나머지가 차이를 만든다. `MALLOC_ARENA_MAX=2` 환경 변수로 띄우자 `RssAnon`이 11MB 줄었다(1회). 동시 50개로 `/ping`을 3,000번 더 부르면 NMT 합계가 16MB 늘었다(코드 캐시 등). 순차 요청에서 잰 "힙 밖 90MB"는 하한이다.
- **`memory.current`는 RSS와 다르다.** 페이지 캐시(`file`)가 들어가고, 실행마다 4 ~ 57MB로 달랐다. 그래서 "컨테이너 메모리 사용량" 그래프는 무엇을 재는지 먼저 봐야 한다. [`docker stats`](https://docs.docker.com/reference/cli/docker/container/stats/)와 쿠버네티스의 [working set](https://kubernetes.io/docs/concepts/scheduling-eviction/node-pressure-eviction/#eviction-signals)은 `memory.current`에서 비활성 파일 캐시(`inactive_file`)를 뺀 값을 보여 준다(문서 기준, 이 노트는 대조하지 않았다).

### 5-3. 파일을 쓰면 제한에 잡히나

**실험 준비** — 5-1의 컨테이너(`-m 768m`, Serial 3번 · G1 3번) 안에서 이어서 `dd`로 1GB 파일을 썼다(`/tmp`, 컨테이너 파일 시스템). 6번 모두 같았다. 2-1절의 "메모리는 하나다"대로라면 상한에 닿으면 페이지 캐시를 먼저 버리니 죽지 않아야 한다.

|                  | 쓰기 전     | 쓴 뒤                        |
| ---------------- | ----------- | ---------------------------- |
| `memory.current` | 157 ~ 217MB | **765 ~ 766MB** (상한 768MB) |
| `file`           | 0 ~ 57MB    | 603 ~ 615MB                  |
| `anon`           | 148 ~ 160MB | 148 ~ 161MB                  |
| `oom_kill`       | 0           | **0**                        |
| health           | 200         | 200                          |

- **페이지 캐시는 제한에 잡힌다.** 파일을 쓰면 `memory.current`가 상한에 붙는다. 그래서 "메모리 사용량 99%" 경보가 울릴 수 있다.
- **그래도 죽지 않는다.** 커널은 상한에 닿으면 페이지 캐시를 먼저 버린다(→ [02. 운영체제 7절 페이지 캐시](../basics/02-os.md#7-페이지-캐시--두-번째-실행이-빠른-이유)). 앱이 쓴 `anon`은 그대로였다. 로그를 파일로 많이 쓰는 앱이 "메모리를 다 쓴다"고 보이는 이유이고, 그 숫자만으로는 위험하지 않다. 위험한 것은 `anon`이 상한에 닿을 때다.

## 6. 힙은 멀쩡한데 죽는다

**실험 준비** — 예제가 웹 앱에서 `Hog`로 바뀐다. 힙 밖 메모리 하나만 늘리려면 다른 일을 하지 않는 프로그램이 낫다. `Hog`는 메모리를 일부러 쓰는 작은 프로그램이고, 모드가 셋이다. direct 버퍼를 1MB씩 계속 붙잡기, 잠든 스레드 N개 만들기, 아무것도 안 하기(7절)다. `-m 512m --cpus=2`(스왑 끔)로 띄웠다. 최대 힙은 128MB(25%)다. 조건마다 3회, 세 번 모두 같았다(시나리오 `offheap`).

| 조건                                      | 한 일                            | 결말                                                                                                                | 종료 코드 |
| ----------------------------------------- | -------------------------------- | ------------------------------------------------------------------------------------------------------------------- | --------- |
| direct 버퍼, 상한 기본값                  | `allocateDirect(1MB)`를 붙잡는다 | 123MB에서 자바 OOM: `Cannot reserve 1048576 bytes of direct buffer memory (allocated: 128983040, limit: 129761280)` | 1         |
| direct 버퍼, `-XX:MaxDirectMemorySize=1g` | 같은 일                          | 480MB를 붙잡고 `memory.current` 504 ~ 505MB에서 **커널 OOM kill**. 힙 사용은 1MB                                    | **137**   |
| 스레드 2,000개                            | 잠든 스레드를 만든다             | `memory.current` 17 → 76MB. 스레드 하나에 약 30KB (모두 `anon`)                                                     | 0         |

- **4절의 웹 앱(`CtrApp`)과 달리 자바 OOM 뒤 종료됐다(종료 코드 1).** `Hog`는 main 스레드 하나뿐인 프로그램이라, 잡지 않은 OOM이 main을 끝내면 프로세스가 끝난다(잡지 않은 예외는 그 스레드만 끝낸다, [JLS 21 11.3절](https://docs.oracle.com/javase/specs/jls/se21/html/jls-11.html#jls-11.3)). 웹 앱은 요청 스레드 하나만 죽고 프로세스는 살아남는다(4절).
- **direct 버퍼 상한의 기본값은 최대 힙이다.** 위 상한 129,761,280바이트는 123.75MB로, 이 JVM의 `Runtime.maxMemory()`와 같다. 그래서 기본값이면 direct 버퍼가 힙만큼 더 들 수 있다. 힙 25% + direct 25% + 힙 밖 약 90MB(5절의 작은 앱)라면 512MB 상자 안에 들어간다.
- **상한을 크게 열면 힙이 비어 있어도 죽는다.** 두 번째 줄은 힙을 1MB만 썼다. 힙 그래프만 보는 대시보드에는 아무 일도 보이지 않다가 137로 끝난다. Netty · gRPC처럼 direct 버퍼를 많이 쓰는 라이브러리를 쓰면 `MaxDirectMemorySize`를 일부러 정하는 편이 낫다.
- **스레드 2,000개는 2GB를 예약하지만 59MB만 쓴다.** 스레드마다 스택 1MB를 예약하니 예약 합계는 상자(512MB)의 네 배다. 그래도 죽지 않는다. 잠든 스레드는 스택의 맨 위 몇 페이지만 쓰기 때문이다. 상자를 채우는 것은 예약이 아니라 손댄 메모리다(2-4절 예약 · 커밋 · 손댐). [7절](#7-예약과-실제로-쓴-것)이 같은 이야기를 힙으로 한다. 힙 전체를 커밋해도 손대기 전에는 상자가 차지 않는다. 단, 이 30KB는 이 VM의 값이다. 보통의 리눅스 노드는 스레드마다 커널 스택(x86-64에서 16KB, [커널 문서 Kernel Stacks](https://docs.kernel.org/arch/x86/kernel-stacks.html#kernel-stacks-on-x86-64-bit))도 상자에 매기니(2-6절의 커널 메모리 항목) 스레드 2,000개면 약 31MB가 더 잡힌다(문서 기준, 재지 않았다).

## 7. 예약과 실제로 쓴 것

`-Xms`(처음 힙)와 `-Xmx`(최대 힙)를 같은 값으로 주면(예: `-Xms400m -Xmx400m`, 이 노트는 줄여서 `-Xms=-Xmx`라고 쓴다) JVM은 시작할 때 힙 전체를 **커밋**한다. 2-4절에서 봤듯 커밋은 약속일 뿐이고, 물리 메모리는 손댈 때 붙는다. `-XX:+AlwaysPreTouch`는 시작할 때 힙의 모든 페이지에 미리 한 번씩 써서, 그 물리 메모리를 처음부터 붙여 둔다.

**실험 준비** — 6절의 `Hog`를 아무 일도 시키지 않고(idle 모드) `-m 512m --cpus=2`(스왑 끔, Serial)로 띄워 2초 뒤에 쟀다. 조건마다 3회, 범위가 1MB 안이었다(시나리오 `touch`). 2-4절의 예약 · 커밋 · 손댐대로라면 `-Xms=-Xmx`만으로는 `memory.current`가 거의 늘지 않고, `AlwaysPreTouch`를 켜야 힙만큼 늘어야 한다.

| 조건                                    | 커밋된 힙 | `memory.current` | RSS         | 결말                         |
| --------------------------------------- | --------- | ---------------- | ----------- | ---------------------------- |
| 기본 (`-Xms` 없음)                      | 7MB       | 17MB             | 37 ~ 38MB   | 정상                         |
| `-Xms400m -Xmx400m`                     | 386MB     | **18MB**         | 38 ~ 39MB   | 정상                         |
| `-Xms400m -Xmx400m -XX:+AlwaysPreTouch` | 386MB     | **424 ~ 425MB**  | 444 ~ 445MB | 정상                         |
| `-Xms480m -Xmx480m -XX:+AlwaysPreTouch` | 464MB     | 504 ~ 505MB      | 524 ~ 525MB | 정상                         |
| `-Xms500m -Xmx500m -XX:+AlwaysPreTouch` | —         | —                | —           | **시작 중에 137** (3회 모두) |

커밋된 힙이 `-Xmx`보다 작은 것은 Serial이 생존자 공간(젊은 세대 안의 작은 칸, → [03. JVM 6-2절 세대](../basics/03-jvm.md#6-2-세대--대부분의-객체는-금방-죽는다)) 하나를 빼고 보고해서다.

- **`-Xms=-Xmx`만으로는 메모리를 차지하지 않는다.** 커밋 386MB인데 `memory.current`는 18MB였다. 손대지 않은 페이지는 물리 메모리가 아니다.
- **`AlwaysPreTouch`를 켜면 시작할 때 그만큼 차지한다.** 그래서 "이 상자에 이 힙이 들어가나"를 **시작할 때** 알 수 있다. 500MB 힙은 512MB 상자에서 시작조차 못 하고 137로 끝났다. 끄고 두면 할당이 힙을 다 손대는 순간 137로 터진다. 검토 뒤 `-Xms500m -Xmx500m`(PreTouch 없음)으로 9절의 `GcWork`(살아 있는 데이터를 둔 채 할당을 계속하는 프로그램)를 돌리니 1.8 ~ 1.9초 만에 137이었다(2회). 할당이 많은 앱이면 "몇 시간 뒤"가 아니라 곧바로다.
- **480MB(상자의 94%)는 들어갔다.** 기획 때는 137을 예상했는데 틀렸다. `Hog`는 클래스가 몇 개뿐이라 힙 밖이 약 25MB뿐이다(`memory.current` 504MB − 힙 480MB). Spring Boot 앱은 힙 밖이 약 90MB 이상이니(5절) 같은 숫자를 쓰면 안 된다.

## 8. 쿼터의 절벽

### 8-1. 실험

**실험 준비** — 예제가 메모리를 쓰는 `Hog`에서 CPU를 쓰는 `Burst`로 바뀐다. `Burst`는 "폭주"를 되풀이한다. 폭주 하나는 스레드 k개가 각자 **CPU 시간으로** w ms만큼 계산하는 일이다(계산량이 아니라 스레드가 CPU를 쓴 시간으로 끝을 정한다. [8-3절](#8-3-확인-실험--계산량을-고정하면--배경-일이-있으면)에서 계산량으로 일을 정하면 쿼터의 p90이 cpuset보다 나빠진다). 폭주가 다 끝날 때까지의 벽시계 시간을 잰다. 폭주 사이에는 300 ~ 399ms를 무작위로 쉰다. 쉬는 시간이 100ms의 배수로 딱 떨어지면 폭주가 늘 쿼터 주기의 같은 자리에서 시작하기 때문이다.

조건은 셋이고, 모두 "CPU 2개 몫"이다.

- **쿼터 2, 주기 100ms** — `--cpus=2`. 100ms마다 CPU 시간 200ms. Docker · 쿠버네티스의 기본 주기다(쿠버네티스는 [kubelet의 `cpuCFSQuotaPeriod`](https://kubernetes.io/docs/reference/config-api/kubelet-config.v1beta1/#kubelet-config-k8s-io-v1beta1-KubeletConfiguration) 기본값 100ms).
- **cpuset 0,2** — `--cpuset-cpus=0,2`. VM이 서로 다른 코어로 보여 주는 CPU 두 개만 쓴다(2-6절 cpuset과 하이퍼스레드). 시간 제한은 없다.
- **쿼터 2, 주기 10ms** — `--cpu-period=10000 --cpu-quota=20000`. 10ms마다 20ms.

일은 셋이다. `2x40`(스레드 2개 × 40ms = CPU 80ms), `8x20`(160ms), `8x30`(240ms). 폭주 100번(그 앞에 10번을 더 돌려 버림) × 3라운드, 라운드마다 9칸의 순서를 섞었다. 단위는 ms이고 범위는 3라운드의 최소 ~ 최대다. p50은 중앙값, p90은 느린 쪽 10%가 시작되는 값이다(시나리오 `burst`). 2-1절의 쿼터 설명대로라면 폭주 하나가 주기 안에 예산 200ms를 넘으면 그 주기 끝까지 멈춰야 한다. "폭주당 막힌 횟수"는 출력의 `막힘/회`로, `cpu.stat`의 `nr_throttled` 증가분 ÷ 폭주 수다.

| 조건               | 일 (CPU ms) | p50             | p90               | 최대          | 폭주당 막힌 횟수 |
| ------------------ | ----------- | --------------- | ----------------- | ------------- | ---------------- |
| 쿼터 2, 주기 100ms | 2x40 (80)   | 40.4 ~ 40.5     | 40.7 ~ 41.3       | 41.6 ~ 43.4   | 0                |
|                    | 8x20 (160)  | **32.8 ~ 33.6** | 37.8 ~ 38.6       | 40.2 ~ 42.4   | 0                |
|                    | 8x30 (240)  | **78.8 ~ 80.6** | **110.0 ~ 112.6** | 117.5 ~ 119.7 | 0.79 ~ 0.82      |
| cpuset 0,2         | 2x40 (80)   | 41.0            | 43.0 ~ 44.8       | 51.4          | 0                |
|                    | 8x20 (160)  | 82.2 ~ 82.4     | 84.5 ~ 85.3       | 86.8 ~ 89.9   | 0                |
|                    | 8x30 (240)  | 121.3 ~ 121.6   | 123.8 ~ 125.0     | 127.6 ~ 132.4 | 0                |
| 쿼터 2, 주기 10ms  | 2x40 (80)   | 40.4 ~ 40.5     | 41.4 ~ 41.6       | 42.9 ~ 45.9   | 0.07 ~ 0.15      |
|                    | 8x20 (160)  | 78.6 ~ 79.7     | 82.7 ~ 83.4       | 85.1 ~ 146.1  | 7.5              |
|                    | 8x30 (240)  | 119.0 ~ 119.3   | 122.9 ~ 123.7     | 127.2 ~ 130.4 | 11.3 ~ 11.4      |

### 8-2. 읽는 법

- **쿼터는 "CPU 2개"가 아니라 "주기마다 CPU 시간 200ms"다.** 주기 100ms에서 `8x20`은 33ms에 끝났다. 스레드 8개가 VM의 CPU 8개에 흩어져 동시에 돌았기 때문이다. cpuset 2개로는 같은 일이 82ms 걸렸다(8개를 2개 CPU에 4번씩 나눠 돌리니 20 × 4 = 80ms). 쿼터 안에 들어가는 짧은 폭주라면 쿼터가 cpuset보다 빠르다. 단, "일"을 CPU 시간으로 정했다는 점을 기억하자. 계산량을 고정하면 이 이점이 줄어든다([8-3절](#8-3-확인-실험--계산량을-고정하면--배경-일이-있으면)).
- **예산을 넘으면 절벽이다.** 일이 1.5배(160 → 240ms)가 되자 p50이 33 → 80ms로 2.4배, p90은 38 → 110ms(중앙값)로 2.9배가 됐다. 스레드 8개가 예산 200ms를 주기 중간에 다 쓰고, **그 주기가 끝날 때까지 모두 멈춘다.** 멈추는 길이는 폭주가 주기의 어디서 시작했는지에 따라 달라진다. 그래서 p50보다 p90이 더 크게 뛴다고 본다(주기 안의 시작 위치를 기록하지는 않았다). 폭주당 막힌 횟수 약 0.8이 그 흔적이다.
- **주기를 10ms로 줄이면 절벽은 사라지고 "CPU 2개"처럼 된다.** `8x20`은 79ms, `8x30`은 119ms로, cpuset(82 · 121ms)과 거의 같다. 대신 동시에 몰아 쓰는 이점도 사라졌다(33ms → 79ms). 짧은 주기는 꼬리를 줄이는 대신 폭주를 느리게 한다.
- **이 결과는 다른 컨테이너가 놀고 있을 때의 값이다.** 쿼터가 CPU 여러 개로 흩어져 돌 수 있었던 것은 VM의 다른 CPU가 비어 있었기 때문이다. 바쁜 노드에서는 그 CPU를 다른 파드가 쓰고 있다. 이 노트는 그 경우를 재지 않았다(같은 컨테이너 안의 배경 일은 [8-3절](#8-3-확인-실험--계산량을-고정하면--배경-일이-있으면)에서 쟀다).

**운영에서 고를 수 있는 것.** 쿠버네티스에서 cpuset과 주기는 보통 파드가 직접 고르지 못한다. cpuset은 노드의 CPU 관리자를 [`static` 정책](https://kubernetes.io/docs/tasks/administer-cluster/cpu-management-policies/#static-policy-configuration)으로 두고 파드를 Guaranteed 등급(requests = limits)에 정수 CPU로 줄 때만 전용 CPU가 된다. 주기는 kubelet(노드마다 도는 쿠버네티스 에이전트) 설정이라 노드 전체에 걸린다(둘 다 문서 기준). 파드 쪽에서 할 수 있는 것은 CPU limit을 올리거나, 동시에 CPU를 많이 쓰는 스레드 수를 줄이거나, CPU limit을 아예 두지 않는(requests만 두는) 것이다. 마지막 것은 스로틀링이 없어지는 대신 3-1절의 `--cpu-shares` 줄처럼 JVM이 노드 전체 CPU로 풀을 잡으니 `ActiveProcessorCount`로 줄여 준다.

### 8-3. 확인 실험 — 계산량을 고정하면 · 배경 일이 있으면

검토자 둘이 짚었다. 하나는 "Burst의 일은 CPU 시간이라, 스레드 8개가 하이퍼스레드 짝을 나눠 쓰며 느리게 계산해도 같은 일로 센다"는 것, 하나는 "폭주 사이에 늘 쉬니 매번 예산이 가득 찬 채로 시작한다"는 것이다. 둘 다 쿼터에 유리한 조건이다.

**계산량을 고정하면.** 스레드마다 같은 횟수(1,000만 번)의 정수 계산을 하는 작은 프로그램(`W.java`, [런북 14절 검토 뒤 확인 실험](runbook.md#14-검토-뒤-확인-실험))으로 다시 쟀다. 조건은 8-1의 쿼터 2(주기 100ms)와 cpuset 0,2 둘이다. 이 계산을 스레드 8개로 cpuset 2개에서 돌리면 87ms이니, 혼자 돌 때 CPU 약 170ms어치의 일이다. 폭주 60번(앞 10번 버림) × 2회.

| 조건                | p50             | p90               | 최대          |
| ------------------- | --------------- | ----------------- | ------------- |
| 쿼터 2 (주기 100ms) | **49.5 · 64.7** | **100.6 · 101.0** | 110.4 · 117.5 |
| cpuset 0,2          | 87.2 · 87.3     | 88.4 · 88.5       | 91.6 · 93.0   |

- **중앙값은 여전히 쿼터가 빠르지만, p90은 쿼터가 더 나쁘다.** `Burst`로 잰 CPU 160ms 일에서는 p90도 38ms였다. 같은 크기의 일을 계산량으로 주자 예산에 걸렸다. 8개 CPU에 흩어져 동시에 돌면 같은 계산에 CPU 시간이 더 든다(하이퍼스레드 짝이 같이 돌고, VM의 CPU를 macOS와 나눠 쓴다). 그래서 예산이 생각보다 빨리 닳는다고 본다. 운영 노드의 하이퍼스레드에서도 같은 일이 생길 수 있다.
- 일을 1.5배(1,500만 번)로 늘리면 쿼터는 p50 90.3 · 92.7, p90 128.4 · 130.2ms였다.

**같은 컨테이너에 배경 일이 있으면.** 8-1의 `Burst`로 돌아온다. 컨테이너 안에서 `yes > /dev/null`(CPU 1개를 계속 씀)을 돌리면서 `Burst 8x20`을 다시 쟀다. 폭주 100번 × 2회.

| 조건                | p50         | p90           | 폭주당 막힘 |
| ------------------- | ----------- | ------------- | ----------- |
| 쿼터 2 (주기 100ms) | 58.3 · 60.1 | 89.3 · 89.3   | 0.92 · 0.94 |
| cpuset 0,2          | 97.1 · 97.3 | 100.4 · 103.0 | 0           |

- 배경 일이 예산의 절반을 먹자 쿼터도 거의 매번 막혔다(p50 33 → 59ms). 그래도 이 조건에서는 cpuset보다 빨랐다.

**JVM과 무슨 상관인가.** 3-1절에서 CPU 제한이 없는 JVM은 GC 스레드 8개 · 공용 풀 7개를 만들었다. 쿠버네티스에서 `limits.cpu: 2`인데 `ActiveProcessorCount`를 크게 주거나, 옛 JDK가 호스트 CPU 수를 보면 스레드 수가 쿼터보다 훨씬 많아진다. 그러면 위 `8x30`처럼 순식간에 예산을 다 쓰고 주기 끝까지 멈춘다. [9절](#9-cpu-1개에서의-gc)의 "G1 + `ActiveProcessorCount=8`"이 그 경우로, 9절에서 가장 느렸다.

## 9. CPU 1개에서의 GC

`-m 1g` 아래나 CPU 1개 컨테이너에서는 JVM이 Serial을 고른다(3-1절 표). Serial은 GC 스레드 하나로 모든 일을 멈추고 치운다([GC 튜닝 가이드 Serial Collector](https://docs.oracle.com/en/java/javase/21/gctuning/available-collectors.html)). G1을 쓰는 편이 나을까?

**실험 준비** — 예제가 `Burst`에서 `GcWork`로 바뀐다. GC를 비교하려면 CPU 시간이 아니라 할당량이 정해진 일이 필요해서다. `GcWork`는 정해진 양(총 16GB)을 할당하면서 살아 있는 데이터 100MB를 들고 있고, 그 일부를 계속 바꿔 끼운다. 일의 양이 정해져 있으니 끝날 때까지 걸린 시간으로 비교할 수 있다. `-m 512m -Xmx256m`(스왑 끔), 조건마다 5회, 라운드마다 순서를 섞었다. GC 멈춤은 `-Xlog:gc`의 `Pause` 줄을 더했다. G1 줄은 `-XX:+UseG1GC`로 골랐다(CPU 1개면 기본은 Serial이다). "cpuset 1개"는 쿼터 없이 CPU 하나(`--cpuset-cpus=1`)에 묶은 것이다(시나리오 `gc`, `--ct.gb=16`). 출력에는 아래 표의 열 말고 프로세스 CPU 시간 열(`CPU s`)이 더 있다.

이 일은 G1에 불리한 쪽이다. 힙 256MB에 살아 있는 데이터가 100MB(약 40%)이고, 할당의 16분의 1이 그 옛 데이터의 칸을 바꿔 끼운다. 옛 세대가 계속 바뀌니 G1의 동시 마킹과 영역 사이 참조 기록이 쉬지 않는다.

| 조건                                      | 벽시계 s        | 멈춤 횟수 | 멈춤 합 s   | 멈춤 최대 ms    | 막힌 시간 ms    |
| ----------------------------------------- | --------------- | --------- | ----------- | --------------- | --------------- |
| Serial (기본), `--cpus=1`                 | **2.82 ~ 2.87** | 271       | 1.67 ~ 1.77 | 60.6 ~ 65.4     | 25 ~ 48         |
| Serial, cpuset 1개                        | 2.76 ~ 3.01     | 271       | 1.66 ~ 2.01 | 62.1 ~ 65.4     | 0               |
| G1, `--cpus=1`                            | **5.32 ~ 5.45** | 309 ~ 336 | 3.45 ~ 3.52 | 65.5 ~ 76.7     | 538 ~ 645       |
| G1, cpuset 1개                            | 5.36 ~ 5.62     | 287 ~ 321 | 2.75 ~ 2.80 | 46.5 ~ 51.2     | 0               |
| G1 + `ActiveProcessorCount=8`, `--cpus=1` | **8.06 ~ 8.87** | 301 ~ 327 | 5.06 ~ 5.66 | **93.8 ~ 97.9** | 13,845 ~ 15,479 |

"막힌 시간"은 `cpu.stat`의 `throttled_usec` 증가분이다. CPU마다 막힌 시간을 더한 값이라 벽시계보다 클 수 있다. cpuset 조건은 쿼터가 없으니 0이다.

- **이 일에서는 CPU 1개의 Serial이 G1의 두 배 빨랐다.** 같은 일을 Serial은 2.8초, G1은 5.4초에 끝냈다. G1은 동시에 도는 GC 일(마킹 등)과 영역 관리 비용을 내는데, CPU가 하나뿐이면 그 일이 앱과 같은 CPU를 나눠 쓴다.
- **일이 바뀌면 순서가 바뀐다.** 검토 뒤 `--cpus=1`에서 두 가지를 더 쟀다(3회씩). 살아 있는 데이터를 10MB로 줄이면 **G1 1.89 ~ 1.92초, Serial 2.30 ~ 2.31초**로 G1이 빨랐다. 힙을 768MB로 키우면(`-m 1g`, 살아 있는 데이터 100MB) Serial 2.61 ~ 2.84초, G1 2.72 ~ 3.48초로 비슷했다. "작은 컨테이너에서는 Serial"은 규칙이 아니라 출발점이다.
- **쿼터 아래서 G1의 멈춤은 길어지지만, 끝나는 시간은 같았다.** 멈춤 합은 cpuset 1개에서 2.75초, 쿼터에서 3.5초였다. 그런데 벽시계는 5.40초(5.32 ~ 5.45)와 5.48초(5.36 ~ 5.62)로 거의 같았다. 쿼터에서는 앱 · 동시 GC · JIT 스레드가 여러 CPU에서 같이 돌다 예산을 써서 GC 도중에 막히고(538 ~ 645ms), cpuset에서는 같은 일이 한 CPU를 순서대로 나눠 쓰며 멈춤 밖에서 시간을 먹는다고 본다.
- **쿼터 아래서 GC 스레드를 8개로 늘리면 가장 나쁘다.** `ActiveProcessorCount=8`은 G1 병렬 스레드 8개를 만든다. 벽시계는 Serial의 약 3배, 가장 긴 멈춤은 주기 100ms에 가까운 94 ~ 98ms였다. 프로세스 CPU 시간도 벽시계와 같이 약 3초 늘었다. 멈춰서 논 시간이 아니라 **더 쓴 CPU 시간**이다.
- **원인은 "쿼터 + 병렬 GC 스레드"였다.** 검토자가 "쿼터 탓이 아니라 스레드가 많은 탓일 수 있다"고 짚어서 갈라 봤다(3회씩). 같은 `ActiveProcessorCount=8`을 쿼터 없이 CPU 하나(cpuset)에 묶으면 **5.56 ~ 5.74초**로 보통 G1과 같았다. 쿼터 1개에 `-XX:ParallelGCThreads=8`만 주면 **8.59 ~ 8.78초**로 `ActiveProcessorCount=8`(이번에 8.49 ~ 8.68초)과 같았다. 병렬 GC 스레드 8개가 여러 CPU에서 동시에 돌면 서로 일을 나누고 기다리는 데 CPU를 더 쓰고, 그 시간이 1개분 예산에서 빠진다고 본다(그 내역은 재지 않았다). "CPU를 더 잡아 주면 빠르겠지" 하고 넣는 옵션이 쿼터 아래서는 반대로 작동한다.
- **이 일은 GC가 대부분인 일이다.** Serial에서도 2.8초 중 1.7초가 GC 멈춤이다. 할당이 적은 보통 앱에서는 차이가 이보다 작다. 그리고 힙이 수 GB로 크면 G1의 짧은 멈춤이 이점이 된다. 처리량만 쟀고, 요청 하나하나의 꼬리 지연(Serial의 60ms대 멈춤이 p99에 얹히는 것)은 재지 않았다.

## 10. CPU 수와 시작 시간

**실험 준비** — 예제가 `GcWork`에서 Spring Boot 앱 둘로 바뀐다. 시작 시간을 재는 실험이라서다. `-m 1g`(스왑 끔, 그래서 모두 Serial)에서 CPU 쿼터를 0.5 · 1 · 2 · 4개로 바꿔 Spring Boot 두 앱을 띄웠다. `CtrApp`(web + actuator)과 레포 앱(`DemoApplication`, JPA · H2 · 웹 등)이다. 시간은 JVM 안에서 잰 Boot의 `Started … in X seconds (process running for Y)`의 X다(→ [배포 생명주기 노트 2-5절 올라오는 순서](../deploy/concept.md#2-5-올라오는-순서--포트-열림--started--ready)). 6라운드, 1라운드는 버리고 5라운드의 중앙값(범위)이다. 라운드마다 8칸의 순서를 섞었다(시나리오 `startup`). "막힌 주기 수"는 `Started` 줄을 본 직후에 읽은 `cpu.stat`의 `nr_throttled`로, 컨테이너가 뜬 뒤 누적이다. 1라운드도 다른 라운드와 차이가 없었다.

| 쿼터         | `CtrApp` Started s    | 레포 앱 Started s         | 레포 앱: 막힌 주기 수 |
| ------------ | --------------------- | ------------------------- | --------------------- |
| `--cpus=0.5` | 14.80 (14.49 ~ 14.90) | **43.80** (43.50 ~ 44.30) | 479 ~ 488             |
| `--cpus=1`   | 5.80 (5.68 ~ 5.98)    | 17.18 (16.21 ~ 17.40)     | 177 ~ 192             |
| `--cpus=2`   | 2.59 (2.47 ~ 2.66)    | 7.47 (7.21 ~ 7.69)        | 65 ~ 75               |
| `--cpus=4`   | 2.13 (2.06 ~ 2.24)    | 6.38 (6.21 ~ 6.48)        | 2 ~ 3                 |

- **CPU 1개는 4개보다 2.7배 느리고, 0.5개는 6.9배 느리다.** 레포 앱 기준이다. 시작할 때는 앱 스레드 말고도 JIT 컴파일러 스레드 · GC가 같이 CPU를 쓴다. 4개면 거의 막히지 않고(2 ~ 3번), 1개 이하면 거의 모든 주기에서 막힌다. 0.5개에서는 컨테이너가 뜬 뒤 `cpu.stat`을 읽기까지 약 48초, 100ms 주기로 약 480개인데 479 ~ 488번 막혔다. 거의 모든 주기에서 예산을 다 쓰고 멈춘 셈이다.
- **0.5개는 1개의 2배보다 더 느리다**(43.8 ÷ 17.2 = 2.5배, `CtrApp`도 2.6배). 예산이 절반이면 시간이 두 배일 것 같은데 그보다 더 걸렸다.
- **CPU를 실제로 더 썼다.** 검토 뒤 `Started` 직후의 `usage_usec`(컨테이너가 쓴 CPU 시간)을 읽었다(2회씩). 0.5개는 23.0 ~ 23.8초, 1개는 18.6 ~ 18.8초였다. 예산이 작으면 같은 시작에 CPU 일 자체가 약 25% 늘었다. 그래서 2배가 넘는다.
- **늘어난 일은 대부분 JIT 쪽이었다.** JIT를 C1(빠르고 가벼운 컴파일러)까지만 쓰게 하면(`-XX:TieredStopAtLevel=1`) 0.5개는 **Started 19.1 ~ 19.3초**(CPU 10.7 ~ 10.8초), 1개는 8.3 ~ 8.6초(CPU 9.4 ~ 9.5초)였다. 비율이 2.3배로 줄었고, CPU 일의 차이도 14%로 줄었다. 시작이 느려지면 C2(최적화 컴파일러)가 시작 시간 안에서 더 많은 메서드를 번역하는 것으로 보인다. 다만 C1만 쓰면 다 뜬 뒤의 최고 속도가 낮다([배포 생명주기 노트 8-4절 C1만 쓰기](../deploy/concept.md#8-4-c1만-쓰기--처음-5초만-빠르다)). 이 노트는 그 대가를 재지 않았다.
- **2개에서 4개로는 15%만 빨라진다.** 시작의 상당 부분은 한 스레드가 순서대로 하는 일(빈 만들기 등)이기 때문으로 보인다. 다만 `--cpus`를 바꾸면 JIT 스레드 수(2 → 3) 같은 JVM 설정도 같이 바뀌어서, 이 15%를 둘로 가르지는 않았다.
- **쿠버네티스의 startupProbe(앱이 다 떴는지 보는 검사. 정해진 시간 안에 성공하지 않으면 컨테이너를 다시 띄운다)와 같이 봐야 한다**([쿠버네티스 문서 "Define startup probes"](https://kubernetes.io/docs/tasks/configure-pod-container/configure-liveness-readiness-startup-probes/#define-startup-probes)). `limits.cpu: 500m`인 파드에서 레포 앱은 Started 44초, 컨테이너가 뜬 때부터는 약 45 ~ 47초(`process running for`)에 뜬다. 프로브는 컨테이너가 뜬 때부터 세니 뒤의 값으로 잡는다. 같은 앱을 맥 호스트(VM 아님)에서 제한 없이 띄우면 Started가 약 5.1초였다([배포 생명주기 노트 7절 시작은 어디서 어디까지](../deploy/concept.md#7-시작은-어디서-어디까지--5초의-내역)). 프로브의 기다리는 시간이 이보다 짧으면, 파드는 뜨는 중에 죽고 다시 뜨기를 되풀이한다. 시작할 때만 CPU를 더 주는 방법(쿠버네티스의 in-place resize, 시작 부스트 도구 등)이 있는 이유다. 이 노트는 그것들을 재지 않았다.

## 11. 할 수 있다 · PR에서 물어볼 것

**할 수 있다** — 이 노트를 끝내면 손으로 할 수 있는 것. 명령은 [런북](runbook.md)에 있다.

- [ ] 노트를 닫고, `-m 1700m --cpus=2` · `-m 1800m --cpus=2` · `-m 2g --cpus=1.5`에서 최대 힙 · GC · 공용 풀 크기를 먼저 적는다. 그다음 `docker run … java -XshowSettings:system -version`(cgroup에서 읽은 CPU · 메모리)과 `java -XX:+PrintFlagsFinal -version | grep -E 'MaxHeapSize|UseSerialGC|UseG1GC|ActiveProcessorCount'`(그 결과)로 맞춰 보고(떠 있는 JVM이면 `jcmd <pid> VM.info`), 틀린 곳을 서버급 조건으로 설명한다(2-2 · 3-1절 · [런북 11절 손으로 확인하기](runbook.md#11-손으로-확인하기)).
- [ ] `./gradlew -q ctrLab -Pscenario=oom`(약 2분)을 돌려 25%는 자바 OOM 뒤 health 200, 90%는 137로 끝나는 줄을 짚는다. 137이 128 + 9(SIGKILL)인 것과 `docker inspect`의 `OOMKilled`로 둘을 가른다(4절 · [런북 4절 oom — 두 가지 죽음](runbook.md#4-oom--두-가지-죽음)).
- [ ] `-Pscenario=native` 출력에서 NMT Total − Java Heap으로 힙 밖 크기를 구하고, 그 값으로 512MB 상자에서 `MaxRAMPercentage`를 몇 %까지 올릴 수 있을지 계산해 4절의 75% · 90% 결과와 맞춰 본다(5절 · [런북 5절 native — 힙 밖 메모리와 페이지 캐시](runbook.md#5-native--힙-밖-메모리와-페이지-캐시)).
- [ ] `-Pscenario=touch`에서 `-Xms400m -Xmx400m`만 준 줄과 `AlwaysPreTouch`를 더한 줄의 `memory.current`를 짚고, 차이를 커밋과 손댐으로 설명한다(2-4 · 7절 · [런북 7절 touch — 예약과 실제로 쓴 것](runbook.md#7-touch--예약과-실제로-쓴-것)).
- [ ] 컨테이너 안에서 `cat /sys/fs/cgroup/cpu.stat`으로 `nr_throttled` · `throttled_usec`을 읽는다. `-Pscenario=burst`(약 21분) 출력의 쿼터 2 · 주기 100ms 줄에서 `8x20`과 `8x30`의 p90을 비교하고, 평균 CPU 그래프에 이 절벽이 안 보이는 이유를 말한다(8절 · [런북 8절 burst — 쿼터의 절벽](runbook.md#8-burst--쿼터의-절벽)).

**PR에서 물어볼 것** — 컨테이너에 올릴 JVM 옵션 · 파드 설정을 쓰거나 리뷰할 때.

**메모리**

- [ ] 힙을 `-Xmx`와 `-XX:MaxRAMPercentage` 중 하나로 정했나? 컨테이너 크기가 바뀌어도 따라가는 쪽은 비율이다 (3-1)
- [ ] 비율을 기본 25%보다 올렸다면, 그 앱의 힙 밖 크기(NMT 커밋 합계 − 힙, 또는 `memory.current` − 힙)를 재고 정했나? 이 노트의 작은 앱은 512MB에서 75%가 살고 90%가 죽었다 (4 · 5)
- [ ] `-XX:+ExitOnOutOfMemoryError`가 있나? 없으면 자바 OOM 뒤 좀비가 헬스 체크를 통과하거나(Serial) 아무 요청에도 답하지 않은 채(G1) 남는다. 덤프를 남긴다면 `-XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=<볼륨 경로>`의 볼륨이 힙 크기만큼 들어가나? (4)
- [ ] Netty · gRPC처럼 direct 버퍼를 많이 쓰는 라이브러리가 있는데 `-XX:MaxDirectMemorySize`를 정했나? (6)
- [ ] `-Xms=-Xmx`로 메모리를 "확보했다"고 보고 있지 않나? 힙이 상자에 들어가는지 시작할 때 알려면 `-XX:+AlwaysPreTouch`다. 대가는 시작 시간이다. 힙이 크고 CPU 쿼터가 작을수록 오래 걸린다(이 노트는 그 시간을 재지 않았다) (7)
- [ ] 메모리 경보가 무엇에 걸려 있나? `container_memory_usage_bytes`(`memory.current`, 페이지 캐시 포함) · `container_memory_working_set_bytes`(쿠버네티스가 축출 판단에 보는 값) · `container_memory_rss`(대략 `anon`)가 다 다르다. 경보는 앱이 쓴 메모리에 건다(지표 이름은 [cAdvisor 문서](https://github.com/google/cadvisor/blob/v0.62.0/docs/storage/prometheus.md) 기준, 대조하지 않았다) (5)
- [ ] 로컬(Docker Desktop · OrbStack)에서 잰 메모리 경계라면 `--memory-swap`을 `-m`과 같게 주고 잰 값인가? (2-6 · 4)

**CPU**

- [ ] 메모리 2GB 아래 · CPU 1개 파드가 Serial로 돈다는 것을 알고 GC를 정했나? 이 노트에서는 일에 따라 Serial이 2배 빠르기도, G1이 20% 빠르기도 했다. 바꿨다면 그 앱으로 쟀나? (3 · 9)
- [ ] `-XX:ActiveProcessorCount`나 `-XX:ParallelGCThreads`가 CPU limit보다 크지 않나? (9)
- [ ] CPU limit 없이 `requests`만 둔 파드라면, JVM이 노드 전체 CPU로 풀을 잡지 않게 `ActiveProcessorCount`로 줄였나? (2-5 · 3-1)
- [ ] CPU limit이 1.5처럼 정수가 아니지 않나? 1.5는 2로 보여서 스레드는 2개분을 만들고 예산은 1.5개분이다 (3-1)
- [ ] 스로틀링을 보고 있나? `nr_throttled` · `throttled_usec`(cAdvisor — 쿠버네티스 노드에서 컨테이너 지표를 모으는 도구 — 로는 `container_cpu_cfs_throttled_periods_total`)가 오르면 평균 CPU가 낮아도 꼬리가 길어진다. 오르면 limit 올리기 · 동시에 CPU를 쓰는 스레드(특히 GC 스레드) 줄이기 · limit 빼기를 검토한다 (8-2)
- [ ] startupProbe의 `failureThreshold × periodSeconds`가 (그 CPU limit에서 컨테이너가 뜬 때부터 잰 시작 시간) × 여유(예: 1.5)보다 큰가? 이 맥에서 레포 앱은 0.5개 쿼터에서 약 45 ~ 47초였다. 시작이 문제면 C1만 쓰기(`-XX:TieredStopAtLevel=1`)가 0.5개에서 시작을 절반 넘게 줄였다(최고 속도와 맞바꿈) (10)

## 12. 핵심 정리 (복습용)

<details>
<summary>1절 답 맞춰 보기 — 이 맥의 OrbStack VM에서 잰 값</summary>

반복 횟수는 오른쪽 칸의 절 표에 있다.

| 질문                             | 잰 값 (이 맥의 OrbStack VM)                                                                                                                                              | 기억할 것                                                                                                                           |
| -------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------ | ----------------------------------------------------------------------------------------------------------------------------------- |
| `-m 512m`이면 힙은?              | 128MB (25%). 256MB면 126MB, 1g면 256MB                                                                                                                                   | 메모리의 4분의 3은 힙이 아니다                                                                                                      |
| GC는 무엇이 되나?                | 1700MB → **Serial**, 1800MB → G1. CPU 1개도 Serial                                                                                                                       | 서버급 = CPU 2개 이상 **그리고** 1792MB 이상. 하이퍼스레드 조건은 JDK 21에서 쓰이지 않는다                                          |
| `--cpus=1.5` · `--cpu-shares`는? | CPU 2개로 올림 · **무시하고 8개**                                                                                                                                        | 쿠버네티스 CPU `requests`만 주면 노드 전체 CPU로 풀을 잡는다                                                                        |
| 실행 중에 제한을 바꾸면?         | `availableProcessors()`는 수십 ms 안에 바뀜                                                                                                                              | 공용 풀은 시작할 때 크기 그대로(잰 값). GC 스레드 · 힙도 그대로(소스 기준)                                                          |
| 누수가 나면 어떻게 죽나?         | Serial 25 · 50 · 75%: 자바 OOM, **프로세스는 살고 health 200**. 80%: 2번 중 1번 137. 85 · 90%: **137**. G1 75%: 자바 OOM 뒤 **요청에 전혀 응답하지 않는** 채로 살아 있음 | 자바 OOM 뒤의 "좀비"가 137보다 찾기 어렵다. `ExitOnOutOfMemoryError`면 종료 코드 3 (4절)                                            |
| 스왑을 열어 두면?                | 90%가 137 대신 자바 OOM (스왑 35 ~ 40MB)                                                                                                                                 | 맥 Docker의 기본값은 운영 노드와 경계가 다르다. `--memory-swap`을 `-m`과 같게                                                       |
| 힙 밖은 얼마?                    | Boot 작은 앱: 약 90MB(Serial) · 125MB(G1). 클래스 38 · JIT 코드 20 · G1 자료 구조 37                                                                                     | 힙 밖이 힙보다 클 수 있다. 몇 %가 안전한지는 앱마다 잰다                                                                            |
| 파일을 1GB 쓰면?                 | `memory.current` 765/768MB, 죽지 않음                                                                                                                                    | 페이지 캐시는 제한에 잡히지만 버려진다. 볼 것은 `anon`                                                                              |
| direct 버퍼 상한을 열면?         | 힙 1MB만 쓰고 **137**                                                                                                                                                    | 힙 그래프에는 아무것도 안 보인다                                                                                                    |
| 스레드 2,000개는?                | 예약 2GB, 실제 59MB                                                                                                                                                      | 상자를 채우는 것은 예약이 아니라 손댄 메모리다                                                                                      |
| `-Xms=-Xmx`면?                   | 커밋 386MB인데 `memory.current` 18MB                                                                                                                                     | `AlwaysPreTouch`를 켜야 시작할 때 차지한다. 그래야 "안 들어간다"를 시작 때 안다. 안 켜면 할당이 힙을 다 손대는 순간 137 (7절)       |
| `--cpus=2` vs cpuset 2개         | CPU 시간 160ms 일: **33ms vs 82ms**. 240ms: p90 **110ms** vs 124ms. 계산량을 고정하면 p50 50 ~ 65 vs 87ms, p90 **101** vs 88ms                                           | 쿼터는 예산 안에서는 빠르고, 넘으면 주기 끝까지 멈춘다. 같은 계산도 여러 CPU에 흩어지면 CPU 시간이 더 들어 예산이 빨리 닳는다 (8절) |
| CPU 1개에서 GC는?                | 살아 있는 데이터가 힙의 40%인 일: Serial 2.8초, G1 5.4초. 4%면 G1 1.9초 · Serial 2.3초. G1 + GC 스레드 8개를 쿼터에서: **8.1 ~ 8.9초**                                   | 어느 GC가 나은지는 일에 달렸다. 쿼터보다 GC 스레드가 많으면 가장 나쁘다 (9절)                                                       |
| CPU 수와 시작 시간               | 레포 앱 Started: 4개 6.4초 · 1개 17.2초 · **0.5개 43.8초**. C1만 쓰면 0.5개 19초                                                                                         | CPU 예산이 작은 파드는 startupProbe를 같이 본다 (10절)                                                                              |

</details>

## 지금은 건너뛰어도 되는 것

| 지금은 건너뛰어도 되는 것                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                        | 언제 볼까                                                                                                                                                                         |
| ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| 하이퍼스레드 조건이 쓰이지 않는 이유 — JDK 21에서 GC를 고르는 일이 CPU 정보를 읽는 일보다 먼저 돈다                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                              | 하이퍼스레드 서버에서 GC 선택이 3-1절 표와 다를 때, JDK를 올릴 때 → [3-2절](#3-2-하이퍼스레드-조건은-쓰이지-않는다)                                                               |
| 인체공학 규칙의 소스 — jdk21u의 `src/hotspot/share/runtime/os.cpp`의 `is_server_class_machine`, `arguments.cpp`의 `set_heap_size`, `share/gc/shared/gcConfig.cpp`의 `select_gc_ergonomically`, `share/runtime/threads.cpp`(`apply_ergo`와 `init_globals`의 순서), `cpu/x86/vm_version_x86.cpp` · `.hpp`(`logical_processor_count`), `share/runtime/abstract_vm_version.cpp`(기본값 1), `share/compiler/compilationPolicy.cpp`(JIT 스레드 수), `share/gc/shared/workerPolicy.cpp`(병렬 GC 스레드 수), `share/utilities/debug.cpp`(종료 코드 3), `os/linux/cgroupUtil_linux.cpp` · `osContainer_linux.hpp`(CPU 수 · 20ms 캐시), `java.base`의 `jdk/internal/misc/VM.java`(direct 버퍼 상한 기본값) | 2-2절 규칙과 다른 값이 나와 직접 확인하고 싶을 때 → <https://github.com/openjdk/jdk21u>                                                                                           |
| JDK-8281181 — CPU shares를 CPU 수 계산에서 뺀 변경(JDK 19, 17 · 11 업데이트에 백포트)                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                            | 옛 JDK에서 `requests`만 준 파드의 CPU 수가 `cpu.weight`를 따라갈 때 → <https://bugs.openjdk.org/browse/JDK-8281181>                                                               |
| JEP 523(JDK 기능 제안 문서) — JDK 27부터 G1이 어디서나 기본 GC. 그 JEP는 최근 릴리스에서 G1의 처리량이 Serial에 가까워지고 네이티브 메모리도 Serial 수준으로 줄었다고 적는다                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                     | JDK를 올릴 때. 3절의 Serial/G1 경계, 5절의 "G1 자료 구조 37MB", 9절의 "G1이 두 배 느림"은 JDK 21 값이다 → <https://openjdk.org/jeps/523>                                          |
| 리눅스 커널 문서 Control Group v2 — `memory.*` · `cpu.*` 파일의 뜻                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                               | 2-1절 표에 없는 cgroup 파일을 읽어야 할 때 → <https://docs.kernel.org/admin-guide/cgroup-v2.html>                                                                                 |
| Docker 문서 Resource constraints — `--memory-swap` 기본값 · `--cpus` · `--cpuset-cpus`                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                           | Docker 옵션을 정확히 확인할 때 → <https://docs.docker.com/engine/containers/resource_constraints/>                                                                                |
| 쿠버네티스 문서 Resource Management for Pods and Containers — requests · limits                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                  | 파드의 requests · limits를 정할 때 → [2-5절](#2-5-쿠버네티스의-requests--limits는-무엇이-되나) · <https://kubernetes.io/docs/concepts/configuration/manage-resources-containers/> |
| 쿠버네티스의 OOM — cgroup v2에서 메모리 OOM 때 컨테이너 안의 프로세스를 모두 죽인다(`memory.oom.group`. 1.28부터 기본, 1.32부터 kubelet의 [`singleProcessOOMKill`](https://kubernetes.io/docs/reference/config-api/kubelet-config.v1beta1/#kubelet-config-k8s-io-v1beta1-KubeletConfiguration)로 끌 수 있다). Docker는 가장 큰 프로세스 하나를 죽인다                                                                                                                                                                                                                                                                                                                                                                                                                                                                          | 쿠버네티스에서 137 뒤 같은 컨테이너의 다른 프로세스까지 같이 죽을 때 → kubernetes/kubernetes PR #117793 <https://github.com/kubernetes/kubernetes/pull/117793>                    |
| 쿼터 주기 · cpuset을 노드에서 고르기 — CPU 관리자 `static` 정책, kubelet의 주기 설정                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                             | 노드 설정을 바꿀 수 있게 됐을 때 → [8-2절](#8-2-읽는-법) "운영에서 고를 수 있는 것"                                                                                               |
| 실행 중에 CPU · 메모리 바꾸기 — 쿠버네티스 in-place 리소스 변경, 시작할 때만 CPU를 더 주는 도구                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                  | 그 기능을 켜려 할 때. 공용 풀 · 힙은 시작 때 크기 그대로다 → [3-3](#3-3-실행-중에-제한을-바꾸면) · [10절](#10-cpu-수와-시작-시간)                                                 |

## 이 노트가 재지 못한 것

- **바쁜 노드에서의 쿼터** — 8절의 쿼터는 VM의 다른 CPU가 비어 있어서 빨랐다. 같은 컨테이너 안의 배경 일(8-3절)만 쟀고, 다른 파드가 노드의 CPU를 다 쓰는 경우는 재지 않았다.
- **실제 앱의 메모리 경계** — 4절은 힙 밖이 가장 작은 앱이다. 클래스가 많은 레포 앱의 `MaxRAMPercentage` 경계는 재지 않았다. 이 VM은 커널 메모리를 매기지 않아(2-6절) 운영 노드의 경계는 더 낮다.
- **요청 단위의 Serial vs G1** — 9절은 처리량만 쟀다. CPU 1 ~ 2개 · 1 ~ 2GB 파드에서 요청 p99가 GC에 따라 어떻게 다른지는 모른다.
- **메모리 압력(PSI, Pressure Stall Information — 자원을 기다리며 멈춘 시간의 비율)** — 페이지 캐시 회수가 앱 지연에 얹히는지 보지 못했다. 이 VM의 커널에는 `memory.pressure` 파일이 없었다.
- **HTTP 요청의 꼬리 지연** — 스로틀링이 요청 p99를 얼마나 늘리는지는 재지 않았다. 부하기와 앱이 같은 맥의 코어 4개를 나눠 써서 기획 단계에서 뺐다.
- **쿠버네티스 자체** — 파드의 여러 단계 cgroup(QoS 등급 · 파드 · 컨테이너)과 컨테이너 전체 OOM kill(위 표). 이 노트는 Docker 한 단계에서 쟀다.
- **RSS와 NMT 합계의 차이** — 5절에서 파일 매핑 약 20MB와 malloc 쪽으로 반쯤 갈랐지만 1회씩이다. 부하 중의 힙 밖은 동시 50개 한 번만 봤다.
- **C1만 쓰기의 대가** — 10절에서 시작은 절반으로 줄었지만, 다 뜬 뒤 처리량이 얼마나 낮은지는 이 쿼터에서 재지 않았다.
- **컨테이너 로그 드라이버** — [관측 비용 노트](../observability/concept.md) 11절이 남긴 질문(수집기가 밀리면 stdout `write`가 막히나)도 재지 않았다.
- **다른 JDK** — 모두 JDK 21.0.13 값이다. 3-2절의 하이퍼스레드 조건도 다른 JDK에서는 다시 확인해야 한다.

## 더 보기

- [런북](runbook.md) — 이 노트의 실험을 다시 돌리는 법과 원본 출력
- [visual](visual.html) — 그림으로 보는 요약
- [검토 기록](review.md) — 3인 검토와 확인 실험
- 실험 코드: [`src/ctr/java/com/example/demo/notes/ctr/`](../../../src/ctr/java/com/example/demo/notes/ctr/README.md)
- 이전 노트 → [배포 생명주기](../deploy/concept.md) — 종료 신호 · 시작 시간. 이 노트의 137과 10절이 거기서 이어진다
- 다음 노트 → [배치가 느릴 때](../profiling/concept.md) — 느린 것이 CPU를 쓰는 건지, 기다리는 건지부터 가른다
- 관련: [관측 비용](../observability/concept.md) — 로그 · 메트릭 · 트레이싱이 요청 하나에 얹는 것
- 용어가 헷갈리면 [용어집](../basics/glossary.md#컨테이너-jvm)
