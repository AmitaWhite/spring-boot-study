# TCP 연결이 느릴 때 — 런북

[concept.md](concept.md)의 실험을 돌리는 절차와, 2026-12-24 오전에 이 맥에서 얻은 출력이다. 1 ~ 3회차는 09:36:24 ~ 09:38:55에 차례로 돌렸다. 나머지는 같은 날 오전에 따로 돌렸고, 검토 뒤 확인 실험(⑤ · ⑥ · ② 아래 · ⑦ 아래)은 10시께 돌렸다. 시간 값은 기계와 그날의 부하에 따라 달라진다. **모양**을 본다. 40ms 계단이 있나, 몇 번째에서 멈추나, 몇 초 계단으로 들어가나.

검토자가 스크래치 코드로 따로 돌린 실험은 "검토자 실험"이라고 적고, 원본은 [review.md](review.md)에 모았다.

## 목차

- [준비](#준비)
- [파일](#파일)
- [명령과 옵션](#명령과-옵션)
- [환경값](#환경값)
- [① 작은 쓰기 두 번 — Nagle](#-작은-쓰기-두-번--nagle)
- [② 요청마다 새 연결 — 20,000번](#-요청마다-새-연결--20000번)
- [③ TIME_WAIT 지켜보기](#-time_wait-지켜보기)
- [④ 포트 범위 1,000개](#-포트-범위-1000개)
- [⑤ 천천히 보내기 — 초당 400번](#-천천히-보내기--초당-400번)
- [⑥ 목적지마다 따로인가 — PerDest](#-목적지마다-따로인가--perdest)
- [⑦ accept 대기열 — 타임아웃 3초](#-accept-대기열--타임아웃-3초)
- [⑧ 타임아웃 없이](#-타임아웃-없이)
- [⑨ tcp_abort_on_overflow=1](#-tcp_abort_on_overflow1)
- [⑩ 2.5초마다 accept](#-25초마다-accept)
- [단서 — 확인한 것과 추론](#단서--확인한-것과-추론)
- [걸린 시간 · 정리](#걸린-시간--정리)

## 준비

- Docker. 이 맥은 OrbStack이다. 이미지 `eclipse-temurin:21-jdk`(477MB)를 쓴다. 이 노트는 이미 받아 둔 이미지를 썼다. 없으면 [컨테이너 JVM 런북 0절](../container-jvm/runbook.md#0-준비)처럼 한 번 받는다. 다른 이미지는 쓰지 않는다.
- Gradle은 JAVA_HOME 17로 띄우고, 실험 코드는 툴체인 JDK 21로 빌드된다(레포 규칙). fish · zsh 모두에서 도는 `env` 형태는 컨테이너 JVM 런북 0절에 있다. 아래에서는 짧게 `./gradlew -q tcpLab ...`으로 적는다.
- 새 의존성은 없다. 소스 세트 `tcp`(`src/tcp/java`)에 클래스 넷만 있다.
- 포트는 컨테이너 **안**의 9090 · 9091(Churn · Backlog · PerDest)과 빈 포트(Nagle)만 쓴다. 컨테이너 밖으로 열지 않는다. 맥의 8080은 건드리지 않는다.
- 명령은 레포 루트(`build.gradle`이 있는 곳)에서 친다.

**`tcpLocal`로 Churn · Backlog · PerDest를 돌리지 않는다.** 이 노트는 맥에서 `Nagle`만 돌렸다. `Churn`을 맥에서 돌리면 맥의 임시 포트를 쓴다. 부모 노트가 피한 바로 그 일이다. 게다가 `Churn`의 TIME_WAIT 세기는 Linux의 `/proc/net/tcp`를 읽어서, 맥에서는 `(Linux가 아니라 셀 수 없음)`만 찍힌다.

## 파일

모두 `src/tcp/java/com/example/demo/notes/tcp/` 아래에 있다.

| 파일           | 절  | 하는 일                                                                   |
| -------------- | --- | ------------------------------------------------------------------------- |
| `Nagle.java`   | 2   | 머리 100B + 몸 100B를 쓰고 1B 답을 기다리기 200번                         |
| `Churn.java`   | 3   | 1B 요청 n번. 요청마다 새 연결 · 연결 하나, 먼저 닫는 쪽, 속도를 고른다    |
| `PerDest.java` | 3-4 | 9090 → 9091 → 9090 순서로 연결을 열고 닫기를 실패할 때까지                |
| `Backlog.java` | 4   | 대기열을 작게 잡고 accept를 안 하거나 느리게. 연결 `backlog + 4`번을 시도 |

인자는 이렇다.

| 클래스    | 인자 (띄어쓰기로 나눈다)                                                                             |
| --------- | ---------------------------------------------------------------------------------------------------- |
| `Nagle`   | `split` · `nodelay` · `one` · `buffered` 중 하나. 없으면 `split`                                     |
| `Churn`   | 횟수, `new` 또는 `keep`, `client` 또는 `server`, 지켜볼 초(0 = 안 봄), 초당 요청 수(0 = 최대한 빨리) |
| `PerDest` | 목적지마다 최대 시도 수. 없으면 300                                                                  |
| `Backlog` | 대기열 길이, connect 타임아웃 ms(0이면 안 건다), accept 간격 ms(0이면 안 받는다)                     |

## 명령과 옵션

```bash
./gradlew -q tcpLab -Pmain=Nagle -Pargs=split
./gradlew -q tcpLab -Pmain=Churn -Pargs='20000 new client'
./gradlew -q tcpLab -Pmain=Churn -Pargs='5000 new client' \
  -Psysctl='net.ipv4.ip_local_port_range=50000 50999'
./gradlew -q tcpLab -Pmain=Backlog -Pargs='2 3000 0'
./gradlew -q tcpLocal -Pmain=Nagle -Pargs=split
```

| 옵션       | 뜻                                                                     |
| ---------- | ---------------------------------------------------------------------- |
| `-Pmain`   | 돌릴 클래스(`Nagle` · `Churn` · `PerDest` · `Backlog`). 없으면 `Nagle` |
| `-Pargs`   | 클래스에 넘길 인자. 띄어쓰기로 나눈다. 여러 개면 작은따옴표로 묶는다   |
| `-Psysctl` | `tcpLab`만. 컨테이너에 줄 `--sysctl 키=값`. 여러 개는 쉼표로 구분한다  |

`-Psysctl`은 쉼표로만 나눈다. 값 안의 띄어쓰기는 그대로 `--sysctl` 인자 하나에 들어간다(셸을 거치지 않는다, [build.gradle](../../../build.gradle) tcp 블록). 그래서 `'net.ipv4.ip_local_port_range=50000 50999'`처럼 작은따옴표로 묶어 띄어쓰기를 지키고, 둘 이상이면 `'키1=값1,키2=값2'`로 쓴다.

`tcpLab`이 하는 일은 이렇다.

```text
docker run --rm --name tcp-lab-<main 소문자> [--sysctl 키=값 ...]
  -v build/classes/java/tcp:/app:ro  eclipse-temurin:21-jdk
  java -cp /app com.example.demo.notes.tcp.<main> <args ...>
```

- `tcpClasses`가 먼저 돌아 클래스를 컴파일하고, 그 폴더를 읽기 전용으로 붙인다. 이미지를 새로 만들지 않는다.
- `--rm`이라 끝나면 컨테이너가 지워진다. `--sysctl`로 바꾼 값도 그 컨테이너와 함께 사라진다. 맥이나 다른 컨테이너에는 영향이 없다.
- 컨테이너 이름이 `tcp-lab-<클래스>`로 고정이라, 같은 클래스를 동시에 두 개 돌릴 수는 없다.

`tcpLocal`은 같은 클래스를 맥에서 바로 돌린다(툴체인 JDK 21).

## 환경값

컨테이너의 기본 TCP 설정을 이렇게 읽는다. `ss` · `sysctl` · `nstat` 명령은 이 이미지에 없어서 `/proc/sys`를 직접 읽는다.

```bash
docker run --rm -w /proc/sys/net/ipv4 eclipse-temurin:21-jdk \
  grep . ip_local_port_range tcp_tw_reuse tcp_max_tw_buckets \
  tcp_syn_retries tcp_syn_linear_timeouts tcp_abort_on_overflow \
  tcp_fin_timeout
docker run --rm eclipse-temurin:21-jdk uname -r
```

```text
ip_local_port_range:32768	60999
tcp_tw_reuse:2
tcp_max_tw_buckets:16384
tcp_syn_retries:6
tcp_syn_linear_timeouts:4
tcp_abort_on_overflow:0
tcp_fin_timeout:60
7.2.12-orbstack-00394-gbecdd6130068
```

| 설정 (`net.ipv4.`)        | 값            | 뜻                                                                                                           | 절  |
| ------------------------- | ------------- | ------------------------------------------------------------------------------------------------------------ | --- |
| `ip_local_port_range`     | 32768 ~ 60999 | 임시 포트 범위. 28,232개                                                                                     | 3-3 |
| `tcp_tw_reuse`            | 2             | TIME_WAIT 포트를 새 연결에 다시 쓰는지. 2는 루프백 연결에서만, 1초 지난 것을                                 | 3-4 |
| `tcp_max_tw_buckets`      | 16,384        | TIME_WAIT 소켓을 최대 몇 개까지 두나. 넘으면 바로 지운다                                                     | ②   |
| `tcp_syn_retries`         | 6             | connect의 SYN 재전송 횟수. 이 커널 기본값(6 · 4)에서 실제 재전송은 10번이었다(4-3)                           | 4-2 |
| `tcp_syn_linear_timeouts` | 4             | 처음 몇 번을 1초 간격으로 보내나. 커널 코드에서 재전송 상한에 더해진다                                       | 4-3 |
| `tcp_abort_on_overflow`   | 0             | 핸드셰이크 마지막 ACK를 받았는데 accept 대기열이 찼을 때 RST를 보내나. SYN 단계에서 버리는 경우와는 상관없다 | ⑨   |
| `tcp_fin_timeout`         | 60            | FIN_WAIT_2 상태를 기다리는 시간. 이름과 달리 TIME_WAIT의 길이를 정하는 값이 아니다                           | —   |

같은 이미지의 `net.core.somaxconn`(listen 대기열 상한)은 4096이었다. 맥(OrbStack VM)의 커널 하나를 모든 컨테이너가 같이 쓴다. 커널 버전은 같고, netns마다 따로인 설정만 컨테이너별로 바뀐다.

## ① 작은 쓰기 두 번 — Nagle

```bash
./gradlew -q tcpLab -Pmain=Nagle -Pargs=split
./gradlew -q tcpLab -Pmain=Nagle -Pargs=nodelay
./gradlew -q tcpLab -Pmain=Nagle -Pargs=one
./gradlew -q tcpLocal -Pmain=Nagle -Pargs=split
./gradlew -q tcpLocal -Pmain=Nagle -Pargs=nodelay
./gradlew -q tcpLocal -Pmain=Nagle -Pargs=one
```

1회차 출력이다(위 · 아래 셋이 Linux 컨테이너 · 맥).

```text
split    왕복 200번  p50  41.70ms  p90  42.99ms  최대  44.06ms
nodelay  왕복 200번  p50   0.04ms  p90   0.11ms  최대   0.64ms
one      왕복 200번  p50   0.03ms  p90   0.09ms  최대   1.05ms

split    왕복 200번  p50   0.09ms  p90   0.13ms  최대   1.09ms
nodelay  왕복 200번  p50   0.06ms  p90   0.09ms  최대   0.80ms
one      왕복 200번  p50   0.05ms  p90   0.09ms  최대   0.99ms
```

세 회차를 모은 값이다(단위 ms).

| 어디서 | 모드      | p50 (1 · 2 · 3회차)   | p90                   | 최대                  |
| ------ | --------- | --------------------- | --------------------- | --------------------- |
| Linux  | `split`   | 41.70 · 41.62 · 41.75 | 42.99 · 42.73 · 42.96 | 44.06 · 43.23 · 44.03 |
| Linux  | `nodelay` | 0.04 · 0.04 · 0.04    | 0.11 · 0.13 · 0.11    | 0.64 · 2.28 · 1.00    |
| Linux  | `one`     | 0.03 · 0.03 · 0.03    | 0.09 · 0.09 · 0.08    | 1.05 · 1.33 · 0.75    |
| 맥     | `split`   | 0.09 · 0.05 · 0.05    | 0.13 · 0.10 · 0.09    | 1.09 · 0.91 · 0.89    |
| 맥     | `nodelay` | 0.06 · 0.11 · 0.07    | 0.09 · 0.17 · 0.13    | 0.80 · 0.98 · 0.88    |
| 맥     | `one`     | 0.05 · 0.05 · 0.05    | 0.09 · 0.10 · 0.07    | 0.83 · 0.83 · 0.96    |

p50 · p90은 200번을 줄 세운 101번째 · 181번째 값이다(`t[rounds / 2]` · `t[rounds * 9 / 10]`). 첫 왕복부터 다 넣었고 예열은 따로 하지 않았다.

**`buffered`** 는 초안 뒤에 넣은 모드다. `split`과 번갈아 세 번 돌렸다.

```bash
./gradlew -q tcpLab -Pmain=Nagle -Pargs=buffered
./gradlew -q tcpLab -Pmain=Nagle -Pargs=split
```

```text
buffered 왕복 200번  p50   0.04ms  p90   0.08ms  최대   1.50ms
split    왕복 200번  p50  41.60ms  p90  42.95ms  최대  65.62ms
buffered 왕복 200번  p50   0.03ms  p90   0.10ms  최대   0.95ms
split    왕복 200번  p50  41.68ms  p90  42.90ms  최대  44.17ms
buffered 왕복 200번  p50   0.04ms  p90   0.12ms  최대   0.90ms
split    왕복 200번  p50  42.00ms  p90  43.04ms  최대  53.33ms
```

이 세트의 `split` p50은 41.60 ~ 42.00ms로, 1 ~ 3회차와 같은 자리다.

**`split` 200번의 분포**(검토자 실험, 3회). 출력에는 p50 · p90 · 최대만 있어서 아래쪽은 알 수 없다. 검토자가 최솟값과 앞 25번을 찍었다. 세 번 모두 **첫 왕복만 0.23 ~ 0.40ms**였고, 나머지 199번은 40.5ms 이상이었다(5번째 백분위수 40.61 ~ 40.83ms). 맨 아래가 40.5ms에 붙은 것은 Linux 지연 ACK의 최소값 40ms(커널 `TCP_DELACK_MIN`)와 맞는다. 첫 왕복이 빠른 것은 연결 초반에 ACK를 바로 보내는 quick ACK 모드로 보인다(**추정**).

## ② 요청마다 새 연결 — 20,000번

```bash
./gradlew -q tcpLab -Pmain=Churn -Pargs='20000 new client'
./gradlew -q tcpLab -Pmain=Churn -Pargs='20000 new server'
./gradlew -q tcpLab -Pmain=Churn -Pargs='20000 keep'
```

1회차 출력이다. 줄 끝의 괄호는 80칸에 맞추려고 다음 줄로 내렸다.

```text
요청 20,000번 성공 · 1.58초 · 초당 12,691번
  (요청마다 새 연결, 클라이언트 먼저 닫음)
TIME_WAIT 소켓: 14,119개

요청 20,000번 성공 · 1.09초 · 초당 18,275번
  (요청마다 새 연결, 서버 먼저 닫음)
TIME_WAIT 소켓: 11,302개

요청 20,000번 성공 · 0.16초 · 초당 128,005번
  (연결 하나, 클라이언트 먼저 닫음)
TIME_WAIT 소켓: 1개
```

| 방식             | 걸린 시간 (1 · 2 · 3회차) | 초당                        | TIME_WAIT                |
| ---------------- | ------------------------- | --------------------------- | ------------------------ |
| `new` · `client` | 1.58 · 1.50 · 1.49초      | 12,691 · 13,301 · 13,458    | 14,119 · 14,122 · 14,163 |
| `new` · `server` | 1.09 · 1.12 · 1.10초      | 18,275 · 17,894 · 18,206    | 11,302 · 11,242 · 11,213 |
| `keep`           | 0.16 · 0.17 · 0.18초      | 128,005 · 114,801 · 108,320 | 1 · 1 · 1                |

`keep` 대비 `new` · `client`는 걸린 시간으로 9.9 · 8.8 · 8.3배, 초당 건수로 10.1 · 8.6 · 8.0배다(같은 회차끼리 나눈 계산값). concept의 "8 ~ 10배"는 이 범위다.

**이 출력은 쪽을 나누기 전 코드다.** 1 ~ 3회차는 TIME_WAIT 합계만 찍던 코드로 돌렸다. 지금 `Churn.java`는 `(서버 쪽 … · 클라이언트 쪽 …)`을 같이 찍는다. 쪽을 나눈 값은 지금 코드로 따로 세 번 돌렸다. 한 회차에 아래 셋을 차례로 돌렸다.

```bash
./gradlew -q tcpLab -Pmain=Churn -Pargs='20000 new client'
./gradlew -q tcpLab -Pmain=Churn -Pargs='20000 new server'
./gradlew -q tcpLab -Pmain=Churn -Pargs='5000 new server' \
  -Psysctl='net.ipv4.ip_local_port_range=50000 50999'
```

첫 회차 출력이다(괄호는 다음 줄로 내렸다).

```text
요청 20,000번 성공 · 1.52초 · 초당 13,183번
  (요청마다 새 연결, 클라이언트 먼저 닫음)
TIME_WAIT 소켓: 14,125개 (서버 쪽 0 · 클라이언트 쪽 14,125)
요청 20,000번 성공 · 1.07초 · 초당 18,691번
  (요청마다 새 연결, 서버 먼저 닫음)
TIME_WAIT 소켓: 11,246개 (서버 쪽 11,246 · 클라이언트 쪽 0)
요청 5,000번 성공 · 0.39초 · 초당 12,811번
  (요청마다 새 연결, 서버 먼저 닫음)
TIME_WAIT 소켓: 500개 (서버 쪽 500 · 클라이언트 쪽 0)
```

| 명령                        | 서버 쪽 (3회)            | 클라이언트 쪽 (3회)      | 걸린 시간 (3회)      |
| --------------------------- | ------------------------ | ------------------------ | -------------------- |
| `20000 new client`          | 0 · 0 · 0                | 14,125 · 14,122 · 14,199 | 1.52 · 1.47 · 1.44초 |
| `20000 new server`          | 11,246 · 11,234 · 11,249 | 0 · 0 · 0                | 1.07 · 1.27 · 1.24초 |
| `5000 new server` (1,000개) | 500 · 500 · 500          | 0 · 0 · 0                | 0.39 · 0.43 · 0.39초 |

**`tcp_tw_reuse=0`으로 끄면**(검토 뒤 확인, 세 번). TIME_WAIT 상한 `tcp_max_tw_buckets`(16,384)도 같이 올려야 한다. 안 올리면 상한을 넘은 TIME_WAIT가 바로 지워져 숫자가 섞인다.

```bash
./gradlew -q tcpLab -Pmain=Churn -Pargs='20000 new client' \
  -Psysctl=net.ipv4.tcp_tw_reuse=0,net.ipv4.tcp_max_tw_buckets=65536
```

```text
요청 20,000번 성공 · 6.82초 · 초당 2,932번
  (요청마다 새 연결, 클라이언트 먼저 닫음)
TIME_WAIT 소켓: 20,000개 (서버 쪽 0 · 클라이언트 쪽 20,000)
```

| 회차 | 걸린 시간 | 초당  | TIME_WAIT (클라이언트 쪽) |
| ---- | --------- | ----- | ------------------------- |
| 1    | 6.82초    | 2,932 | 20,000                    |
| 2    | 6.31초    | 3,171 | 20,000                    |
| 3    | 6.16초    | 3,249 | 20,000                    |

기본(`tcp_tw_reuse=2`)의 14,1xx개가 20,000개가 됐다. 20,000개가 다 남은 대신 4배 넘게 느려졌다(1.44 ~ 1.58초 → 6.16 ~ 6.82초). 느려진 이유는 확인하지 않았다. 해석은 단서 ①.

## ③ TIME_WAIT 지켜보기

```bash
./gradlew -q tcpLab -Pmain=Churn -Pargs='1000 new client 70'
```

한 번 돌렸다. 이것도 쪽을 나누기 전 코드라 합계만 찍혔다(괄호는 다음 줄로 내렸다).

```text
요청 1,000번 성공 · 0.15초 · 초당 6,836번
  (요청마다 새 연결, 클라이언트 먼저 닫음)
TIME_WAIT 소켓: 1,000개
   10초 뒤 TIME_WAIT: 1,000개
   20초 뒤 TIME_WAIT: 1,000개
   30초 뒤 TIME_WAIT: 1,000개
   40초 뒤 TIME_WAIT: 1,000개
   50초 뒤 TIME_WAIT: 1,000개
   60초 뒤 TIME_WAIT: 1,000개
   70초 뒤 TIME_WAIT: 0개
```

10초 간격으로만 셌으니 "60 ~ 70초 사이"까지만 말할 수 있다. 연결 1,000개를 다 만든 뒤 0.2초 쉬고 센 시각이 기준이다(`Thread.sleep(200)` 뒤 첫 세기, 그다음 10초씩). Linux의 TIME_WAIT 길이는 커널 상수 `TCP_TIMEWAIT_LEN`(60초)이다(검토자가 소스로 확인).

## ④ 포트 범위 1,000개

```bash
./gradlew -q tcpLab -Pmain=Churn -Pargs='5000 new client' \
  -Psysctl='net.ipv4.ip_local_port_range=50000 50999'
./gradlew -q tcpLab -Pmain=Churn -Pargs='5000 new server' \
  -Psysctl='net.ipv4.ip_local_port_range=50000 50999'
./gradlew -q tcpLab -Pmain=Churn -Pargs='5000 keep' \
  -Psysctl='net.ipv4.ip_local_port_range=50000 50999'
```

1회차 출력이다(괄호는 다음 줄로 내렸다).

```text
요청 1,000번 성공 · 0.16초 · 초당 6,098번
  (요청마다 새 연결, 클라이언트 먼저 닫음)
멈춘 이유: java.net.BindException: Cannot assign requested address
TIME_WAIT 소켓: 1,000개

요청 5,000번 성공 · 0.39초 · 초당 12,857번
  (요청마다 새 연결, 서버 먼저 닫음)
TIME_WAIT 소켓: 500개

요청 5,000번 성공 · 0.06초 · 초당 84,394번
  (연결 하나, 클라이언트 먼저 닫음)
TIME_WAIT 소켓: 1개
```

| 명령              | 성공 (3회)            | 걸린 시간 (3회)      | TIME_WAIT (3회)       |
| ----------------- | --------------------- | -------------------- | --------------------- |
| `5000 new client` | 1,000 · 1,000 · 1,000 | 0.16 · 0.19 · 0.19초 | 1,000 · 1,000 · 1,000 |
| `5000 new server` | 5,000 · 5,000 · 5,000 | 0.39 · 0.41 · 0.40초 | 500 · 500 · 500       |
| `5000 keep`       | 5,000 · 5,000 · 5,000 | 0.06 · 0.06 · 0.06초 | 1 · 1 · 1             |

`new client`는 세 번 모두 `BindException: Cannot assign requested address`로 멈췄다.

## ⑤ 천천히 보내기 — 초당 400번

`Churn`의 다섯째 인자로 속도를 맞춘다. 넷째(지켜볼 초)는 0으로 둔다.

```bash
./gradlew -q tcpLab -Pmain=Churn -Pargs='3000 new client 0 400' \
  -Psysctl='net.ipv4.ip_local_port_range=50000 50999'
./gradlew -q tcpLab -Pmain=Churn -Pargs='3000 new client 0 400' \
  -Psysctl='net.ipv4.ip_local_port_range=50000 50999,net.ipv4.tcp_tw_reuse=0'
```

```text
요청 3,000번 성공 · 7.50초 · 초당 400번
  (요청마다 새 연결, 클라이언트 먼저 닫음)
TIME_WAIT 소켓: 500개 (서버 쪽 0 · 클라이언트 쪽 500)

요청 1,000번 성공 · 2.50초 · 초당 399번
  (요청마다 새 연결, 클라이언트 먼저 닫음)
멈춘 이유: java.net.BindException: Cannot assign requested address
TIME_WAIT 소켓: 1,000개 (서버 쪽 0 · 클라이언트 쪽 1,000)
```

세 번 돌려 숫자까지 모두 같았다(팀장 두 번, 위 명령 그대로 한 번 더). 기본 `tcp_tw_reuse=2`에서는 포트 1,000개 범위로 3,000번이 다 됐고, 끄면 1,000번째에서 멈췄다. 포트를 홀짝으로 나눠 센 검토자 실험(1회)에서는 기본 설정 쪽이 짝수 포트 500개만 돌려 썼고, `tcp_tw_reuse=0` 쪽은 짝수 500 + 홀수 500을 다 썼다.

## ⑥ 목적지마다 따로인가 — PerDest

포트 범위를 100개로 줄이고, 9090 → 9091 → 9090 순서로 "연결 열고 바로 닫기(클라이언트가 먼저 닫음)"를 실패할 때까지 되풀이한다.

```bash
./gradlew -q tcpLab -Pmain=PerDest \
  -Psysctl='net.ipv4.ip_local_port_range=50000 50099'
```

```text
9090: 100번 성공, 101번째 BindException: Cannot assign requested address
9091: 100번 성공, 101번째 BindException: Cannot assign requested address
9090: 0번 성공, 1번째 BindException: Cannot assign requested address
```

세 번 모두 같았다(10:18께). 팀장의 스크래치 판(같은 동작, 출력 모양만 다름)으로도 세 번 100 · 100 · 0이었다. 검토자는 `tcp_tw_reuse=0`에서 목적지 셋(127.0.0.1:9090 · 127.0.0.1:9091 · 127.0.0.2:9090)으로 같은 실험을 해 각각 100번씩 성공했다(검토자 실험, 1회). 한 목적지 안에서는 1초 안에 몰아서 다시 쓰기(`tcp_tw_reuse=2`)가 끼어들지 않는다. 마지막 9090이 0번인 것이 그 증거다.

## ⑦ accept 대기열 — 타임아웃 3초

```bash
./gradlew -q tcpLab -Pmain=Backlog -Pargs='2 3000 0'
```

1회차 출력이다. 80칸에 맞추려고 예외를 다음 줄로 내렸다.

```text
연결 1:     13ms에 시작 → connect      2ms  성공
연결 2:     34ms에 시작 → connect      0ms  성공
연결 3:     35ms에 시작 → connect      0ms  성공
연결 4:     37ms에 시작 → connect  3,021ms
        SocketTimeoutException: Connect timed out
연결 5:  3,059ms에 시작 → connect  3,006ms
        SocketTimeoutException: Connect timed out
연결 6:  6,066ms에 시작 → connect  3,004ms
        SocketTimeoutException: Connect timed out
```

| 연결  | connect (1 · 2 · 3회차) | 결과                     |
| ----- | ----------------------- | ------------------------ |
| 1     | 2 · 2 · 3ms             | 성공                     |
| 2 · 3 | 0ms (세 회차 모두)      | 성공                     |
| 4     | 3,021 · 3,019 · 3,021ms | `SocketTimeoutException` |
| 5     | 3,006 · 3,004 · 3,006ms | `SocketTimeoutException` |
| 6     | 3,004 · 3,005 · 3,005ms | `SocketTimeoutException` |

**서버가 버린 SYN 세기.** 같은 실험을 한 컨테이너 안에서 돌리고, 전후로 커널 카운터 `/proc/net/netstat`의 `ListenOverflows` · `ListenDrops`를 읽는다. `tcpLab`은 `java` 하나만 돌리니 `docker run`을 직접 쓴다. 레포 루트에서, `tcpLab`을 한 번 돌려 클래스가 컴파일된 뒤에 친다.

```bash
docker run --rm -v "$PWD/build/classes/java/tcp:/app:ro" \
  eclipse-temurin:21-jdk sh -c '
C="/^TcpExt:/ && n++ {
  for (i = 2; i <= NF; i++) if (h[i] ~ /^Listen/) print h[i], \$i; next }
  /^TcpExt:/ { split(\$0, h) }"
awk "$C" /proc/net/netstat
java -cp /app com.example.demo.notes.tcp.Backlog 2 3000 0
awk "$C" /proc/net/netstat'
```

```text
ListenOverflows 0
ListenDrops 0
연결 1:     17ms에 시작 → connect      6ms  성공
  … (연결 2 ~ 6은 위와 같은 모양)
ListenOverflows 9
ListenDrops 9
```

세 번(zsh 한 번, fish 한 번 포함) 모두 0 → 9였다. 버려진 연결 셋이 3초 동안 SYN을 0 · 1 · 2초에 한 번씩, 세 번씩 보냈다(3 × 3 = 9). 간격이 두 배씩이었다면 0 · 1초 두 번씩, 6이었을 것이다. 운영 서버에서는 `awk` 부분만 친다(concept 4-3).

## ⑧ 타임아웃 없이

```bash
./gradlew -q tcpLab -Pmain=Backlog -Pargs='1 0 0'
```

대기열 1, 타임아웃 없음, accept 안 함. 한 번 돌렸고 약 6분 46초 걸렸다. 예외는 다음 줄로 내렸다.

```text
연결 1:     16ms에 시작 → connect      5ms  성공
연결 2:     46ms에 시작 → connect      0ms  성공
연결 3:     48ms에 시작 → connect 136,112ms
        ConnectException: Connection timed out
연결 4: 136,160ms에 시작 → connect 135,148ms
        ConnectException: Connection timed out
연결 5: 271,309ms에 시작 → connect 135,167ms
        ConnectException: Connection timed out
```

concept 4-2의 136.1 · 135.1 · 135.2초는 **한 번 실행 안의 연결 셋**이다. 실행을 세 번 한 것이 아니다.

135초의 구성은 concept 4-3 끝의 시각표에 있다. SYN 11번(첫 1 + 재전송 10)이고, 커널 문서(ip-sysctl의 `tcp_syn_retries`)가 적은 최종 타임아웃은 131초다. 재전송 시각 1.04 · 2.06 · 3.09 · 4.11 · 5.13 · 7.18 · 11.21초는 검토자가 `/proc/net/tcp6`의 재전송 횟수 칸을 5ms마다 읽어 찍은 값이다(1회). 커널 코드에서 SYN_SENT의 재전송 상한이 `syn_retries + syn_linear_timeouts`인 것도 검토자가 확인했다.

**`tcp_syn_retries`를 2로 줄이면** 포기가 실제로 빨라지는지 봤다(검토 뒤 확인, 세 번).

```bash
./gradlew -q tcpLab -Pmain=Backlog -Pargs='1 0 0' \
  -Psysctl=net.ipv4.tcp_syn_retries=2
```

```text
연결 3:     49ms에 시작 → connect  7,193ms
        ConnectException: Connection timed out
연결 4:  7,243ms에 시작 → connect  7,208ms
        ConnectException: Connection timed out
연결 5: 14,453ms에 시작 → connect  7,167ms
        ConnectException: Connection timed out
```

1회차 출력의 뒷부분이다. 세 번 × 연결 셋, 아홉 개 모두 7.15 ~ 7.22초에 포기했다. 기본 시각표의 재전송 6(7.18초) 자리다. 상한 공식(2 + 4 = 6번)대로라면 재전송 6을 보내고 그다음 타이머(11초 무렵)에 포기해야 하는데, 그보다 한 칸 이르다. 이 차이는 설명하지 못했다(단서 ⑤).

## ⑨ tcp_abort_on_overflow=1

```bash
./gradlew -q tcpLab -Pmain=Backlog -Pargs='2 0 0' \
  -Psysctl=net.ipv4.tcp_abort_on_overflow=1
```

대기열 2, 타임아웃 없음, accept 안 함, 이 설정만 1. 한 번 돌렸고 약 6분 43초 걸렸다.

```text
연결 1:     17ms에 시작 → connect      2ms  성공
연결 2:     41ms에 시작 → connect      0ms  성공
연결 3:     43ms에 시작 → connect      0ms  성공
연결 4:     44ms에 시작 → connect 132,695ms
        ConnectException: Connection timed out
연결 5: 132,740ms에 시작 → connect 135,111ms
        ConnectException: Connection timed out
연결 6: 267,852ms에 시작 → connect 135,226ms
        ConnectException: Connection timed out
```

RST가 왔다면 바로 실패했을 것이다. 세 연결 모두 2분 넘게 기다린 뒤 `Connection timed out`이었다. 스레드 모델 5절의 "1이면 RST로 즉시 실패"와 다른 결과다.

**해석 (커널 소스로 본 해석, 검토자가 읽음).** 이 실험은 대기열이 **처음부터** 꽉 찬 상태에서 새 SYN이 온다. 커널은 SYN을 받는 곳(`tcp_conn_request()`)에서 대기열이 찼으면 이 설정과 상관없이 SYN을 버리고 `ListenOverflows`를 올린다. `tcp_abort_on_overflow`는 SYN을 받아 준 뒤 핸드셰이크 마지막 ACK를 처리하는 곳(`tcp_check_req()`)에서만 본다. 이 실험에서는 SYN-ACK가 나가지 않으니 마지막 ACK도 오지 않아, 이 설정이 끼어들 자리가 없다. RST를 보려면 SYN은 받아 주되 마지막 ACK 때 대기열이 차는 순간을 만들어야 한다. 이 노트는 그 실험을 하지 않았다.

## ⑩ 2.5초마다 accept

```bash
./gradlew -q tcpLab -Pmain=Backlog -Pargs='2 15000 2500'
```

1 ~ 3회차에 한 번씩, 따로 세 번 더 돌려 모두 여섯 번이다. 1회차 출력이다.

```text
연결 1:     17ms에 시작 → connect      2ms  성공
연결 2:     38ms에 시작 → connect      0ms  성공
연결 3:     40ms에 시작 → connect      0ms  성공
   (서버: 2,520ms에 accept 하나)
연결 4:     42ms에 시작 → connect  3,073ms  성공
   (서버: 5,021ms에 accept 하나)
연결 5:  3,117ms에 시작 → connect  2,045ms  성공
   (서버: 7,522ms에 accept 하나)
연결 6:  5,163ms에 시작 → connect  3,072ms  성공
```

| 회차   | accept 시각 (ms)      | 연결 4 시작 → connect | 연결 5 시작 → connect | 연결 6 시작 → connect |
| ------ | --------------------- | --------------------- | --------------------- | --------------------- |
| 1      | 2,520 · 5,021 · 7,522 | 42 → 3,073            | 3,117 → 2,045         | 5,163 → 3,072         |
| 2      | 2,523 · 5,024 · 7,527 | 45 → 3,081            | 3,129 → 2,044         | 5,175 → 3,070         |
| 3      | 2,523 · 5,024 · 7,527 | 42 → 3,110            | 3,155 → 2,045         | 5,201 → 3,072         |
| 따로 1 | 2,524 · 5,027 · 7,528 | 42 → 3,072            | 3,116 → 2,045         | 5,162 → 3,072         |
| 따로 2 | 2,525 · 5,028 · 7,531 | 53 → 3,110            | 3,165 → 2,046         | 5,213 → 3,069         |
| 따로 3 | 2,524 · 5,027 · 7,527 | 56 → 3,062            | 3,120 → 2,045         | 5,166 → 3,073         |

(단위 ms.) 재전송 시각을 "시작 + 1초 · 2초 · 3초 …"로 놓으면 여섯 번 모두 설명된다. 연결 5는 시작 + 2초 무렵에 끝났다. 두 배씩 벌어지는 간격(시작 + 1초, + 3초 …)이라면 시작 + 3초 무렵이어야 한다.

연결 4가 자리가 난 뒤 더 기다린 시간(끝난 시각 − 첫 accept 시각)은 595 · 603 · 629 · 590 · 638 · 594ms다. concept의 "0.6초쯤"은 이 값이다.

실제 성공은 계산한 재전송 시각보다 **44 ~ 110ms** 늦다(connect − 재전송 횟수 × 1초. 연결 4는 62 ~ 110, 연결 5는 44 ~ 46, 연결 6은 69 ~ 73ms). 검토자의 재전송 시각 추적(1회)에서 1초 재전송이 매번 20 ~ 30ms씩 늦게 나갔고(1.04 · 2.06 · 3.09 …), 재전송 횟수만큼 쌓였다. 재전송 두 번인 연결 5가 약 45ms, 세 번인 연결 6이 약 70ms인 것과 맞는다. 늦게 나가는 원인은 확인하지 않았다.

## 단서 — 확인한 것과 추론

concept 본문에 한 줄로만 넣은 것들이다. **확인**은 실험이나 커널 소스로 뒷받침된 것, **추론**은 확인하지 않은 것이다.

**① TIME_WAIT가 20,000개가 아닌 이유 (확인).** `new client`의 TIME_WAIT는 14,119 ~ 14,199개(6회)로, 범위 28,232개의 절반(14,116) 근처다. 두 가지가 겹친다.

- 커널은 connect에 쓸 임시 포트를 **범위 시작값과 같은 홀짝**부터 고른다. 기본 32768이나 50000처럼 시작값이 짝수면 짝수부터다. 다른 홀짝은 `bind`로 포트를 고르는 쪽에 먼저 남겨 둔다(커널 `__inet_hash_connect()`의 주석, 검토자가 읽음).
- 이 컨테이너는 `tcp_tw_reuse=2`라 **루프백 연결에서** 1초 지난 TIME_WAIT 포트를 다시 쓴다. 20,000번이 1.5초쯤 걸리니, 뒤쪽 연결은 앞쪽의 짝수 포트를 다시 쓴다.

근거: `tcp_tw_reuse=0`이면 TIME_WAIT가 20,000개 다 남는다(② 아래, 세 번). 검토자가 포트 홀짝을 센 실험(1회)에서 기본 설정은 짝수 14,116 + 홀수 47, `tcp_tw_reuse=0`은 짝수 14,116 + 홀수 5,884였다. ④의 1,000개가 정확히 1,000번에 멈춘 것은 1,000번이 0.16 ~ 0.19초에 끝나 1초 지난 TIME_WAIT가 없었기 때문이다. 속도를 늦추면(⑤) 다 된다. `tcp_tw_reuse=2`는 루프백에서만이니, 기계가 다른 운영 환경에서는 이 다시 쓰기가 기본으로 꺼져 있다.

**② 서버가 먼저 닫을 때의 TIME_WAIT 수 (확인).** `20000 new server`의 서버 쪽 11,2xx개는 클라이언트가 실제로 쓴 서로 다른 짝수 포트 수와 같다(검토자 실험 11,260 = 11,260, 1회). 같은 짝(4-tuple)으로 더 새로운 SYN이 오면 서버의 TIME_WAIT가 그 자리를 새 연결에 넘긴다(커널 `tcp_timewait_state_process()`의 `TCP_TW_SYN`, 검토자가 읽음). `5000 new server`의 500개도 짝수 포트 500개다. `tcp_tw_reuse=0`에서도 5,000번이 다 됐으니 이 설정과는 상관없다. 20,000번에 짝수 14,116개를 다 밟지 않는 것은, 다음 포트를 고르는 시작점에 무작위 증가가 있어서로 본다. 무작위 증가 자체는 소스로 확인했고(`__inet_hash_connect()`), 그것으로 11,2xx 규모가 나오는지는 **추론**이다.

**③ 맥 루프백에서 40ms가 안 보인 이유.** 확인하지 못했다. 맥의 지연 ACK 설정이나 루프백 처리를 보지 않았다.

**④ `backlog + 1`개가 성공하는 이유 (확인).** 대기열 2에 3개, 대기열 1에 2개가 바로 성공했다(⑦ · ⑧ · ⑨, 모든 회차). 커널의 `sk_acceptq_is_full()`이 `대기열 수 > 최대`로 비교해서(`>=`가 아니다), backlog개가 차 있어도 하나가 더 들어간다(검토자가 소스로 확인).

**⑤ 135초가 131초보다 늦은 이유 (추론).** 실측은 132.7 ~ 136.1초(⑧ · ⑨)로 커널 문서의 131초보다 1.7 ~ 5.1초 늦다. 검토자 실험(1회)에서 0.3초씩 늦게 시작한 connect 셋이 정확히 같은 시각(134.386초)에 끝났다. 긴 타이머(32 · 64초)가 커널 타이머에서 수 초 단위로 반올림되어 같이 울린 것으로 보면 설명된다. 타이머 코드는 확인하지 않았다. ⑨의 연결 4만 132.7초로 짧은 것도 이 반올림 폭 안이다. `tcp_syn_retries=2`가 공식보다 한 칸 이른 7.2초에 포기한 이유(⑧ 아래)도 확인하지 못했다. 그래서 "재전송 10번"은 이 커널 기본값(6 · 4)에 대해서만 말한다(버린 SYN 33개와 맞는다).

**⑥ `new server`가 `new client`보다 빠른 이유.** 1.07 ~ 1.27초 대 1.44 ~ 1.58초(6회씩)다. 원인은 보지 않았다.

## 걸린 시간 · 정리

| 무엇                                         | 걸린 시간                                                   |
| -------------------------------------------- | ----------------------------------------------------------- |
| 한 회차(①의 6개 + ②의 3개 + ④의 3개 + ⑦ + ⑩) | 50초 안팎 (09:36:24 ~ 09:37:14, 그다음 두 회차도 50 · 51초) |
| ② 아래 `tcp_tw_reuse=0` 한 번                | 약 8초 (Churn 6.16 ~ 6.82초 + 시작)                         |
| ③ TIME_WAIT 지켜보기                         | 70초 남짓                                                   |
| ⑤ 천천히 보내기 두 개                        | 약 20초 (7.50초 + 2.50초 + 시작)                            |
| ⑥ PerDest                                    | 2초 안팎                                                    |
| ⑧ 아래 `tcp_syn_retries=2` 한 번             | 약 24초                                                     |
| ⑧ 타임아웃 없이                              | 약 6분 46초                                                 |
| ⑨ `tcp_abort_on_overflow=1`                  | 약 6분 43초                                                 |

- 실험이 끝나도 지울 것은 없다. 컨테이너는 `--rm`이라 스스로 지워진다. 컴파일된 클래스는 `build/classes/java/tcp`에 남고 `./gradlew clean`으로 지워진다.
- ⑧ · ⑨를 중간에 끊었는데 컨테이너가 남아 있으면, 같은 이름으로 다시 띄울 때 이름이 겹쳐 실패한다. 그때는 `docker ps -a`로 `tcp-lab-`으로 시작하는 컨테이너를 찾아 `docker rm -f tcp-lab-backlog`처럼 지운다.
- 소스 세트 `tcp`는 기본 `./gradlew test`와 레포 앱에 들어가지 않는다.
