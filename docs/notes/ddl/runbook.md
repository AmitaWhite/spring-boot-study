# DDL 런북 — 실험을 직접 돌려 보기

[concept.md](concept.md)의 숫자를 만든 실험을 다시 돌리는 절차다. 명령, 출력, 걸리는 시간, 결과가 흔들리는 곳을 적었다.

> **먼저 읽으면 좋은 것**
>
> - [concept.md](concept.md) — 이 런북의 결과를 해석한 본문. 특히 concept 2-4절의 실험 장치와 주의할 점
> - [지연 측정 노트](../latency/concept.md) — 열린 루프 부하. 부하기가 밀린 실행을 버리는 이유
> - 용어가 막히면 [용어집](../basics/glossary.md#ddl)

> **이 런북의 출력은 어느 실행인가**
>
> - 2026-12-16 1시 50분께부터 2시 3분께까지 한 번에 이어서 돌렸다. mdl → algo → instant → onlinelog → compat → backfill 순서다. 시나리오마다 새 JVM이다.
> - 그중 부하기가 제 시각에 못 보낸 조건 넷(mdl 1 · 6, algo의 인덱스 삭제, backfill 3)은 버리고 2시 5분께에 그 조건만 다시 돌렸다. 아래 출력은 다시 돌린 것이다.
> - 표는 한 줄이 80칸을 넘는 것이 많아, 여기에는 **열 일부와 일부 줄만** 옮겼다. 줄인 곳에는 `…`를 적었다. 전체 출력은 실행하면 터미널에 나온다.
> - 반복은 조건마다 **1번**이다. 그 앞에 같은 코드(일부는 고치기 전)로 돌린 스모크 실행이 있어서, 흔들림은 두 실행을 비교해 절마다 적었다.

## 목차

- [0. 준비](#0-준비)
- [1. 무엇을 고정했나](#1-무엇을-고정했나)
- [2. mdl — 메타데이터 락 대기열](#2-mdl--메타데이터-락-대기열)
- [3. algo — `ALTER`마다 고르는 방법](#3-algo--alter마다-고르는-방법)
- [4. instant — INSTANT 64번 한도](#4-instant--instant-64번-한도)
- [5. onlinelog — 변경 로그 한도](#5-onlinelog--변경-로그-한도)
- [6. compat — 배포 중의 스키마 변경](#6-compat--배포-중의-스키마-변경)
- [7. backfill — 새 열 채우기](#7-backfill--새-열-채우기)
- [8. 문제 해결](#8-문제-해결)
- [9. 걸린 시간 · 정리](#9-걸린-시간--정리)
- [10. 작은 표로 한 확인](#10-작은-표로-한-확인)
- [11. 검토 뒤 확인 실험](#11-검토-뒤-확인-실험)
  - [11-1. INSTANT의 50ms는 무엇인가](#11-1-instant의-50ms는-무엇인가)
  - [11-2. COPY 동안 읽기가 막힌 것은 커넥션 풀 때문인가](#11-2-copy-동안-읽기가-막힌-것은-커넥션-풀-때문인가)
  - [11-3. 온라인 DDL 끝의 MDL에 타임아웃을 주면](#11-3-온라인-ddl-끝의-mdl에-타임아웃을-주면)
  - [11-4. 변경 로그 한도 — 반복과 200만 행](#11-4-변경-로그-한도--반복과-200만-행)
  - [11-5. 작은 표 — 방법과 재구성 여부](#11-5-작은-표--방법과-재구성-여부)

---

## 0. 준비

**필요한 것**

- Docker. 이 맥은 OrbStack이다. Docker Desktop도 된다.
- 이미지 **한 번 받기**. 이 노트는 MySQL 8.0.46이다.

  ```bash
  docker pull mysql:8.0
  ```

- 라이브러리 `org.mybatis:mybatis` 3.5.19를 처음 한 번 받는다. `src/ddl` 소스 세트에만 들어가고, 레포 앱(`src/main`)에는 들어가지 않는다. 처음 실행할 때 Gradle이 받는다(`--offline` 없이 한 번). JDBC 드라이버와 HikariCP는 레포 앱이 이미 쓰는 것이다.
- Gradle은 JDK 17로 띄우고, 실험 코드는 툴체인 JDK 21로 빌드된다 — 이 프로젝트의 공통 규칙이다.
- 호스트 포트는 `127.0.0.1:18307`(MySQL)만 쓴다. 8080은 쓰지 않는다.
- 다른 무거운 프로그램을 끈다. 모든 시나리오가 지연을 잰다.

이 문서의 명령은 레포 루트(클론한 폴더, `build.gradle`이 있는 곳)에서 실행한다. fish · zsh 모두에서 도는 `env` 형태를 쓴다.

```bash
env JAVA_HOME=$HOME/.sdkman/candidates/java/17.0.18-amzn \
  ./gradlew -q ddlLab -Pscenario=mdl
```

`JAVA_HOME`은 이 맥의 sdkman 경로다. 자기 JDK 17 경로로 바꿔 쓴다. 아래에서는 짧게 `./gradlew -q ddlLab ...`으로 적는다.

**`ddlLab`이 하는 일**

- 컨테이너 `ddl-lab-mysql`이 떠 있지 않으면 새로 띄우고, 떠 있으면 다시 쓴다. 메모리 2GB, 데이터는 tmpfs(1.5GB), `--skip-log-bin --innodb-buffer-pool-size=512M --max-connections=500`.
- 앞 실험이 바꾼 전역 설정(`innodb_online_alter_log_max_size` · `lock_wait_timeout`)을 기본값으로 되돌린다.
- 조건마다 `orders`를 지우고 다시 만든다. 100만 행에 몇 초 걸린다. 값은 id로 정해져서 매번 같다.
- 컨테이너는 끝나도 남겨 둔다. 지우는 법은 9절.

**옵션** — `-Pargs='--dd.이름=값 …'`으로 준다. 따옴표는 fish · zsh 모두 작은따옴표.

| 옵션                      | 기본         | 쓰는 곳                                                    |
| ------------------------- | ------------ | ---------------------------------------------------------- |
| `--dd.only`               | (전부)       | mdl · backfill의 조건 번호(`1,6`), algo의 `ALTER` 이름     |
| `--dd.rows`               | 시나리오마다 | `orders` 행 수(compat 10만, 나머지 100만)                  |
| `--dd.part`               | `all`        | compat의 1부(`break`) · 2부(`expand`)만                    |
| `--dd.rate` · `--dd.span` | `200` · `20` | onlinelog의 쓰기 횟수/초 · 한 번에 고치는 행 수            |
| `--dd.limits`             | `0,1,2`      | onlinelog의 한도(0 = 128MB, 1 = 1MB, 2 = 64KB) 중 돌릴 것  |
| `--dd.wrate`              | `50`         | algo의 쓰기 횟수/초(0이면 읽기만)                          |
| `--dd.tl=1`               | (없음)       | algo에서 1초 창 시간선(MDL 대기 · 풀 대기)을 찍는다        |
| `--dd.warmup=1`           | (없음)       | algo에서 재기 전에 INSTANT 열 추가를 한 번 걸어 둔다       |
| `--dd.ahi=off`            | (켬)         | algo 전에 적응형 해시 인덱스를 끈다(다음 실행이 다시 켠다) |
| `--dd.c6t`                | `0`          | mdl 조건 6의 `ALTER`에 줄 `lock_wait_timeout`(초)          |

algo의 `ALTER` 이름은 `add` · `addmid` · `addnn` · `index` · `dropidx` · `varchar60` · `varchar70` · `bigint` · `nullable` · `dropcol` · `rename` · `rebuild`다.

## 1. 무엇을 고정했나

- **앱 흉내 부하.** 서버 스레드 200개, 커넥션 풀 10개(Hikari), 쿼리 타임아웃 없음. 읽기는 PK로 한 행 `SELECT`, 쓰기는 PK로 한 행 `UPDATE`(onlinelog만 연속 20행). 요청은 정해진 시각에 나가고(열린 루프), 지연은 그 시각부터 잰다.
- **100ms마다 두 값.** MDL을 기다리는 세션 수(`information_schema.processlist`의 `Waiting for table metadata lock`), 커넥션을 기다리는 요청 수(Hikari `threadsAwaitingConnection`). 이 조회는 풀 밖의 별도 연결로 한다.
- **부하기가 밀린 실행은 버린다.** 송신 지연(보내려던 시각과 실제로 보낸 시각의 차)의 p99가 1ms를 넘거나, 최대가 송신 간격의 5배(최소 5ms)를 넘으면 출력 끝에 `← 부하기가 밀림, 이 실행은 버린다`가 붙는다. 이번에는 네 조건이 걸렸다. 채우기 조건 3은 실행 2 ~ 4초(JIT · 연결 준비), 인덱스 삭제는 `ALTER` 3초 전에 밀렸다. mdl 조건 1은 실행 끝(38 ~ 40초)에 밀렸고, 조건 6은 출력으로는 언제인지 알 수 없다. 원인은 모두 확인하지 못했다. 다시 돌린 결과를 썼다.
- **`orders`는 조건마다 새로.** 앞 조건의 `ALTER` · 채우기가 다음 조건에 남지 않게 한다. 단 **mdl은 예외**다. 처음에 한 번 시드하고, 조건 사이에는 더한 `note` 열만 지운다. 그래서 "시드 직후"인 것은 조건 1뿐이고, 행 버전도 조건마다 쌓인다(최종 실행 끝에 약 6).
- **긴 트랜잭션은 별도 연결.** 자동 커밋을 끄고 `SELECT` 한 번 뒤 기다린다.

## 2. mdl — 메타데이터 락 대기열

```bash
./gradlew -q ddlLab -Pscenario=mdl
```

약 4분. 조건 하나가 40초 남짓이다. 몇 조건만 돌리려면 `-Pargs='--dd.only=3,5'`.

출력의 요약(열 줄임, 조건 1 · 6은 다시 돌린 것):

```text
조건                                           p99      최대   MDL     ALTER
1. ALTER 만                                 1.73ms    54.2ms     0    0.06초
2. 긴 트랜잭션만                            1.26ms    6.84ms     0         -
3. 긴 트랜잭션 + ALTER                    19,779ms  20,169ms    11   20.02초
4. … (lock_wait_timeout 3초)               2,636ms   3,000ms    11    3.09초
5. … (3초 타임아웃, 5초마다 다시)          2,900ms   3,002ms    11   24.07초
6. INPLACE 재구성 도중 긴 트랜잭션 시작   21,177ms  21,583ms    11   25.03초
```

조건 3의 15초 진단(열 일부):

```text
-- 15초: performance_schema.metadata_locks
lock_type=SHARED_READ | lock_status=GRANTED | n=1
lock_type=SHARED_UPGRADABLE | lock_status=GRANTED | n=1
lock_type=EXCLUSIVE | lock_status=PENDING | n=1
lock_type=SHARED_READ | lock_status=PENDING | n=9
lock_type=SHARED_WRITE | lock_status=PENDING | n=1
-- 15초: processlist 상태별 수
state=Waiting for table metadata lock | command=Query | n=11
state= | command=Sleep | n=2
state=executing | command=Query | n=1
-- 15초: sys.schema_table_lock_waits (첫 줄, 열 일부)
waiting_pid=718 | waiting_lock_type=EXCLUSIVE | blocking_pid=717
  | sql_kill_blocking_connection=KILL 717
-- 15초: information_schema.innodb_trx (5초 넘은 트랜잭션)
trx_mysql_thread_id=717 | trx_state=RUNNING | sec=10 | trx_query=null
```

조건 5의 시도 기록:

```text
13.0초: 1번째 시도 실패 — MySQLTransactionRollbackException:
  Lock wait timeout exceeded; try restarting transaction
21.0초: 2번째 시도 실패 — …
29.0초: 3번째 시도 실패 — …
10초  ALTER(되풀이) → 34.08초 4번째 시도에 성공 (0.022초, 영향 행 0)
```

**흔들림** — 스모크 실행과 비교했다. 조건 3의 `ALTER` 대기 20.05초 대 20.02초(요약 칸), p99 19,873 대 19,779ms. 조건 5의 시도 시각은 13.1 · 21.1 · 29.1초 대 13.0 · 21.0 · 29.0초. 모양은 같다. 조건 6의 재구성 시간(긴 트랜잭션을 만나기 전까지)은 실행마다 몇백 ms 흔들린다. 그래서 멈춤이 시작되는 때도 조금씩 다르다(두 실행 모두 8 ~ 9초 사이).

`processlist`의 `Sleep` 2개는 긴 트랜잭션(717)과, 100ms마다 MDL 대기 수를 세는 연결이다. `executing` 1개는 진단 쿼리 자신이다.

## 3. algo — `ALTER`마다 고르는 방법

```bash
./gradlew -q ddlLab -Pscenario=algo
```

약 3.5분. `ALTER` 하나만은 `-Pargs='--dd.only=varchar70'`.

`ALTER`마다 먼저 1행짜리 `orders_probe`에 `ALGORITHM=INSTANT` → `INPLACE, LOCK=NONE` → `INPLACE, LOCK=SHARED` → `COPY`를 차례로 걸어 처음 받아 준 것을 "가장 가벼운 방법"으로 적는다. 그다음 `orders` 100만 행을 새로 만들어 부하 중에 `ALGORITHM` 없이 건다.

출력의 요약(열 줄임):

```text
ALTER                          가장 가벼운 방법     시간 쓰기 최대 읽기 최대
열 추가 (끝에)                 INSTANT            0.07초    53.0ms    45.2ms
열 추가 (중간에, AFTER user_id) INSTANT           0.06초    48.8ms    54.9ms
열 추가 NOT NULL DEFAULT       INSTANT            0.06초    48.7ms    53.9ms
보조 인덱스 추가               INPLACE (읽기·쓰기 허용)  2.01초  2.89ms  4.58ms
보조 인덱스 삭제               INPLACE (읽기·쓰기 허용)  0.01초       -  4.27ms
VARCHAR(50→60) 늘리기 …        INPLACE (읽기·쓰기 허용)  0.01초       -  1.12ms
VARCHAR(50→70) 늘리기 …        COPY               4.60초   4,591ms   4,512ms
INT → BIGINT                   COPY               4.72초   4,684ms   4,620ms
NOT NULL → NULL 허용           INPLACE (읽기·쓰기 허용)  3.68초  67.6ms  71.1ms
열 삭제                        INSTANT            0.09초    77.5ms    87.8ms
열 이름 바꾸기                 INSTANT            0.06초    48.1ms    53.6ms
테이블 다시 만들기 …           INPLACE (읽기·쓰기 허용)  3.66초  75.5ms  61.2ms
```

**흔들림** — 스모크 실행과 비교해 INSTANT(끝에 열 추가)는 0.06 대 0.07초, 인덱스 추가 2.07 대 2.01초, `VARCHAR(70)` COPY 4.79 대 4.60초였다. INSTANT 동안의 최대 지연 45 ~ 90ms는 요청이 몇 개(9 ~ 14개)뿐인 창의 값이라 흔들린다. 이 멈춤이 무엇인지는 11절에서 갈랐다. 방법(INSTANT · INPLACE · COPY)은 같았다.

인덱스 삭제 줄은 두 번 버렸다. 처음(전체 실행)에는 송신 지연 최대 43ms, `--dd.only=dropidx` 하나만 돌린 두 번째는 JVM의 첫 일이라 송신 지연 p99가 82ms였다. 세 번째는 `-Pargs='--dd.only=add,dropidx'`로 앞에 하나를 더 돌려 JVM을 데운 뒤 깨끗했다. 위 줄이 그 값이다.

열 삭제 · 이름 바꾸기 줄의 `실패 {SQLSyntaxErrorException=…}`는 부하의 읽기가 `memo`를 고르기 때문이다(concept 4-3절). 고장이 아니다.

## 4. instant — INSTANT 64번 한도

```bash
./gradlew -q ddlLab -Pscenario=instant
```

약 30초.

```text
INSTANT 16번 뒤 TOTAL_ROW_VERSIONS = 16
…
INSTANT 를 64번 했다(추가 · 삭제 번갈아, 0.73초). TOTAL_ROW_VERSIONS = 64
다음 INSTANT: SQLException: Maximum row versions reached for table
  ddllab/orders. No more columns can be added or drop…
이제 ALGORITHM 을 적지 않고 같은 열 추가를 건다. 읽기 100 + 쓰기 50 회/초 …
결과: 성공 (4.179초, 영향 행 0) · 걸린 시간 4.18초 · 뒤의 TOTAL_ROW_VERSIONS = 0
ALTER 동안 쓰기 최대 11.1ms · 읽기 최대 24.2ms · 실패 {}
비교: 행 버전이 0 인 표에 같은 열 추가
다시 만든 뒤 TOTAL_ROW_VERSIONS = 0
성공 (0.008초, 영향 행 0)
```

스모크 실행은 재구성 4.05초였다. 64번은 두 번 다 같았다.

## 5. onlinelog — 변경 로그 한도

```bash
./gradlew -q ddlLab -Pscenario=onlinelog
```

약 1분. 한도를 128MB → 1MB → 64KB로 바꿔 가며 같은 재구성을 건다. 끝나면 한도를 기본값으로 되돌린다.

```text
### innodb_online_alter_log_max_size = 기본 128MB
  ALTER: 3.84초 뒤 성공 (3.835초, 영향 행 0)
  ALTER 동안 쓰기 769번 · 성공 100% · p99 60.4ms · 최대 94.8ms · 실패 {}
  note 열이 생겼나? true
### innodb_online_alter_log_max_size = 1MB
  ALTER: 3.29초 뒤 실패: SQLException: Creating index 'idx_user_created'
    required more than 'innodb_online_alter_log_max_size' by…
  ALTER 동안 쓰기 659번 · 성공 100% · p99 11.7ms · 최대 32.4ms · 실패 {}
  note 열이 생겼나? false
### innodb_online_alter_log_max_size = 64KB (최소)
  ALTER: 3.22초 뒤 실패: …
  note 열이 생겼나? false
```

**한 행씩 고치면 안 터졌다** — 처음 만든 장치는 한 행 `UPDATE`를 초당 1,000번 보냈다. 64KB 한도에서도 `ALTER`가 성공했다(스모크 실행). 다만 그 실행은 128MB · 1MB · 64KB 세 줄 모두 부하기가 밀려 버린 것이라 참고로만 본다(송신 지연 최대 5.03 · 11.3 · 9.39ms). 그래서 "연속 20행을 초당 200번"으로 바꿨다. 고치는 행 수는 늘리고(초당 4,000행) 문장 수는 줄여서, 부하기가 밀리지 않으면서 로그가 1MB를 넘게 했다. 한 행씩으로 다시 보려면 `-Pargs='--dd.span=1 --dd.rate=1000'`.

## 6. compat — 배포 중의 스키마 변경

```bash
./gradlew -q ddlLab -Pscenario=compat
```

약 1.5분. `orders`는 10만 행이다. 1부만은 `--dd.part=break`, 2부만은 `--dd.part=expand`.

1부의 표(열 이름 줄임: 앞 실패 = `ALTER`와 겹친 호출 중 실패):

```text
### 열 이름 바꾸기 memo → note — ALTER TABLE orders RENAME COLUMN …
  DDL: 성공 (0.013초, 영향 행 0)
  호출                 앞 실패 뒤 정상 뒤 실패 뒤 조용히 틀림
  v1 조회 (열을 적음)        0       0     249              0
  v1 저장 (열을 적음)        0       0     249              0
  SELECT * 조회              0       0       0            249
  열 목록 없는 INSERT        0     249       0              0
```

오류 칸(표 오른쪽)에는 `Unknown column 'memo' in 'field list'`가 찍힌다. 네 `ALTER` 모두 결과는 concept 5-2절의 표와 같다.

2부는 단계마다 실패 0, 조용히 틀림 0이다. 채우기 줄:

```text
### ③ v2 만 남은 뒤 채우기: note IS NULL 인 행을 1,000행씩
  100,800행을 102번에 채움 (4.9초). note 가 memo 와 다른 행: 0
```

**스모크 실행에서 고친 것** — 처음에는 ⑤를 "v3 · v4 함께 + `memo`를 `NULL` 허용으로"로 짰다. 그러자 `ALTER`가 끝나기 전에 v4의 `INSERT`(`memo`를 모름)가 돌아 167번 실패했다. 순서를 "v3만 남은 뒤 `NULL` 허용(⑤) → v4 배포(⑥)"로 나눴다. 이 실패 자체가 5-4절의 규칙(새 버전을 올리기 전에 스키마가 그 버전을 받아야 한다)을 보여 준다.

## 7. backfill — 새 열 채우기

```bash
./gradlew -q ddlLab -Pscenario=backfill
```

약 2.5분. 몇 조건만은 `-Pargs='--dd.only=1,3'`.

출력의 요약(1,000행씩은 다시 돌린 것):

```text
방법                     시간  쓰기 p99 쓰기 최대 읽기 최대  실패  잠근 행 최대
UPDATE 한 문장         14.5초  12,351ms  13,911ms  12,224ms     0     1,006,683
10,000행씩             15.3초    4.80ms    93.7ms    5.82ms     0        10,027
1,000행씩              16.6초    5.13ms    11.0ms    14.0ms     0           966
1,000행씩 + 20ms 쉼    41.7초    3.33ms    44.1ms    36.1ms     0         1,007
```

**흔들림** — 스모크 실행은 한 문장 14.29초 · 쓰기 p99 12,210ms · 읽기 p99 11,910ms, 1,000행씩 16.19초 · 쓰기 최대 5.6ms였다. 한 문장의 모양은 같다. 나눠 할 때의 최대 지연(수 ~ 수십 ms)은 실행마다 흔들린다.

**스모크 실행에서 고친 것** — 처음에는 "언두 로그 길이"(`History list length`)로 한 문장의 크기를 보려 했다. 그런데 커밋 전의 트랜잭션 하나는 그 값에 잡히지 않아 0에 가까웠다. 그래서 `innodb_trx`의 `trx_rows_locked`(한 트랜잭션이 잠근 행 수)로 바꿨다.

## 8. 문제 해결

- **`Cannot connect to the Docker daemon`** — Docker가 꺼져 있다. OrbStack이면 `orb start`.
- **포트 18307이 이미 쓰인다** — 앞 실행이 남긴 컨테이너는 다시 쓰니 괜찮다. 다른 프로그램이 쓰고 있으면 그 프로그램을 끄거나 `Box.java`의 포트를 바꾼다.
- **MySQL이 뜨는 데 오래 걸린다** — 새 컨테이너는 초기화가 있다. `ddlLab`은 `SELECT 1`이 될 때까지 최대 3분 기다리고, 넘으면 `docker logs` 끝 30줄을 보여 주며 멈춘다.
- **mdl이 중간에 멈췄다** — 긴 트랜잭션 연결은 JVM이 끝나면 닫힌다. 그래도 남은 세션이 있으면 `docker restart ddl-lab-mysql`.
- **표 끝에 `← 부하기가 밀림, 이 실행은 버린다`** — 다른 프로그램을 끄고 그 조건만 다시 돌린다(`--dd.only`).
- **`Table 'ddllab.seq1000' doesn't exist`류** — 시드 도중에 멈춘 흔적이다. 다음 실행이 다시 만든다.
- **첫 실행에 `Could not resolve …`** — 라이브러리를 아직 안 받았다. `--offline` 없이 한 번 돌린다.

## 9. 걸린 시간 · 정리

최종 실행의 시나리오별 시간(Gradle 시작 포함):

| 시나리오  | 시간  |
| --------- | ----- |
| mdl       | 4.2분 |
| algo      | 3.5분 |
| instant   | 27초  |
| onlinelog | 1.0분 |
| compat    | 1.5분 |
| backfill  | 2.6분 |

모두 합쳐 약 13분.

컨테이너 지우기 — 다른 노트의 컨테이너는 건드리지 않는다.

```bash
docker rm -f ddl-lab-mysql
```

데이터는 tmpfs(메모리)라 컨테이너와 함께 사라진다. 볼륨은 만들지 않는다.

## 10. 작은 표로 한 확인

본문의 문장 몇 개는 부하 없이 작은 표로 따로 확인했다. 실험이 끝난 뒤 `ddl-lab-mysql`에서 `mysql` 클라이언트로 돌렸다(2026-12-16 2시 7분께, 각 1번).

```bash
docker exec -it ddl-lab-mysql mysql -uroot -plab ddllab
```

**이름 바꾸기는 행 버전을 늘리나** (concept 7-2절)

```sql
CREATE TABLE chk (id INT PRIMARY KEY, a INT,
  memo VARCHAR(50) NOT NULL DEFAULT 'm',
  amount INT NOT NULL DEFAULT 0) CHARSET utf8mb4;
ALTER TABLE chk RENAME COLUMN a TO b, ALGORITHM=INSTANT;  -- 세 번
ALTER TABLE chk ADD COLUMN c INT, ALGORITHM=INSTANT;
SELECT total_row_versions FROM information_schema.innodb_tables
WHERE name = 'ddllab/chk';
```

```text
처음 0 · 이름 바꾸기 세 번 뒤 0 · 열 추가 한 번 뒤 1
```

**`ALGORITHM`을 적었을 때의 오류** (concept 4-4절)

```text
-- MODIFY memo VARCHAR(70) …, ALGORITHM=INPLACE, LOCK=NONE
ERROR 1846 (0A000): ALGORITHM=INPLACE is not supported.
  Reason: Cannot change column type INPLACE. Try ALGORITHM=COPY.
-- MODIFY amount BIGINT …, ALGORITHM=INPLACE, LOCK=NONE
(위와 같다)
-- MODIFY memo VARCHAR(70) …, ALGORITHM=INSTANT
ERROR 1846 (0A000): ALGORITHM=INSTANT is not supported.
  Reason: Need to rebuild the table to change column type.
  Try ALGORITHM=COPY/INPLACE.
```

**기본값 없는 `NOT NULL` 열을 더하면 기존 행은** (concept 5-3절) — 행 둘에 `ADD COLUMN region VARCHAR(10) NOT NULL`을 걸자 두 행 모두 빈 문자열(`''`)이었다. `@@GLOBAL.sql_mode`에는 `STRICT_TRANS_TABLES`가 있었다.

**변경 로그 한도 오류의 전체 문구** (concept 8-1절) — 실험 출력은 앞부분만 찍힌다. 컨테이너의 오류 문구 파일에서 찾았다.

```bash
docker exec ddl-lab-mysql sh -c \
  'tr "\000" "\n" < /usr/share/mysql-8.0/english/errmsg.sys |
   grep -a online_alter_log'
```

```text
Creating index '%-.192s' required more than 'innodb_online_alter_log_max_size'
bytes of modification log. Please try again.
```

**줄을 선 `ALTER`를 `KILL QUERY`하면** (concept 3-3절) — 세 연결을 차례로 열었다. A: `BEGIN; SELECT …; SELECT SLEEP(25); COMMIT;`, 1초 뒤 B: `ALTER TABLE kq ADD COLUMN w INT`, 또 1초 뒤 C: `SELECT v FROM kq WHERE id = 1`. 5초에 B를 `KILL QUERY`했다.

```text
5초: 기다리는 세션
1908  Waiting for table metadata lock  ALTER TABLE kq ADD COLUMN w INT
1909  Waiting for table metadata lock  SELECT v FROM kq WHERE id=1
5초: KILL QUERY 1908
C SELECT 끝: 3.47초 (2초에 시작)
B ALTER 끝: 4.48초 결과: ERROR 1317 (70100): Query execution was interrupted
```

"끝: 3.47초"는 시각이 아니라 그 연결이 시작한 뒤 걸린 시간이다. C는 2초에 시작해 5.5초께, B는 1초에 시작해 5.5초께 끝났다.

C는 `KILL` 직후(5초께)에 끝났다. A가 끝나는 26초께까지 기다리지 않았다.

이 확인을 한 번에 도는 셸 스크립트는 레포에 넣지 않았다. 위 SQL을 그대로 치면 된다.

## 11. 검토 뒤 확인 실험

검토에서 나온 질문 중 몇 분짜리 실험으로 가를 수 있는 것을 다시 돌렸다(2026-12-16 2시 23분 ~ 2시 32분, 하나씩 차례로). 이를 위해 실험 코드에 옵션 몇 개를 더했다(1절 표의 `--dd.limits` 아래). 또 `Box.seed`가 100만 행까지만 만들던 것을 고쳤다. 검토 전체는 [review.md](review.md)에 있다.

### 11-1. INSTANT의 50ms는 무엇인가

질문: 같은 INSTANT가 10만 행 compat에서는 0.012 ~ 0.016초, 64번 되풀이에서는 평균 11ms였다. "행 수와 상관없다"가 맞나.

```bash
./gradlew -q ddlLab -Pscenario=algo -Pargs='--dd.only=add'
./gradlew -q ddlLab -Pscenario=algo -Pargs='--dd.only=add --dd.rows=100000'
./gradlew -q ddlLab -Pscenario=algo -Pargs='--dd.only=add --dd.warmup=1'
./gradlew -q ddlLab -Pscenario=algo -Pargs='--dd.only=add --dd.ahi=off'
```

```text
조건                          ALTER 시간  그동안 쓰기 최대 · 읽기 최대
100만 행 (확인 1)               0.048초   41.5ms · 34.6ms
100만 행 (확인 2)               0.060초   51.7ms · 58.3ms
10만 행                         0.012초   4.20ms · 10.5ms
100만 행, 앞에 INSTANT 한 번      0.008초   2.37ms · 6.93ms
  (앞의 그 한 번: 0.052초)
AHI 끔 (확인 1)                 0.009초   2.01ms · 1.21ms
AHI 끔 (확인 2)                 0.008초   1.24ms · 7.29ms
```

막 만든 큰 표의 첫 정의 변경에만 붙고, 적응형 해시 인덱스를 끄면 사라졌다. concept 4-3절에 적었다. `--dd.ahi=off`는 전역 설정을 바꾸므로, 다음 실행의 `Box.up`이 다시 켠다.

### 11-2. COPY 동안 읽기가 막힌 것은 커넥션 풀 때문인가

```bash
./gradlew -q ddlLab -Pscenario=algo -Pargs='--dd.only=bigint --dd.tl=1'
./gradlew -q ddlLab -Pscenario=algo \
  -Pargs='--dd.only=bigint --dd.wrate=0 --dd.tl=1'
```

```text
읽기 100 + 쓰기 50 (4.74초)    초   요청      p99   MDL 대기  풀 대기
                             3~4    150  4,715ms        10      115
                             4~5    150  3,899ms        10      190
                             7~8    150    824ms        10      190
읽기 100, 쓰기 0 (4.67초)      3~4    100   1.36ms         0        0
                             7~8    100   54.3ms         5        0
```

쓰기를 섞으면 첫 1초 안에 커넥션 10개가 모두 MDL을 기다렸다. 읽기만이면 끝의 바꿔치기에서만 64ms 기다렸다. concept 4-3절.

### 11-3. 온라인 DDL 끝의 MDL에 타임아웃을 주면

```bash
./gradlew -q ddlLab -Pscenario=mdl -Pargs='--dd.only=6 --dd.c6t=3'
```

```text
5초     ALTER INPLACE → 11.73초 실패: Lock wait timeout exceeded
 8~10 ■   p99 2,979ms  MDL 대기 11  풀 대기 150
10~12 ■   p99 1,664ms  MDL 대기 11  풀 대기 190
12~14     p99 1.55ms
전체 p99 2,636ms · 최대 2,995ms (타임아웃 없을 때 21,177 · 21,583ms)
```

멈춤은 3초로 줄었지만 재구성은 모두 버려졌다. concept 3-5절.

### 11-4. 변경 로그 한도 — 반복과 200만 행

```bash
./gradlew -q ddlLab -Pscenario=onlinelog -Pargs='--dd.limits=1,2'
./gradlew -q ddlLab -Pscenario=onlinelog \
  -Pargs='--dd.rows=2000000 --dd.limits=0,1,2'
```

```text
100만 행, 1MB    3.29초 실패 · 3.29초 실패 · 3.29초 실패   (3번)
100만 행, 64KB   3.22초 실패 · 3.22초 실패 · 3.22초 실패   (3번)
200만 행, 128MB  8.10초 성공
200만 행, 1MB    3.27초 실패: Creating index 'PRIMARY' …
200만 행, 64KB   3.21초 실패: Creating index 'PRIMARY' …
```

200만 행의 실행에는 약 94초가 걸렸다(시드 포함). 그 전에 `--dd.rows=2000000 --dd.limits=0,1`로 한 번 돌렸는데, 시드가 100만 행에서 멈춰 실제로는 100만 행 실행이었다. 그 실행에서 1MB는 **3.77초에 성공**했다. 100만 행 1MB는 처음 실행까지 5번 중 4번 실패, 1번 성공이다. 실패 시각은 표 크기와 상관없이 3.2 ~ 3.3초였다. concept 8절.

### 11-5. 작은 표 — 방법과 재구성 여부

재구성인지는 `information_schema.innodb_tables`의 `table_id`가 바뀌는지로 봤다. 각 1번.

```text
VARCHAR(100) → (200)           INSTANT 거절 → INPLACE, table_id 그대로
MODIFY memo VARCHAR(60)         INSTANT 거절 → INPLACE, table_id 바뀜(재구성)
  (NOT NULL · DEFAULT · COMMENT 빠뜨림)
  결과: `memo` varchar(60) DEFAULT NULL
ALTER COLUMN memo SET DEFAULT ''  INSTANT
MODIFY memo VARCHAR(50) NULL      INSTANT 거절 → INPLACE, table_id 바뀜(재구성)
```

같은 때 `orders`(100만 행, 시드 직후 INSTANT 열 둘만 더함)의 크기는 데이터 124MB · 인덱스 68MB, 합 191MB였다(`ANALYZE TABLE` 뒤 `information_schema.tables`). concept 2-4 · 4-3 · 5-4절.
