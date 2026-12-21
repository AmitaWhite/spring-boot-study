# 배포 생명주기 런북 — 실험을 직접 돌려 보기

[concept.md](concept.md)의 숫자를 만든 실험을 처음부터 다시 돌리는 절차다. 명령, 전체 출력, 걸리는 시간, 그리고 결과가 흔들리는 이유를 적었다.

> **먼저 읽으면 좋은 것**
>
> - [concept.md](concept.md) — 이 런북의 결과를 해석한 본문. 특히 2-6절의 고정한 설정
> - [04. 네트워크](../basics/04-network.md) — 소켓 · TCP 연결 · 백로그
> - 용어가 막히면 [용어집](../basics/glossary.md)

> **이 런북의 출력은 어느 실행인가**
>
> - **3 · 5절(inflight · budget)** 은 최종 코드로 2026-12-12 22시 28분부터 다시 돌린 출력이다. 처음 실행(21시 45분)과 숫자가 같은 범위였다. 다시 돌린 이유는 출력 줄이 80칸을 넘어 출력문을 고쳤기 때문이다.
> - **4 · 8 · 9절(lb · startup · jit)** 은 검토에서 실험 코드의 결함이 드러나 고친 뒤 23시부터 다시 돌린 출력이다([review.md](review.md) 1절). lb의 성공 시각 줄만 측정 뒤 80칸에 맞게 나눴다.
> - **6 · 7절(async · breakdown)** 의 본 출력은 21시 45분 실행이다. 합쳐 15분 넘게 걸려 다시 돌리지 않고, 바뀐 출력문과 같은 모양으로 원본 출력을 **스크립트로 다시 그렸다.** 숫자는 그대로다. 바뀐 것은 줄 나눔과 스프링 경고 문장을 "단계 시간 초과(…ms)"로 줄인 것이다. 6절 끝의 검토 뒤 추가 실험(6-1 · 6-2)과 7절의 4회 범위는 23시 실행이다.
> - **10절(모든 주소 확인)** 은 22시 28분 실행이다.

## 목차

- [0. 준비](#0-준비)
- [1. 출력 읽는 법](#1-출력-읽는-법)
- [2. 무엇을 고정했나](#2-무엇을-고정했나)
- [3. inflight — 처리 중 요청](#3-inflight--처리-중-요청)
- [4. lb — LB 흉내와 드레인 지연](#4-lb--lb-흉내와-드레인-지연)
- [5. budget — 종료 예산](#5-budget--종료-예산)
- [6. async — @Async 작업](#6-async--async-작업)
- [7. breakdown — 시작 내역](#7-breakdown--시작-내역)
- [8. startup — 시작 매트릭스](#8-startup--시작-매트릭스)
- [9. jit — C1만 쓸 때 처리량](#9-jit--c1만-쓸-때-처리량)
- [10. 확인 실험 — 모든 주소에 묶으면](#10-확인-실험--모든-주소에-묶으면)
- [11. 문제 해결](#11-문제-해결)
- [12. 한 번에 전부 돌리기 · 걸린 시간](#12-한-번에-전부-돌리기--걸린-시간)
- [13. 정리](#13-정리)

---

## 0. 준비

**필요한 것**

- JDK는 Gradle 툴체인이 알아서 쓴다(JDK 21). Gradle 자체는 JDK 17로 띄운다 — 이 프로젝트의 공통 규칙이다.
- 추가 라이브러리 · Docker · 다운로드는 없다. DB는 H2 파일이다.
- 포트는 실행마다 비어 있는 포트를 골라 쓴다(8080은 피한다). 대상 앱은 `127.0.0.1`에만 묶인다.
- 디스크 여유 약 300MB. 대부분 AppCDS 아카이브(약 92MB)와 jar를 푼 폴더다.
- **다른 무거운 프로그램을 끄고, 전원을 연결한다.** 8 · 9절은 CPU를 오래 쓰는 측정이라 배터리 절전 · 발열에 흔들린다.

이 문서의 명령은 레포 루트(클론한 폴더, `build.gradle`이 있는 곳)에서 실행한다. fish · zsh 모두에서 도는 `env` 형태를 쓴다.

```bash
env JAVA_HOME=$HOME/.sdkman/candidates/java/17.0.18-amzn \
  ./gradlew -q deployLab -Pscenario=inflight
```

`JAVA_HOME` 경로는 이 맥의 sdkman 경로다. 자기 JDK 17 경로로 바꿔 쓴다. 코드 블록 이름이 `bash`여도 명령은 fish · zsh에서 그대로 돈다(`X=값 명령` 꼴과 `$(...)`를 쓰지 않았다).

아래에서는 짧게 `./gradlew -q deployLab ...`으로 적는다. `deployLab`은 먼저 `bootJar`를 만든다(8 · 9절이 그 jar를 쓴다).

**옵션 넘기기** — 각 절의 `--dl.이름=값` 옵션은 `-Pargs='...'` 안에 띄어쓰기로 넣는다. `./gradlew ... --dl.reps=3`처럼 바로 붙이면 Gradle이 자기 옵션으로 읽고 실패한다.

```bash
./gradlew -q deployLab -Pscenario=lb -Pargs='--dl.drains=0,3 --dl.reps=3'
```

**파일 구성**

```text
src/main/java/com/example/demo/notes/deploy/
├── DeployLab.java          진입점. -Pscenario=... 로 실험 고르기
├── common/                 실험 쪽 도구
│   ├── Raw.java            소켓으로 직접 보내는 HTTP 클라이언트 (재시도 없음)
│   ├── Hc.java             JDK HttpClient (재시도 있음)
│   ├── Proc.java           대상 앱을 java 자식 프로세스로 띄우고 신호 보내기
│   ├── Res.java            결과 분류 (성공 · 503 · 거절 · 리셋 · EOF …)
│   └── Opt.java · Text.java
├── lab/                    실험 하나 = 클래스 하나
│   ├── Target.java         셧다운 대상 앱 띄우기 · DB 행 세기
│   ├── InflightLab.java    3절
│   ├── LbLab.java          4절
│   ├── BudgetLab.java      5절
│   ├── AsyncLab.java       6절 · 10절
│   └── StartupLab.java     7 · 8 · 9절
├── target/                 셧다운 대상 앱 (deploy 프로필에서만 켜짐)
│   ├── DeployTargetApp.java
│   ├── TargetController.java · TxWork.java · TargetJobs.java
│   ├── Lifecycle.java      드레인 지연 빈 + 종료 단계 기록
│   └── ExecutorAfterDb.java 실행기가 DataSource 에 의존하게 (6절 마지막 조건)
└── startup/
    ├── StartupBreakdown.java 레포 앱을 단계별 시간 기록과 함께 띄움 (7절)
    └── Hello.java          JVM 만의 비용 (7절)
src/main/resources/deploy-lab.properties  셧다운 대상 앱 설정
```

대상 앱의 로그는 `build/deploy-lab/logs/`, H2 파일은 `build/deploy-lab/db-*`에 남는다. 다시 돌리면 같은 이름은 덮어쓴다.

---

## 1. 출력 읽는 법

- **회차** — `#1`, `#2`처럼 붙는다. 회차마다 대상 앱을 새로 띄우고 DB 폴더도 새로 만든다.
- **실패 종류** — 클라이언트가 본 것을 그대로 분류했다.

| 이름      | 뜻                                                      |
| --------- | ------------------------------------------------------- |
| 연결 거절 | 연결 자체가 안 됨(`ConnectException`). 듣는 소켓이 없다 |
| EOF       | 연결은 됐는데 응답 없이 닫힘                            |
| 리셋      | 상대가 연결을 버림(`Connection reset`, `Broken pipe`)   |
| 503 · 5xx | 서버가 오류 응답을 보냄                                 |
| 시간 초과 | 정해진 시간 안에 응답이 안 옴                           |

- **시각** — 셧다운 실험은 "SIGTERM을 보낸 순간 = 0초" 기준이다. 서버 로그 시각(밀리초)과 실험 쪽 시각을 같은 시계(epoch 밀리초)로 맞춰 한 줄로 섞었다.
- **종료 코드** — 143 = SIGTERM을 받고 정상 종료, 137 = SIGKILL.
- **시작 실험의 시각** — "프로세스를 띄운 순간부터" 바깥에서 잰 값이다. 단, "Started 로그"는 앱이 스스로 적은 `process running for` 값이다.

---

## 2. 무엇을 고정했나

concept 2-6절의 표와 같다. 런북에서 특히 기억할 것만 적는다.

- 대상 앱은 **실험 코드가 `java`로 직접** 띄운다. `bootRun`으로 띄우면 SIGTERM이 Gradle에 가서 결과가 달라진다.
- 셧다운 대상은 `127.0.0.1`에 묶는다(`deploy-lab.properties`). 모든 주소에 묶으면 이 맥에서는 graceful이 2초 늘어난다(10절).
- 셧다운 대상의 `/tx`가 실패할 때 남기는 "잠든 중에 인터럽트됨"은 **실험 코드가 만든 메시지**다(`TxWork`가 `InterruptedException`을 감싼다).
- 시작 실험은 레포 앱의 설정을 그대로 쓰고, `DispatcherServlet` 로그만 INFO로 올리고(학습용 TRACE가 요청마다 로그를 쏟는다) readiness 주소를 켠다.

---

## 3. inflight — 처리 중 요청

```bash
./gradlew -q deployLab -Pscenario=inflight
```

걸리는 시간 약 1분 20초. 옵션: `--dl.reps=3`(회차), `--dl.each=10`(GET · POST 각 개수), `--dl.ms=10000`(요청 길이).

```text
A1. 처리 중 요청 — 10초짜리 GET 10개 + 트랜잭션 POST 10개, 시작 1초 뒤 SIGTERM

조건 · 회차      GET 성공  TX 성공  TX 행  서버 완료  소켓 닫힘  끝나기  코드
graceful #1        10/10    10/10     10      10+10       0.03    9.34   143
    클라이언트: 없음   서버: graceful 완료
graceful #2        10/10    10/10     10      10+10       0.01    9.36   143
    클라이언트: 없음   서버: graceful 완료
graceful #3        10/10    10/10     10      10+10       0.03    9.36   143
    클라이언트: 없음   서버: graceful 완료
immediate #1        0/10     0/10      0        0+0       0.08    0.37   143
    클라이언트: EOF 20   서버: tx 실패 10 · 인터럽트 10
immediate #2        0/10     0/10      0        0+0       0.09    0.40   143
    클라이언트: EOF 20   서버: tx 실패 10 · 인터럽트 10
immediate #3        0/10     0/10      0        0+0       0.09    0.37   143
    클라이언트: EOF 20   서버: tx 실패 10 · 인터럽트 10
graceful-2s #1      0/10     0/10      0        0+0       0.02    2.39   143
    클라이언트: EOF 20   서버: graceful 중단 · tx 실패 10 · 인터럽트 10
graceful-2s #2      0/10     0/10      0        0+0       0.03    2.40   143
    클라이언트: EOF 20   서버: graceful 중단 · tx 실패 10 · 인터럽트 10
graceful-2s #3      0/10     0/10      0        0+0       0.03    2.40   143
    클라이언트: EOF 20   서버: graceful 중단 · tx 실패 10 · 인터럽트 10
tx 실패 원인(로그): IllegalStateException: 잠든 중에 인터럽트됨

GET · TX 성공 = 클라이언트가 200 을 받은 수. TX 행 = 내려간 뒤 DB 에 남은 행.
서버 완료 = 핸들러가 끝까지 간 수 (slow + tx).
소켓 닫힘 = SIGTERM 뒤 새 연결이 처음 거절된 시각(10ms 마다 시도).
끝나기 = 프로세스가 끝날 때까지(초).
코드 143 = SIGTERM 을 받고 정상 종료(128+15).
```

---

## 4. lb — LB 흉내와 드레인 지연

```bash
./gradlew -q deployLab -Pscenario=lb
```

걸리는 시간 약 3분 30초. 옵션: `--dl.reps=5`, `--dl.drains=0,2,4`(드레인 지연 D, 초), `--dl.rate=20`(종류마다 초당 요청 수).

D마다 첫 회차만 시간 순서를 펼친다. "위상"은 직전 LB 확인부터 SIGTERM까지의 시간이다. 회차마다 무작위라 "LB 뺌" 시각이 흔들린다. 이 흉내에서는 거의 **LB 뺌 ≈ 2초 − 위상**이다.

아래는 검토 뒤 고친 코드로 돌린 세 번째 실행(22시 59분)이다. 고친 것은 둘이다. "종료"를 LB가 빼기를 기다린 뒤가 아니라 **따로** 재고(처음 두 실행의 D=0 종료 1.2 ~ 1.7초는 LB 뺌 시각이 섞인 값이었다), 실패가 섞인 종류의 SIGTERM 뒤 성공 시각을 찍는다. 성공 줄은 측정 뒤 80칸에 맞게 한 줄씩 나눴다(숫자는 그대로).

```text
A2. LB 흉내 — readiness 1초 확인 · 2번 연속 실패면 뺌
    종류마다 초당 20건 (등록은 5건)
    칸 = SIGTERM 뒤 실패 / SIGTERM 뒤 보냄

D · 회차   위상  LB 뺌  종료   새연결   keep  HC GET  HC POST   등록
D=0 #1     0.22    1.8   0.4    35/36 36/36   35/36    35/36    9/9
    SIGTERM 뒤 성공 (실패가 섞인 종류만, SIGTERM 기준 초)
      새 연결 GET +0.000
      HttpClient GET +0.000
      HttpClient POST +0.000
    +0.006  서버  readiness → REFUSING_TRAFFIC
    +0.008  서버  컨텍스트 닫기 시작
    +0.010  서버  드레인 지연 시작 (0ms)
    +0.010  서버  드레인 지연 끝
    +0.011  서버  graceful 시작 (듣는 소켓 닫음)
    +0.016  실패  keep-alive GET 첫 실패 (마지막 +1.749)
    +0.016  서버  graceful 완료
    +0.054  실패  새 연결 GET 첫 실패 (마지막 +1.749)
    +0.054  실패  HttpClient POST 첫 실패 (마지막 +1.749)
    +0.054  실패  HttpClient GET 첫 실패 (마지막 +1.749)
    +0.147  실패  @Async 등록 첫 실패 (마지막 +1.749)
    +0.315  서버  빈 파괴
    +0.368  종료  코드 143
    +1.776  LB    대상에서 뺌
D=0 #2     0.13    1.9   0.3    37/37 38/38   37/37    37/37  10/10
D=0 #3     0.39    1.6   0.3    32/32 32/32   32/32    32/32    8/8
D=0 #4     0.37    1.6   0.3    33/33 33/33   33/33    33/33    9/9
D=0 #5     0.05    1.9   0.3    39/39 39/39   39/39    39/39  10/10
D=2 #1     0.03    2.0   2.4     0/40  0/40    0/40     0/40   0/10
    +0.005  서버  readiness → REFUSING_TRAFFIC
    +0.007  서버  컨텍스트 닫기 시작
    +0.009  서버  드레인 지연 시작 (2000ms)
    +1.987  LB    대상에서 뺌
    +2.013  서버  드레인 지연 끝
    +2.016  서버  graceful 시작 (듣는 소켓 닫음)
    +2.023  서버  graceful 완료
    +2.357  서버  빈 파괴
    +2.408  종료  코드 143
D=2 #2     0.09    1.9   2.3     0/38  0/38    0/38     0/38   0/10
D=2 #3     0.55    1.4   2.3     0/29  0/29    0/29     0/29    0/8
D=2 #4     0.53    1.5   2.3     0/30  0/30    0/30     0/30    0/8
D=2 #5     0.07    1.9   2.4     0/39  0/39    0/39     0/39   0/10
D=4 #1     0.09    1.9   4.3     0/39  0/39    0/39     0/39   0/10
    +0.005  서버  readiness → REFUSING_TRAFFIC
    +0.006  서버  컨텍스트 닫기 시작
    +0.009  서버  드레인 지연 시작 (4000ms)
    +1.922  LB    대상에서 뺌
    +4.016  서버  드레인 지연 끝
    +4.019  서버  graceful 시작 (듣는 소켓 닫음)
    +4.027  서버  graceful 완료
    +4.296  서버  빈 파괴
    +4.340  종료  코드 143
D=4 #2     0.22    1.8   4.3     0/36  0/36    0/36     0/36    0/9
D=4 #3     0.42    1.6   4.4     0/32  0/32    0/32     0/32    0/8
D=4 #4     0.83    1.2   4.3     0/24  0/24    0/24     0/24    0/6
D=4 #5     0.37    1.6   4.4     0/33  0/33    0/33     0/33    0/9

실패 종류 (5회 합계)
  D=0  새 연결 GET     보냄 177  연결 거절 176
  D=0  keep-alive GET  보냄 178  연결 거절 158  EOF 20
  D=0  HttpClient GET  보냄 177  연결 거절 176
  D=0  HttpClient POST 보냄 177  연결 거절 176
  D=0  @Async 등록      보냄 46  연결 거절 46
  D=2  새 연결 GET     보냄 176  실패 없음
  D=2  keep-alive GET  보냄 176  실패 없음
  D=2  HttpClient GET  보냄 176  실패 없음
  D=2  HttpClient POST 보냄 176  실패 없음
  D=2  @Async 등록      보냄 46  실패 없음
  D=4  새 연결 GET     보냄 164  실패 없음
  D=4  keep-alive GET  보냄 164  실패 없음
  D=4  HttpClient GET  보냄 164  실패 없음
  D=4  HttpClient POST 보냄 164  실패 없음
  D=4  @Async 등록      보냄 42  실패 없음

위상 = 직전 LB 확인부터 SIGTERM 까지(초). LB 뺌 · 종료 = SIGTERM 부터(초).
SIGTERM 전 실패는 모든 회차에서 0 인지 확인함 (아니면 위 표 옆에 표시).
```

**흔들림** — 세 실행을 나란히 놓으면 이렇다. 위상이 무작위라 회차마다 보내는 개수와 빼는 시각이 다르다. "D=0이면 거의 다 실패, D ≥ 2면 0"은 세 실행이 같았다.

| 실행                     | D=0 LB 뺌   | D=0 새 연결 GET | D=0 등록 | D=2 #1 여유 |
| ------------------------ | ----------- | --------------- | -------- | ----------- |
| 처음 (21시 45분)         | 1.2 ~ 2.0초 | 154/155         | 39/39    | 0.023초     |
| 출력 고친 뒤 (22시 28분) | 1.2 ~ 1.7초 | 144/145         | 37/38    | 0.17초      |
| 검토 뒤 (22시 59분)      | 1.6 ~ 1.9초 | 176/177         | 46/46    | 0.026초     |

"D=2 #1 여유"는 첫 회차의 드레인 끝 − LB 뺌이다(시간 순서는 첫 회차만 찍는다). 세 번 중 두 번이 0.02초대였다. D=2가 이 LB의 최대 빼는 시간(2초)과 같아서다.

---

## 5. budget — 종료 예산

```bash
./gradlew -q deployLab -Pscenario=budget
```

걸리는 시간 약 2분. 옵션: `--dl.reps=3`, `--dl.budgets=10,30`(예산 T, 초).

```text
A5. 종료 예산 — 15초 요청 10개 + @Async 80개(2초씩), SIGTERM 뒤 T초에 SIGKILL

예산 · 회차   요청 성공  작업 행  끝나기(초)  코드  graceful 로그
T=10 #1           0/10    40/80       10.03   137  시작만 · SIGKILL
    등록 응답: 202 accepted=80 rejected=0   요청 실패: EOF 10
T=10 #2           0/10    40/80       10.04   137  시작만 · SIGKILL
    등록 응답: 202 accepted=80 rejected=0   요청 실패: EOF 10
T=10 #3           0/10    40/80       10.03   137  시작만 · SIGKILL
    등록 응답: 202 accepted=80 rejected=0   요청 실패: EOF 10
T=30 #1          10/10    80/80       19.45   143  완료
    등록 응답: 202 accepted=80 rejected=0   요청 실패: 없음
T=30 #2          10/10    80/80       19.42   143  완료
    등록 응답: 202 accepted=80 rejected=0   요청 실패: 없음
T=30 #3          10/10    80/80       19.46   143  완료
    등록 응답: 202 accepted=80 rejected=0   요청 실패: 없음

작업 행 = 끝까지 가서 DB 에 남은 @Async 작업.
코드 137 = SIGKILL(128+9), 143 = SIGTERM 정상 종료(128+15).
```

---

## 6. async — @Async 작업

```bash
./gradlew -q deployLab -Pscenario=async
```

걸리는 시간 약 13분(await · 단계 60초 조건이 회차마다 50초씩 쓴다). 옵션: `--dl.reps=3`, `--dl.conds=1,3`(조건 번호, 1부터. 표의 순서).

조건 번호는 기본 100(1) · 기본 200(2) · await 60s 100(3) · await 60s 200(4) · 가상 스레드 100(5) · 단계 60s 200(6) · await + DB 의존 200(7)이다.

```text
A4. @Async 작업 — N개(2초 ± 0.5초) 등록 0.3초 뒤 SIGTERM

조건 · N · 회차         202 받음  DB 행  인터럽트  끝나기(초)  코드
기본 · 100 #1               100    100         0       26.15   143
기본 · 100 #2               100    100         0       26.38   143
기본 · 100 #3               100    100         0       26.56   143
기본 · 200 #1               200    117         8       30.41   143
    작업 실패 1
    단계 시간 초과(30000ms): [applicationTaskExecutor]
기본 · 200 #2               200    120         8       30.38   143
    단계 시간 초과(30000ms): [applicationTaskExecutor]
기본 · 200 #3               200    114         8       30.35   143
    작업 실패 4
    단계 시간 초과(30000ms): [applicationTaskExecutor]
await 60s · 100 #1          100      0         0       26.33   143
    작업 실패 100
await 60s · 100 #2          100      0         0       26.08   143
    작업 실패 100
await 60s · 100 #3          100      0         0       24.54   143
    작업 실패 100
await 60s · 200 #1          200      0         0       51.22   143
    작업 실패 200
await 60s · 200 #2          200      0         0       51.10   143
    작업 실패 200
await 60s · 200 #3          200      0         0       50.46   143
    작업 실패 200
가상 스레드 · 100 #1        100      0         0        0.10   143
가상 스레드 · 100 #2        100      0         0        0.10   143
가상 스레드 · 100 #3        100      0         0        0.09   143
단계 60s · 200 #1           200    200         0       51.58   143
단계 60s · 200 #2           200    200         0       51.33   143
단계 60s · 200 #3           200    200         0       51.39   143
await+DB 의존 · 200 #1      200    200         0       51.79   143
await+DB 의존 · 200 #2      200    200         0       51.29   143
await+DB 의존 · 200 #3      200    200         0       51.08   143

202 받음 = 등록된 작업 수. DB 행 = 끝까지 간 작업 수.
둘의 차이가 소리 없이 사라진 일이다.
```

"작업 실패"의 원인은 대상 로그에서 볼 수 있다.

```bash
grep -h 'job-failed' build/deploy-lab/logs/a4-await-100-1.log | head -3
```

모두 `CannotGetJdbcConnectionException: Failed to obtain JDBC Connection`이다(DB 풀이 먼저 닫힘, concept 6-2절).

### 6-1. 검토 뒤 추가 — 가상 스레드 + await-termination

검토자가 "가상 스레드에 기다리기를 켠 대조군이 없다"고 짚어 추가로 돌렸다(약 1분). `--dl.server=`로 대상 앱에 설정을 더 넘긴다. 여러 번 줄 수 있고, `-Pargs` 안에서는 줄을 바꿔도 된다(fish · zsh 모두 따옴표 안의 줄바꿈을 그대로 넘긴다).

```bash
./gradlew -q deployLab -Pscenario=async -Pargs='--dl.conds=5
  --dl.server=--spring.task.execution.shutdown.await-termination=true
  --dl.server=--spring.task.execution.shutdown.await-termination-period=60s'
```

```text
A4. @Async 작업 — N개(2초 ± 0.5초) 등록 0.3초 뒤 SIGTERM

조건 · N · 회차         202 받음  DB 행  인터럽트  끝나기(초)  코드
가상 스레드 · 100 #1        100      0         0        2.22   143
    작업 실패 100
가상 스레드 · 100 #2        100      0         0        2.25   143
    작업 실패 100
가상 스레드 · 100 #3        100      0         0        2.24   143
    작업 실패 100

202 받음 = 등록된 작업 수. DB 행 = 끝까지 간 작업 수.
둘의 차이가 소리 없이 사라진 일이다.
```

이번에는 2.2초를 기다렸지만(처음 쉼표 꼴 명령으로 돌린 3회도 2.20 ~ 2.23초 · 0행) 100개 모두 `CannotGetJdbcConnectionException`으로 실패했다. 로그에서 순서를 보면 이렇다(1회차).

```text
EV 1797084776988 context-closed
23:12:57.020 ... HikariPool-1 - Shutdown initiated...
23:12:57.053 ... HikariPool-1 - Shutdown completed.
EV 1797084777054 destroy
EV 1797084778177 job-failed 50 CannotGetJdbcConnectionException: ...
```

### 6-2. 검토 뒤 추가 — 빈이 만들어진 순서

concept 6-2절의 설명(만든 순서의 반대로 없앤다)이 이 앱에서 맞는지, 빈 생성 로그를 켜고 await 60s · 100을 한 번 돌렸다(약 30초).

```bash
./gradlew -q deployLab -Pscenario=async -Pargs='--dl.conds=3 --dl.reps=1
  --dl.server=--logging.level.org.springframework.beans.factory=DEBUG'
```

```bash
grep -nE "singleton bean '(dataSource|applicationTaskExecutor)'" \
  build/deploy-lab/logs/a4-await-100-1.log
```

출력(가운데를 줄임):

```text
145:23:13:14.674 DEBUG ... singleton bean 'applicationTaskExecutor'
158:23:13:14.702 DEBUG ... singleton bean 'dataSource'
```

실행기가 DataSource보다 먼저 만들어졌다(`DefaultListableBeanFactory` 하나만 켠 처음 실행도 같은 순서, 0.03초 차이). 그래서 빈 파괴 때는 DataSource가 먼저 없어진다.

---

## 7. breakdown — 시작 내역

```bash
./gradlew -q deployLab -Pscenario=breakdown
```

걸리는 시간 약 20초. JVM만의 비용(`Hello`, 5회)을 잰 뒤 레포 앱을 `BufferingApplicationStartup`과 함께 두 번 띄운다(첫 번은 데우기, 둘째 번을 출력).

```text
B1. 시작 내역
JVM 만 (main 하나 찍고 끝): 0.062 (0.061~0.062)초, 5회
jvm-to-main-ms 70
main-to-ready-ms 5088
classes 16718
beans 463
top 30 spring.boot.application.starting
top 231 spring.boot.application.environment-prepared
top 0 spring.boot.application.context-prepared
top 1 spring.boot.application.context-loaded
top 4357 spring.context.refresh
top 58 spring.boot.application.started
top 0 spring.boot.application.ready
bean 1503 &entityManagerFactory
bean 363 &customerRepository
bean 228 dataLoader
bean 101 tomcatServletWebServerFactory
bean 57 webMvcObservationFilter
bean 57 &stockRepository
bean 51 healthEndpointWebMvcHandlerMapping
bean 46 healthEndpointGroupsBeanPostProcessor
bean 41 requestMappingHandlerAdapter
bean 34 requestMappingHandlerMapping
bean 27 servletEndpointRegistrar
bean 25 standardJacksonObjectMapperBuilderCustomizer
bean-sum 2887 256
```

- `top` = 스프링 부트의 큰 단계, `bean` = 빈 하나를 만드는 데 든 시간 상위 12개. **그 빈을 만들다 함께 만든 다른 빈의 시간이 들어 있다**(처음 초안에는 "뺐다"고 거꾸로 적었다).
- `&`가 붙은 이름은 팩토리 빈이다(`entityManagerFactory`를 만드는 빈).
- `bean-sum 2887 256` = 다른 빈 안에서 만들어지지 않은 바깥 빈 256개의 합 2,887ms. 나머지(refresh 4,357ms와의 차이)는 빈 정의 읽기, 설정 처리, Tomcat 시작 같은 빈 밖의 일이다.

**검토 뒤 세 번 더** — "1회뿐"이라는 지적에 23시에 세 번 더 돌렸다(각 약 30초). 처음 기록과 합쳐 4회의 범위는 이렇다. 가장 느린 리포지토리는 처음엔 `customerRepository`, 세 번은 `stockRepository`였다.

| 항목                     |  처음 |     2 |     3 |     4 |
| ------------------------ | ----: | ----: | ----: | ----: |
| main → ready (ms)        | 5,088 | 5,246 | 5,099 | 5,095 |
| `spring.context.refresh` | 4,357 | 4,516 | 4,371 | 4,363 |
| `&entityManagerFactory`  | 1,503 | 1,491 | 1,475 | 1,486 |
| 가장 느린 리포지토리     |   363 |   357 |   371 |   377 |
| `dataLoader`             |   228 |   227 |   233 |   232 |
| `bean-sum`               | 2,887 | 2,868 | 2,871 | 2,890 |

---

## 8. startup — 시작 매트릭스

```bash
./gradlew -q deployLab -Pscenario=startup
```

걸리는 시간 약 18분. 옵션: `--dl.reps=10`, `--dl.fatreps=10`(fat jar 조건 회차), `--dl.rest=2000`(실행 사이 쉼, ms), `--dl.tput=5`(처리량 잴 초), `--dl.only=cds,lazy`(조건 고르기).

처음에 jar를 풀고(`build/deploy-lab/app`), AppCDS 학습 실행을 한 뒤 `-Xshare:on`으로 아카이브를 실제로 쓰는지 확인한다. 이미 있으면 다시 만들지 않는다. 다시 만들려면 `build/deploy-lab/app`과 `build/deploy-lab/app.jsa`를 지운다(12절의 스크립트가 그렇게 한다).

아래는 검토 뒤 고친 코드(라운드마다 순서를 섞음 · 실행 사이 2초 쉼 · fat jar도 모든 라운드 · 첫 탐침 열 · ③ 같은 라운드 비교)의 출력이다(23시 13분, 18분 25초). 처음 실행(21시 45분, "한 칸씩 밀기")의 숫자는 [review.md](review.md) 1절에 있다.

```text
jar 풀기: 코드 0, 0.9초
CDS 학습 실행: 코드 0, 10.6초, 아카이브 91.8MB
CDS 확인(-Xshare:on): 코드 0 — 아카이브를 쓴다
CDS 아카이브: 91.8MB
B2. 시작 매트릭스 — 라운드 11개(첫 라운드 버림)
    라운드마다 조건 순서를 섞음(시드 고정), 실행 사이 2.0초 쉼
  라운드 0: ext 5.47 cds 3.10 fat 7.19 lazy 6.28 c1 4.57 cds+l 3.34 tcp 5.22
  라운드 1: fat 6.40 cds 3.47 c1 5.17 lazy 4.86 cds+l 3.22 ext 5.26 tcp 4.93
  라운드 2: lazy 4.84 tcp 5.13 ext 4.99 fat 7.03 cds+l 3.42 c1 5.43 cds 3.21
  라운드 3: tcp 4.83 ext 5.33 fat 6.32 c1 5.59 lazy 4.77 cds+l 3.32 cds 3.12
  라운드 4: ext 5.30 c1 4.44 lazy 4.77 cds 3.32 tcp 4.80 cds+l 3.12 fat 6.84
  라운드 5: c1 5.87 cds+l 3.30 cds 3.17 lazy 5.30 tcp 5.11 ext 4.93 fat 6.93
  라운드 6: tcp 5.78 c1 4.47 cds+l 3.32 lazy 5.18 fat 6.80 cds 3.65 ext 5.82
  라운드 7: c1 4.73 tcp 5.26 lazy 4.79 fat 6.91 cds 3.59 cds+l 2.91 ext 5.43
  라운드 8: fat 6.30 lazy 6.02 cds 3.50 ext 5.91 cds+l 3.23 tcp 5.48 c1 4.66
  라운드 9: cds 3.15 tcp 4.92 cds+l 3.07 fat 6.91 ext 5.30 lazy 4.83 c1 4.47
  라운드 10: ext 5.26 c1 4.66 tcp 4.78 cds+l 3.49 cds 3.15 lazy 5.08 fat 6.95

① 시간 (초, 프로세스 spawn 부터) — 중앙값 (최소~최대)
조건                    포트 열림         Started 로그      ready
fat jar 그대로          6.69 (6.13~6.83)  6.68 (6.12~6.82)  6.88 (6.30~7.03)
추출한 jar (기준)       5.15 (4.79~5.74)  5.14 (4.78~5.73)  5.30 (4.93~5.91)
추출 · 포트만 확인      5.02 (4.78~5.78)  5.01 (4.78~5.77)  -
+ AppCDS                3.13 (2.96~3.47)  3.13 (2.96~3.47)  3.27 (3.12~3.65)
+ lazy 초기화           4.46 (4.36~5.56)  4.67 (4.59~5.79)  4.85 (4.77~6.02)
+ AppCDS + lazy         2.92 (2.56~3.15)  3.11 (2.76~3.34)  3.26 (2.91~3.49)
+ C1만 (Tiered=1)       4.55 (4.30~5.70)  4.54 (4.28~5.69)  4.70 (4.44~5.87)
  Started 로그 = "process running for" 값(JVM 이 뜬 뒤부터).
  포트 · ready 는 바깥 시계.

② 첫 요청과 대가 — 중앙값
조건                  첫 탐침 첫 greet 첫 health 2~21번 처리량  RSS  커피
                         (ms)    (ms)      (ms)   (ms) (건/초) (MB)  적재
fat jar 그대로            173       6        22    1.7   5772  305    함
추출한 jar (기준)         131       5        18    1.7   5757  288    함
추출 · 포트만 확인          -      95         -      -      -    -    함
+ AppCDS                  128       5        19    1.8   5852  295    함
+ lazy 초기화             393       6        19    1.7   5813  298 안 함
+ AppCDS + lazy           314       6        18    1.8   5921  293 안 함
+ C1만 (Tiered=1)         136       7        20    1.5   7261  258    함
  첫 탐침 = 거절되지 않은 첫 readiness 요청 = 앱이 받은 첫 HTTP 요청.
  첫 greet = ready 직후 첫 GET /greeting (포트만 확인 조건은 포트가 열린 직후).
  첫 health = 첫 GET /actuator/health (DB 확인 포함).
  2~21번 = 그 뒤 /greeting 20번.
  처리량 = keep-alive 연결 4개로 5초 동안 /greeting. RSS = ready 1초 뒤.
  커피 적재 = DataLoader(@PostConstruct)가 INSERT 를 했는가.
  각 회차 값: startup-runs.tsv (build/deploy-lab 기준)

③ 같은 라운드의 추출한 jar 와 비교 — ready (포트만 확인은 포트)
  fat jar 그대로        +1.51초 (+28%, +7 ~ +41%)  빠른 회차 0/10
  추출 · 포트만 확인    -0.20초 (-4%, -7 ~ +7%)  빠른 회차 7/10
  + AppCDS              -2.04초 (-37%, -41 ~ -34%)  빠른 회차 10/10
  + lazy 초기화         -0.43초 (-8%, -12 ~ +7%)  빠른 회차 8/10
  + AppCDS + lazy       -2.11초 (-40%, -46 ~ -32%)  빠른 회차 10/10
  + C1만 (Tiered=1)     -0.65초 (-12%, -23 ~ +19%)  빠른 회차 7/10
```

**흔들림** — 같은 조건 10번의 최소 ~ 최대가 0.5 ~ 1.4초 벌어졌다(AppCDS 0.53초가 가장 좁고 C1 1.43초가 가장 넓다). 순서를 섞어도 앞 실행의 영향은 남는다. fat jar 바로 뒤의 AppCDS는 3.47 ~ 3.65초, 다른 때는 3.12 ~ 3.50초였다. C1은 4.4 ~ 4.7초와 5.2 ~ 5.9초 두 무리로 갈렸고, 느린 무리 넷 중 둘이 fat jar 바로 뒤였다. 버린 라운드 0은 조건마다 −0.16 ~ +1.43초 달랐다(lazy가 +1.43초로 가장 컸다). ③의 "같은 라운드 비교"가 이런 흔들림을 얼마간 덜어 준다. 회차별 값과 바로 앞 조건(`prev` 열)은 `startup-runs.tsv`에 있다.

---

## 9. jit — C1만 쓸 때 처리량

```bash
./gradlew -q deployLab -Pscenario=jit
```

걸리는 시간 약 7분. 옵션: `--dl.reps=3`, `--dl.sec=60`(잴 시간). 8절의 jar 풀기 · CDS 준비를 먼저 확인하므로 "CDS 확인 · CDS 아카이브" 두 줄이 먼저 나온다(아래 출력에서는 뺐다). jar가 새로 빌드됐으면 풀기 · 학습 줄도 나온다.

아래는 검토 뒤 순서를 번갈게 고친 코드의 출력(23시 5분)이다. 처음 실행(늘 기준 → C1 순서)은 30 ~ 60초 구간이 기준 10,500 ~ 10,760, C1 7,720 ~ 7,820이었다. 두 실행 모두 C1이 정상 상태에서 약 30% 낮았다.

```text
B3. C1 만 쓰면 — ready 뒤 60초 동안 처리량 (건/초, 5초 구간), 3회
구간(초)     5    10    15    20    25    30    35    40    45    50    55    60
기준      5093  8096  9772 10235 10324 10377 10263 10363 10406 10485 10546 10666
C1 만     7259  7576  7478  7125  7225  7032  7355  7325  7300  7595  7576  7698
  값 = 3회 중앙값. 기준 = 추출한 jar, 기본 JIT(C1 → C2).
  회차마다 순서를 번갈아 돌림(짝수 회차 기준 먼저). 실행 사이 5초 쉼.
  20~60초 평균 (회차별):
    기준      10185  10477  10521
    C1 만      7336   7081   7465
  각 회차 구간 값: jit-runs.tsv (build/deploy-lab 기준)
```

---

## 10. 확인 실험 — 모든 주소에 묶으면

concept 2-6절의 "이 맥에서만 보인 2초"를 확인한 실행이다. `--dl.server=`는 대상 앱에 스프링 설정을 덧붙인다.

```bash
./gradlew -q deployLab -Pscenario=async \
  -Pargs='--dl.conds=5 --dl.server=--server.address=0.0.0.0'
```

```text
A4. @Async 작업 — N개(2초 ± 0.5초) 등록 0.3초 뒤 SIGTERM

조건 · N · 회차         202 받음  DB 행  인터럽트  끝나기(초)  코드
가상 스레드 · 100 #1        100     90         0        2.38   143
    작업 실패 10
가상 스레드 · 100 #2        100     86         0        2.37   143
    작업 실패 14
가상 스레드 · 100 #3        100     85         0        2.36   143
    작업 실패 15

202 받음 = 등록된 작업 수. DB 행 = 끝까지 간 작업 수.
둘의 차이가 소리 없이 사라진 일이다.
```

(출력문을 고치기 전 실행이라, 마지막 설명 줄은 6절과 같은 모양으로 다시 그렸다.)

graceful에 걸린 시간은 대상 로그에서 본다. 3회 2.017 ~ 2.019초였다(127.0.0.1에서는 graceful 시작 → 완료가 0.01초 안).

```bash
grep -h 'Commencing graceful\|Graceful shutdown complete' \
  build/deploy-lab/logs/a4-vt-100-*.log | cut -c1-12
```

```text
22:28:15.954
22:28:17.973
22:28:22.250
22:28:24.267
22:28:28.437
22:28:30.455
```

이 확인 실험은 6절 가상 스레드 조건과 **같은 로그 이름**(`a4-vt-100-*.log`)을 쓴다. 위 로그는 확인 실험의 것이다.

---

## 11. 문제 해결

| 증상                                                                    | 원인 · 해결                                                                                                          |
| ----------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------- |
| 대상이 안 떠서 "app-ready 를 기다리다 시간 초과"                        | `build/deploy-lab/logs/`의 해당 로그를 본다. 포트 충돌이면 다시 돌린다(포트는 매번 새로 고름)                        |
| 6절 가상 스레드 조건이 0.1초가 아니라 2.4초에 끝나고 85 ~ 90개가 남는다 | 대상이 모든 주소에 묶였다(10절). `deploy-lab.properties`의 `server.address=127.0.0.1`을 확인                         |
| 8절 cds 조건이 기준과 같은 시간                                         | 아카이브를 못 쓰고 있다. 출력 첫 줄의 "CDS 확인" 코드가 0인지 본다. jar를 다시 만들었으면 `app` · `app.jsa`를 지운다 |
| 8 · 9절 숫자가 위보다 크게 느림                                         | 배터리 · 발열 · 다른 프로그램. 전원을 연결하고 다른 프로그램을 끈다                                                  |
| 실험 도중 Ctrl-C로 끊은 뒤 java가 남아 있음                             | `ps -ef \| grep DeployTargetApp`으로 PID를 찾아 `kill <PID>`                                                         |

---

## 12. 한 번에 전부 돌리기 · 걸린 시간

이 노트의 출력은 아래 순서로 한 번에 돌렸다(bash 스크립트, 2026-12-12 21:45 ~ 22:27, 전원 연결, 스왑 사용량 변화 없음).

```bash
rm -rf build/deploy-lab/app build/deploy-lab/app.jsa
for s in inflight lb budget async breakdown startup jit
  env JAVA_HOME=$HOME/.sdkman/candidates/java/17.0.18-amzn \
    ./gradlew -q --offline deployLab -Pscenario=$s > $s.txt 2>&1
end
```

(fish 문법이다. zsh에서는 `for s in ...; do ...; done`으로 쓴다.)

| 실험      |   걸린 시간 |
| --------- | ----------: |
| inflight  |        78초 |
| lb        |       211초 |
| budget    |       117초 |
| async     |       785초 |
| breakdown |        17초 |
| startup   |       873초 |
| jit       |       407초 |
| **합계**  | **약 41분** |

---

## 13. 정리

실험이 남기는 것은 `build/deploy-lab/` 하나다. 대상 앱은 실험이 끝날 때 모두 내려간다.

```bash
rm -rf build/deploy-lab
```

`./gradlew clean`을 해도 같이 지워진다.
