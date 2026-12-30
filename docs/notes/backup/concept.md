# 백업과 시점 복구 — 지운 지 10분 된 데이터를 되살리기

백업은 새벽 3시에 돈다. 오후 2시 50분, 누군가 운영 DB에서 `DELETE FROM orders WHERE status = 'CANCELLED'`를 치려다 `WHERE`를 빠뜨렸다. 주문이 전부 지워졌고, 그 뒤에도 주문은 계속 들어온다.
새벽 백업을 되살리면 끝일까? 새벽 3시부터 오후 2시 50분까지 들어온 주문, 사고 뒤에 들어온 주문은 어디서 오나?

[기초 13 5-3 실험](../basics/13-scale.md#5-3-실험--복제는-백업이-아니다)은 "복제는 백업이 아니다"와, `mysqldump`로 뜬 백업을 되살리는 장면까지 보였다. 이 노트는 그다음을 MySQL 한 대로 직접 해 본다.

- 백업만 되살리면 무엇을 잃나. 쓰기가 들어오는 중에 뜬 백업은 표끼리 맞나
- 백업 뒤의 쓰기는 어디에 남아 있고, 사고 하나만 빼고 다시 실행할 수 있나 — **시점 복구**
- 되살린 것을 **어디에** 붓나. 운영 DB에 바로? 새 서버에?
- binlog가 지워졌거나 백업 파일이 잘렸다면 — "백업이 있다"와 "되살릴 수 있다"는 어떻게 다른가

1년 차의 목표는 하나다. `WHERE` 없는 `DELETE`를 쳤을 때 **무엇을 묻고, 무엇으로, 어디에 되살리나**를 손으로 한 번 해 본 적이 있는 것.

예제는 하나다. 주문 표 `orders`(id · 사용자 · 금액 · 상태 `status` · 만든 시각)와 주문 상품 표 `order_items`(주문 하나에 상품 한 줄)를 운영 DB 역할의 서버 `backup-lab-db`에 두고, 되살릴 때는 빈 새 서버 `backup-lab-restore`를 따로 띄운다. 1절의 실험 데이터(처음 주문 1만 건 + 쓰기 400건 + 사고)를 3 · 4절이 이어 쓰고, 2 · 5 · 6절은 같은 두 표를 건수만 바꿔(1만 ~ 100만 건) 새로 만든다. 건수가 바뀌는 곳마다 그 자리에서 밝힌다.

> **먼저 읽으면 좋은 것**
>
> - [기초 13 5-3 "복제는 백업이 아니다"](../basics/13-scale.md#5-3-실험--복제는-백업이-아니다) **(가장 중요)** — `mysqldump`, `--set-gtid-purged`, 덤프를 운영 원본에 바로 붓지 않는 이유. 이 노트는 다시 설명하지 않는다
> - [복제 지연 2-2 한 줄이 건너가는 길](../replication/concept.md#2-2-한-줄이-건너가는-길) — binlog가 무엇이고 GTID가 무엇인지
> - (막히면) [트랜잭션 노트 5절 MVCC](../transactions/concept.md#5-db는-어떻게-떼어-놓나--mvcc와-락) · [DDL 노트 3절 메타데이터 락](../ddl/concept.md#3-006초짜리-alter가-서비스를-20초-세운다--메타데이터-락-대기열) · [기초 09 3절 디스크가 꽉 차면](../basics/09-files-disk.md#3-디스크가-꽉-차면) · [용어집](../basics/glossary.md)

> 측정: MacBook Pro 2018(Intel i5-8259U, RAM 8GB) · macOS 15 · Docker(OrbStack) · MySQL 8.0.46(기본 설정에 GTID만 켬: binlog 켜짐, ROW 형식, `sync_binlog=1`), 2026-12-26. 실험마다 **세 번 이상** 돌렸고, 몇 번인지는 결과마다 적었다. 회차마다 다른 값은 범위로, 나머지는 매번 같았다. 같은 Docker에서 다른 실험이 함께 돌아 시간 값은 흔들린다. 모양과 비율을 본다. 문서로만 확인하고 재지 않은 것은 "(재지 않음)"으로 표시했다.
> 실험은 셸 스크립트(`lab/*.sh`)이고, 절차와 전체 출력은 [runbook.md](runbook.md)에 있다.
> **다운로드**: `mysql:8.0` 이미지에는 `mysqlbinlog`가 없다(서버 최소 패키지만 들어 있다). 같은 버전의 클라이언트 RPM(약 3.7MB)을 MySQL 공식 저장소에서 받아 얹은 이미지를 처음 한 번 만든다([Dockerfile](Dockerfile)).

## 목차

1. [먼저 찍어 보기](#1-먼저-찍어-보기)
2. [백업의 종류 — 그리고 쓰는 중에 뜨면](#2-백업의-종류--그리고-쓰는-중에-뜨면)
3. [시점 복구 — 백업 + binlog](#3-시점-복구--백업--binlog)
4. [어디에 되살리나 — 새 서버에서 필요한 행만](#4-어디에-되살리나--새-서버에서-필요한-행만)
5. [binlog가 없으면 — 보관 기간](#5-binlog가-없으면--보관-기간)
6. [백업이 있다 ≠ 되살릴 수 있다](#6-백업이-있다--되살릴-수-있다)
7. ["지웠다!" 직후 할 일](#7-지웠다-직후-할-일)
8. [할 수 있다 · 물어볼 것](#8-할-수-있다--물어볼-것)
9. [핵심 정리 (복습용)](#9-핵심-정리-복습용)

---

## 1. 먼저 찍어 보기

실험 데이터는 주문 표 `orders`와 주문 상품 표 `order_items`다. 처음 주문 10,000건이 있고, 쓰기 부하가 주문을 한 건씩(0.07초쯤에 한 건) 400건 넣는다. 짝수 번째마다 10건 전 주문을 결제(`PAID`)로 바꾼다. 하루를 몇십 초로 줄였다.

처음 주문 10,000건은 열에 하나가 취소(`CANCELLED`), 나머지는 결제(`PAID`)다. 쓰기 부하는 주문 10001번부터 주문 + 상품 한 줄을 한 트랜잭션으로 넣고, 새 주문은 `NEW`로 들어간다.

```text
쓰기 부하  ─────────────────────────────────────────────▶ (주문 10001 ~ 10400)
             ▲ 5초 뒤                ▲ 다시 8초 뒤
             새벽 백업(mysqldump)    사고: DELETE FROM orders  (WHERE 빠짐)
```

```bash
# lab/s1-scene.sh → sql/schema.sql · seed() · writer()
bash docs/notes/backup/lab/s1-scene.sh
```

<details>
<summary>출력 (4회차) — 이 실험 환경이 남기는 숫자</summary>

```text
[17:40:17.844] 운영 DB를 새로 띄운다
[17:40:33.781] 처음 주문 10000건을 넣었다
  binlog.000001 2998143바이트
  binlog.000002 472382바이트
  binlog.000003 197바이트
[17:40:34.079] 쓰기 부하 시작: 주문 10001번부터 400건
[17:40:39.187] 새벽 백업: mysqldump --single-transaction --source-data=2
[17:40:39.426] 백업 끝
SET @@GLOBAL.GTID_PURGED=/*!80000 '+'*/ 'fc2836da-0107-11f2-946c-32c90203ed7
-- CHANGE MASTER TO MASTER_LOG_FILE='binlog.000003', MASTER_LOG_POS=49500;
-- Dump completed on 2026-12-26 17:40:39
  백업 직후 운영 DB 주문 10090건
[17:40:47.827] 오후 사고: WHERE 를 빠뜨린 DELETE
  지워진 주문 10222건
[17:40:59.044] 쓰기 부하 끝
  지금 운영 DB 주문 178건 (id 10223 ~ 10400)
```

**출력 읽는 법** — 대괄호로 시작하는 줄은 스크립트가 단계마다 찍는 시각(운영 DB 컨테이너의 시계, 한국 시간)과 단계 이름이고, 두 칸 들여 쓴 줄은 그 단계의 결과다. `binlog.00000N` 세 줄은 처음 주문을 넣은 뒤 binlog를 새 파일(`binlog.000003`)로 넘긴 상태다. `SET @@GLOBAL.GTID_PURGED`부터 `-- Dump completed`까지 세 줄은 백업 파일 `full.sql`에서 그대로 찍은 줄이다. binlog 위치가 적힌 줄이고, [3-1 백업 파일에 적힌 "어디서부터"](#3-1-백업-파일에-적힌-어디서부터)에서 읽는다. 이 노트의 다른 스크립트는 시각 없이 `== (가)`처럼 단계 제목을 찍고, 그 아래에 결과를 두 칸 들여 찍는다.

백업 위치 · 지운 주문 수 · 사고 뒤 주문 수는 회차마다 조금씩 다르다([runbook 1절 실험 환경](runbook.md#1-실험-환경--백업--사고--쓰기-계속)의 회차 표). 3 · 4절의 숫자는 이 4회차 값이다.

</details>

**도는 순서** — 1 → 3 → 4절을 이어서 한다(3 · 4절은 이 실험 환경을 쓴다). 2 · 5 · 6절 스크립트는 DB를 새로 띄우며 실험 데이터와 백업 파일을 **지운다**. 그것을 돌린 뒤 3 · 4절로 돌아오면 `s1-scene.sh`부터 다시 돌린다.

**예측** — 답을 적은 다음 읽는다.

1. 새벽 백업 파일 하나만 새 서버에 되살린다. 주문 10,400건 중 몇 건이 돌아올까? ① 10,400건 전부 ② 사고 직전까지 ③ 백업을 뜬 순간까지
2. 백업 뒤의 쓰기는 어디에 남아 있을까? 그것을 이어 붙여 "사고가 없었던 세상"과 **완전히** 같게 만들 수 있을까?
3. 쓰기가 들어오는 중에 아무 옵션 없이 `mysqldump`로 뜨면 무슨 일이 생길까? ① 아무 일 없다 ② 표끼리 어긋난다 ③ 앱의 쓰기가 멈춘다
4. 백업 시간이 2초라면 되살리는 시간은? ① 2초쯤 ② 그보다 짧다 ③ 그보다 훨씬 길다
5. binlog를 30일 보관한다. 백업 파일이 잘렸거나, 백업 이후 binlog 파일 하나가 없으면 되살릴 때 오류가 날까?

1번의 답은 [3-1 백업 파일에 적힌 "어디서부터"](#3-1-백업-파일에-적힌-어디서부터)에서, 나머지는 각 절에서 맞춰 본다. 답을 모은 표는 [9절 핵심 정리](#9-핵심-정리-복습용)에 있다.

---

## 2. 백업의 종류 — 그리고 쓰는 중에 뜨면

### 2-1. 무엇을 복사하나, 얼마나 복사하나

| 나누는 기준 | 종류 | 무엇 | 예 |
| --- | --- | --- | --- |
| 무엇을 | **논리 백업**(logical) | 데이터를 SQL 문(`CREATE TABLE` · `INSERT`)이나 텍스트로 뽑는다. 서버에 질의해서 만든다 | `mysqldump`, MySQL Shell 덤프 |
| | **물리 백업**(physical) | 데이터 파일 자체를 복사한다 | 디스크 스냅숏, Percona XtraBackup, MySQL Enterprise Backup |
| 얼마나 | **전체 백업**(full) | 그 시점의 데이터 전부 | 새벽 덤프 |
| | **증분**(incremental) | 그 뒤의 변경분만. MySQL에서는 **binlog**가 그 변경분이다 | binlog 파일들 |

[MySQL 문서 "Backup and Recovery Types"](https://dev.mysql.com/doc/refman/8.0/en/backup-types.html)가 이렇게 나누고, 논리 백업은 물리보다 느리지만 다른 버전 · 다른 기계로 옮기기 쉽다고 적는다. 이 노트는 논리 백업(`mysqldump`) + binlog만 쓴다. 물리 백업 도구는 받지 않았다([건너뛰기 표](#지금은-건너뛰어도-되는-것)).

**전체 백업 + 그 뒤의 binlog**가 있으면 백업 시점 이후의 아무 순간으로 돌아갈 수 있다. 이것이 **시점 복구**(PITR, point-in-time recovery)이고, [3절 시점 복구](#3-시점-복구--백업--binlog)에서 한다.

### 2-2. 쓰기가 들어오는 중에 뜨면

`mysqldump`는 표를 **하나씩 차례로** 읽는다(이름 순서라 `order_items` → `orders`). 그 사이에도 주문이 들어온다면? 주문 · 주문 상품 각 100만 건에, 주문 + 상품을 한 트랜잭션으로 쉬지 않고 넣는 부하를 켜 두고 세 가지로 떠 본다.

| | 옵션 |
| --- | --- |
| (가) | 없음(기본값) |
| (나) | `--skip-lock-tables` |
| (다) | `--single-transaction` |

**예측** — 셋 각각에서 (1) 되살린 백업에 "상품 없는 주문"이 생길까? (2) 덤프하는 동안 앱의 쓰기는 멈출까?

```bash
# lab/s2-consistency.sh · dump_and_check(), lab/s2-deadlock.sh
bash docs/notes/backup/lab/s2-consistency.sh
bash docs/notes/backup/lab/s2-deadlock.sh
```

**실험 준비** — 1절 실험 환경은 쓰지 않는다. DB를 새로 띄워, 덤프 한 번이 1 ~ 2초 걸리도록 두 표를 각 100만 건으로 채운다(상품은 주문마다 한 줄). 쓰기 부하는 주문 1,000,001번부터 쉬지 않고 돈다. 켠 지 3초 뒤 (가) → (나) → (다)를 차례로 뜨고, 뜰 때마다 덤프를 새 서버에 부어 "상품 없는 주문"을 센다. "쓰기가 가장 오래 멈춤"은 덤프 동안 들어온 주문들의 `created_at` 간격 중 가장 큰 값이다. 막힌 `INSERT`는 막히기 전 시각이 찍히므로, 다음 주문과의 간격이 막힌 시간이다. 데드락은 `s2-deadlock.sh`가 따로 잰다. 처음 주문 1만 건에서, 매번 쓰기 부하를 새로 켜고 2초 뒤 기본값으로 뜨기를 20번 한다.

<details>
<summary>결과 (100만 건, 4회)</summary>

```text
                        (가) 기본값     (나) 락 없이    (다) single-transaction
쓰기가 가장 오래 멈춤   1.14 ~ 2.01초   0.04 ~ 0.31초   0.13 ~ 0.23초
되살린 상품 없는 주문   0건             35 ~ 50건       0건
```

(덤프 한 번에 1.2 ~ 2.1초. 회차별 출력은 [runbook 2-1 쓰는 중에 뜨기](runbook.md#2-1-쓰는-중에-뜨기).)

- **(나)는 표 사이가 어긋났다.** 락 없이 표마다 그냥 읽으니, `order_items`를 다 읽은 뒤 `orders`를 읽는 사이에 들어온 주문 35 ~ 50건은 주문만 있고 상품이 없다. 오류는 없다. 되살린 뒤에야 알 수 있다.
- **(가)는 맞지만 쓰기가 덤프 시간만큼 섰다.** 기본으로 켜진 `--opt` 안의 `--lock-tables`가 DB 하나의 표 전부에 읽기 락을 걸고 뜨기 때문이다. 그리고 하나 더 있다. 주문 트랜잭션이 `orders`를 잡은 채 `order_items`를 기다리고, 덤프의 `LOCK TABLES`가 `order_items`를 잡은 채 `orders`를 기다리면 **메타데이터 락 데드락**이다. 주문 1만 건에 쓰기 부하를 새로 켜고 2초 뒤 기본값으로 뜨기를 20번씩 해 보니, 쓰기 부하 쪽 트랜잭션이 `ERROR 1213 (Deadlock found …)`으로 실패한 것이 회차마다 20번 중 0 ~ 6번이었다(7회: 3 · 3 · 3 · 0 · 6 · 4 · 2번). 1213을 받아 적고 넘어가는 쓰기 부하로 바꿔도 같은 조건에서 20번 중 1번 · 3번이었다(2회). 일어날 때도 안 일어날 때도 있다. 백업이 앱 요청을 **때로 실패시킬 수 있다**([DDL 노트 3절](../ddl/concept.md#3-006초짜리-alter가-서비스를-20초-세운다--메타데이터-락-대기열)의 메타데이터 락과 같은 줄).
- **(다)만 맞고 쓰기도 안 막았다.** `BEGIN` 하나 안에서, 그 트랜잭션의 MVCC 스냅숏으로 읽는다. 덤프를 시작한 뒤 들어온 주문은 아예 안 보인다([트랜잭션 노트 5절 MVCC와 락](../transactions/concept.md#5-db는-어떻게-떼어-놓나--mvcc와-락)).

**단, 이 (다)는 `--source-data` 없이 잰 것이다.** 실제 백업처럼 binlog 위치를 남기려고 `--source-data`를 함께 주면([3-1 백업 파일에 적힌 "어디서부터"](#3-1-백업-파일에-적힌-어디서부터)에서 쓰는 옵션), `mysqldump`는 시작할 때 **`FLUSH TABLES WITH READ LOCK`(서버 전체 읽기 락)을 잠깐** 잡고 위치를 읽은 뒤 바로 푼다. 그때 오래 도는 쓰기 문장이 있으면 그 문장이 끝날 때까지 서버가 설 수 있다고 [문서](https://dev.mysql.com/doc/refman/8.0/en/mysqldump.html#option_mysqldump_source-data)가 적는다. 그 락 뒤에 다른 쓰기가 줄을 서는 모양은 DDL 노트 3절의 메타데이터 락 대기열과 같다(재지 않음). 이 락에는 `RELOAD` 권한이 필요하고, GTID를 켠 서버에서는 8.0.32부터 `--single-transaction`만으로도 `RELOAD` 또는 `FLUSH_TABLES`가 필요하다.

`--single-transaction`의 조건([문서](https://dev.mysql.com/doc/refman/8.0/en/mysqldump.html#option_mysqldump_single-transaction)): InnoDB 표에만 일관된다. 덤프 도중 다른 연결이 `ALTER` · `DROP` · `RENAME` · `TRUNCATE TABLE`을 하면 안 된다. 백업 시간에 배치성 DDL과 긴 쿼리를 겹치지 않는다.

</details>

### 2-3. 뜨는 시간과 되살리는 시간

쓰기 없이 주문 수만 바꿔 `--single-transaction`으로 뜨고, 새 서버에 붓는다. 스크립트 한 번이 같은 새 서버에 세 번 뜨고 붓는다(아래 범위는 그 세 번).

```bash
# lab/s2-size.sh (인자 = 두 표의 건수)
bash docs/notes/backup/lab/s2-size.sh 100000
bash docs/notes/backup/lab/s2-size.sh 1000000
```

**실험 준비** — 스크립트마다 DB를 새로 띄워 두 표를 인자의 건수만큼 채운다. 같은 새 서버에 세 번 부으려고 덤프에서 GTID 줄은 뺐다(`--set-gtid-purged=OFF`. 빼지 않으면 둘째 붓기가 `ERROR 3546`으로 멈춘다). 시간은 셸 `time`이 잰 실제 걸린 시간이다.

<details>
<summary>결과</summary>

| 주문 · 상품 각 | 덤프 파일 | 뜨는 시간 | 되살리는 시간 |
| --- | --- | --- | --- |
| 10만 건 | 7MB | 0.12 ~ 0.81초 | 2.7 ~ 8.1초 |
| 100만 건 | 66MB | 1.7 ~ 6.8초 | 18.6 ~ 33.8초 |

**되살리는 데 3 ~ 65배(대개 10배 안팎) 걸렸다.** 뜨기는 읽어서 글자로 쓰는 일이고, 되살리기는 `INSERT`를 다시 실행해 인덱스를 다시 만들고 redo · binlog에 쓰는 일이다([redo는 용어집](../basics/glossary.md#내구성--fsync)). [mysqldump 문서](https://dev.mysql.com/doc/refman/8.0/en/mysqldump.html#mysqldump-performance)도 되살리기가 "매우 느릴 수 있다"고, 큰 데이터에는 빠르거나 확장되는 방법이 아니라고 적는다. 100만 건에 30초면 1억 건은 단순 계산으로 한 시간이 넘는다. 이 시간이 [6-2 복원 연습](#6-2-복원-연습과-두-가지-목표--rpo--rto)에서 다룰 RTO(다시 쓸 수 있게 되기까지 걸려도 되는 시간)다.

</details>

---

## 3. 시점 복구 — 백업 + binlog

1절의 실험 환경(`s1-scene.sh`)을 띄운 상태에서 이어 한다. 2 · 5 · 6절 스크립트를 돌렸다면 실험 환경이 지워졌으니 `s1-scene.sh`부터 다시 돌린다. 새 서버(`backup-lab-restore`)를 따로 띄워 거기에 되살린다. 스크립트 하나가 3절의 (가) ~ (바)를 차례로 한다.

```bash
# lab/s3-pitr.sh → lab/common.sh · restore_dump() · find_accident()
bash docs/notes/backup/lab/s3-pitr.sh
```

**실험 준비** — 1절 실험 환경이 남긴 것에서 시작한다. 운영 DB에는 사고 뒤 주문 178건(id 10223 ~ 10400)만 있고, 백업 `full.sql`과 binlog `binlog.000003`이 있다. 사고를 찾기만 하는 (나)를 빼고, (가) · (다) ~ (바)는 매번 새 서버를 볼륨까지 지우고 다시 띄워 백업부터 붓는다. 그리고 새 서버에 **정답 표** `answer.orders`를 만든다. 사고가 없었다면 있어야 할 주문 1 ~ 10400을 1절의 규칙으로 계산한 표다(처음 주문은 열에 하나 `CANCELLED` · 나머지 `PAID`, 쓰기 부하의 주문은 짝수이고 마지막 주문보다 10 이상 앞이면 `PAID`, 아니면 `NEW`). binlog는 운영 DB 컨테이너 안에서 `mysqlbinlog`로 풀어 새 서버로 보낸다. 명령의 `mysql -h restore`에서 `restore`가 compose 안에서 새 서버를 부르는 이름이다.

**출력 읽는 법** — `== (가)`처럼 단계 제목 한 줄 뒤에, 되살린 `shop.orders`를 정답 표와 견준 결과가 두 칸 들여 나온다. `주문 N건 / 정답 10400건`은 두 표의 주문 수, `정답에 있는데 없는 주문`은 되살리지 못한 주문, `있는데 상태가 다른 주문`은 행은 있지만 `status`가 정답과 다른 주문이다. 스크립트는 `정답에 없는 주문` 줄도 찍지만 4회차 출력에서 모두 0건이라 아래에서는 뺐다(전체 출력은 [runbook 3절 시점 복구](runbook.md#3-시점-복구)).

### 3-1. 백업 파일에 적힌 "어디서부터"

`--source-data=2`(8.0.26 전에는 `--master-data`)를 주면 덤프가 **뜬 순간의 binlog 위치**를 주석으로 남긴다. GTID를 켠 서버면 기본값(`--set-gtid-purged=AUTO`)이 그 순간까지의 GTID 집합도 남긴다.

```bash
# lab/s1-scene.sh · 새벽 백업 (운영 DB 컨테이너 안에서 dbsh로)
mysqldump -uroot --single-transaction --source-data=2 shop orders order_items \
  > /backup/full.sql
```

```text
SET @@GLOBAL.GTID_PURGED=/*!80000 '+'*/ 'fc2836da-…:1-…';
-- CHANGE MASTER TO MASTER_LOG_FILE='binlog.000003', MASTER_LOG_POS=49500;
```

- **binlog 위치**는 "파일 이름 + 그 파일 안의 바이트 위치"다. 이 백업에는 `binlog.000003`의 49500번째 바이트까지가 들어 있다. 이어 붙일 곳은 그다음이다.
- **GTID**는 커밋마다 붙는 `서버UUID:번호`다. `GTID_PURGED` 줄은 "이 번호들의 트랜잭션은 이 백업에 이미 들어 있다"는 표시다. 백업을 부은 서버는 이 번호들을 "이미 한 것"으로 기억한다(이 기억을 [3-4 GTID로, 시각으로](#3-4-gtid로-시각으로)에서 쓴다).
- 8.0.46의 주석은 `CHANGE MASTER TO`였다. 8.4 문서는 `CHANGE REPLICATION SOURCE TO`로 적는다(재지 않음).

<details>
<summary>1번 답 — 백업만 되살리면</summary>

```text
== (가) 백업 파일만 되살리면
  주문 10082건 / 정답 10400건
  정답에 있는데 없는 주문 318건
  있는데 상태가 다른 주문 5건 (id 10074,10076,10078,10080,10082)
```

"정답"은 쓰기 부하의 규칙으로 계산해 만든 표 `answer.orders`다(사고가 없었다면 있어야 할 주문). **③ 백업을 뜬 순간까지**다. 덤프가 끝났을 때(운영 10,090건)가 아니라 **시작한 순간의 스냅숏**(10,082건, 4회 10,079 ~ 10,085건)이다. 그 뒤의 주문 318건과, 그 뒤에 결제로 바뀐 5건(4회 모두 5건, 검토 때 다시 돈 1회는 6건)의 상태가 없다.

</details>

### 3-2. 사고 이벤트 찾기

binlog는 그냥 읽으면 바이너리다. `mysqlbinlog`로 글자로 푼다. 8.0 기본인 **ROW 형식** binlog는 SQL 문장이 아니라 **바뀐 행 하나하나**를 적는다. 그 행 이벤트를 `--base64-output=decode-rows -v`로 SQL처럼 보이게 한다(`-vv`는 열 타입 주석까지).

```bash
# 설명용 명령 (레포에 없음) — 실제 코드는 lab/common.sh · find_accident()
mysqlbinlog --base64-output=decode-rows -v /var/lib/mysql/binlog.000003 \
  | grep -n 'DELETE FROM `shop`.`orders`' | head -3
```

사고 트랜잭션은 `-vv`로 풀면 이렇게 생겼다(사이의 이벤트 줄과 `@4` · `@5` 줄은 뺐다).

```text
# at 136770                                ← 사고 트랜잭션이 시작하는 위치
#261226 17:40:47 server id 1 ... GTID ...
SET @@SESSION.GTID_NEXT= 'fc2836da-…:353'/*!*/;
BEGIN
### DELETE FROM `shop`.`orders`
### WHERE
###   @1=1 /* LONGINT meta=0 nullable=0 is_null=0 */
###   @2=1 /* INT meta=0 nullable=0 is_null=0 */
###   @3=2000 /* INT meta=0 nullable=0 is_null=0 */
### DELETE FROM `shop`.`orders`
...                                        (### DELETE 10,222번)
COMMIT/*!*/;
# at 439637                                ← 사고 다음 트랜잭션의 위치
```

- `#261226 17:40:47`은 그 이벤트의 시각이다. 앞 여섯 자리가 26년 12월 26일, 뒤가 시:분:초다. 이 노트의 컨테이너는 `TZ: Asia/Seoul`이라 한국 시간이고, 뒤의 [3-4 GTID로, 시각으로](#3-4-gtid로-시각으로)에서 `--stop-datetime`에 이 값을 그대로 넣었다(시간대 문제는 [7절 "지웠다!" 직후 할 일](#7-지웠다-직후-할-일)의 5번).
- `DELETE FROM orders` 한 문장이 binlog에서는 지운 행 10,222개다. 302,867바이트, 한 행에 약 30바이트였다.
- `@1 ~ @5`(열 순서)는 지우기 **전** 값이다. 이것을 **before image**라고 한다. `binlog_row_image`가 기본값 `FULL`이라 모든 열이 남는다. 백업 없이 이것을 `INSERT`로 뒤집는 flashback 도구가 있다([건너뛰기 표](#지금은-건너뛰어도-되는-것)).
- 찾을 것은 셋이다. 사고 트랜잭션이 **시작하는 위치**(136770), **끝난 뒤 위치**(439637), **GTID**(`…:353`). 스크립트는 이것을 awk로 뽑는다(`lab/common.sh`의 `find_accident`).

`s3-pitr.sh`의 (나)가 그렇게 뽑은 값을 찍는다(4회차, [runbook 3절 시점 복구](runbook.md#3-시점-복구)). 그 아래에는 첫 행의 before image가 이어진다.

```text
== (나) 사고 이벤트 찾기
  백업에 적힌 binlog 위치: binlog.000003 의 49500
  사고 트랜잭션 GTID fc2836da-0107-11f2-946c-32c90203ed7b:353
  binlog 위치 136770 ~ 439637, 시각 #261226 17:40:47
  지운 행(### DELETE 줄 수): 10222
```

### 3-3. 위치로 이어 붙이기 — 사고 하나만 빼고

```bash
# lab/s3-pitr.sh · (다) 부분 — 변수 자리에 4회차 값
# 앞 구간: 백업 위치 ~ 사고 직전
mysqlbinlog --start-position=49500 --stop-position=136770 binlog.000003 \
  | mysql -h restore -uroot
# 뒤 구간: 사고 직후 ~ 끝
mysqlbinlog --start-position=439637 binlog.000003 | mysql -h restore -uroot
```

`--stop-position=N`은 "시작 위치가 N 이상인 첫 이벤트에서 멈춘다"는 뜻이다([mysqlbinlog 문서](https://dev.mysql.com/doc/refman/8.0/en/mysqlbinlog.html#option_mysqlbinlog_stop-position)). 사고 트랜잭션은 그 자리에서 시작하므로 빠진다.

**예측 2의 뒷부분** — 사고 하나만 빼고 다 다시 실행했다. 정답 표와 완전히 같을까?

<details>
<summary>결과 (4회)</summary>

```text
== (다) 위치로: 백업 위치 ~ 사고 직전, 사고 직후 ~ 끝
  사고 직전까지 부은 뒤 주문 10222건
  주문 10400건 / 정답 10400건
  정답에 있는데 없는 주문 0건
  있는데 상태가 다른 주문 5건 (id 10214,10216,10218,10220,10222)
```

주문 수는 맞는데 **상태가 다른 주문이 5건**(4회 모두 5건) 있다. 모두 사고 직전 10건 안의 짝수 주문이다.

쓰기 부하는 사고 **뒤에** "10건 전 주문을 결제로" 바꾸는 `UPDATE`를 계속 보냈다. 그 주문은 이미 지워져 있어서 `UPDATE`는 **0행**을 바꿨고, ROW 형식 binlog에는 바뀐 행만 남으니 **아무것도 남지 않았다**. 되살린 세상에는 그 주문이 있지만, 결제로 바꾸라는 기록은 어디에도 없다.

**사고 뒤의 쓰기는 "사고가 난 세상"을 보고 한 일이다.** binlog를 다시 실행해도 그 세상에서 일어난 일만 돌아온다. 0행 `UPDATE`, "없으니 새로 만들자"는 `INSERT`, 사고를 보고 사용자가 한 행동은 돌아오지 않는다. 시점 복구 뒤에는 **사고 시각 이후에 바뀌었어야 할 것**을 앱 로그 · 결제 기록 같은 다른 출처와 맞춰 본다.

</details>

### 3-4. GTID로, 시각으로

같은 일을 다른 기준으로 해 본다. 매번 새 서버를 비우고 백업부터 다시 붓는다.

```bash
# lab/s3-pitr.sh · (라) · (마) 부분 — 변수 자리에 4회차 값
# (라) 파일 처음부터, 사고 GTID만 빼고
mysqlbinlog --exclude-gtids='fc2836da-…:353' binlog.000003 | mysql -h restore …
# (마) 시각으로 멈추기 — 사고가 일어난 초
mysqlbinlog --start-position=49500 --stop-datetime='2026-12-26 17:40:47' …
```

**예측** — (라)는 백업에 이미 든 트랜잭션까지 파일 처음부터 다시 붓는다. 괜찮을까? (마)는 (다)의 "사고 직전까지 10,222건"과 같을까?

<details>
<summary>결과 (4회)</summary>

```text
== (라) GTID 로: binlog.000003 을 파일 처음부터, 사고 GTID 만 빼고
  주문 10400건 / 정답 10400건        (상태가 다른 주문 5건 — (다)와 같다)
== (마) 시각으로: --stop-datetime='2026-12-26 17:40:47' (사고가 일어난 초)
  부은 뒤 주문 10206건 (위치로 멈춘 (다)는 10222건)
```

- **(라)는 (다)와 같은 결과다.** 새 서버는 백업의 `GTID_PURGED`로 "이 번호들은 이미 했다"를 안다. 이미 한 GTID의 트랜잭션은 **에러 없이 건너뛴다**. 그래서 시작 위치를 정확히 몰라도 된다. 같은 일을 GTID를 떼고(`--skip-gtids`) 하면 백업에 이미 든 주문을 다시 넣다가 멈춘다(`s3-pitr.sh`의 (바), [runbook 3절 시점 복구](runbook.md#3-시점-복구)).

```text
  ERROR 1062 (23000) at line 37: Duplicate entry '10001' for key 'orders.PRI
  mysql 종료 코드 1
```

- **(마)는 16건(4회 2 ~ 17건) 모자랐다.** `--stop-datetime`은 "시각이 그 값 **이상**인 첫 이벤트에서 멈춘다"이고 binlog 시각은 **초 단위**다. 사고와 같은 초의 앞부분에 커밋된 주문까지 잘렸다. [MySQL 문서](https://dev.mysql.com/doc/refman/8.0/en/point-in-time-recovery-positions.html)도 시각 범위로 멈추면 이벤트를 놓칠 위험이 더 크다며 **시각은 사고를 찾는 데만 쓰고, 멈추는 것은 위치로** 하라고 한다.

</details>

---

## 4. 어디에 되살리나 — 새 서버에서 필요한 행만

운영 DB에 백업을 바로 붓지 않는 이유는 [기초 13 5-3 실험 "복제는 백업이 아니다"](../basics/13-scale.md#5-3-실험--복제는-백업이-아니다)에 있다. 선택지는 둘이다.

| | 새 서버를 운영으로 바꾸기(접속 주소 교체) | 필요한 행만 운영으로 옮기기 |
| --- | --- | --- |
| 하는 일 | 사고 직전 + 사고 뒤까지 되살린 새 서버로 앱을 돌린다 | 새 서버에서 지워진 행만 뽑아 운영 DB에 넣는다 |
| 값 | 되살리는 동안 들어온 쓰기를 다시 옮겨야 하고, 접속 주소를 바꾸는 동안 선다 | 운영은 계속 돈다. 옮기는 행이 겹치거나 빠지는지 확인해야 한다 |

이 노트는 뒤의 것을 한다. 2 · 5 · 6절을 돌렸다면 `s1-scene.sh`부터 다시 돌린다.

1. **새 서버**에 백업을 붓고 binlog를 **사고 직전까지만** 이어 붙인다(3-3 위치로 이어 붙이기의 앞 구간 명령).
2. 거기서 **지워진 행만** 뽑는다. 운영 DB에는 사고 뒤에 들어온 주문 178건이 살아 있으니 그대로 둔다.
3. 운영 DB에 넣는다.

```bash
# lab/s4-move.sh → lab/common.sh · restore_dump() · find_accident()
bash docs/notes/backup/lab/s4-move.sh     # s1-scene.sh 다음에
```

**실험 준비** — 1절 실험 환경이 남긴 운영 DB(사고 뒤 주문 178건, id 10223 ~ 10400)에서 시작한다. 스크립트는 새 서버를 비우고 백업을 부은 뒤 사고 직전까지 이어 붙인다. 이때 새 서버의 주문은 id 1 ~ 10222다. (가)에서 옮길 덤프를 두 가지로 뜬다. `move-plain.sql`은 `--no-create-info` · `--insert-ignore` 없이, `move.sql`은 그 둘을 넣어 같은 범위를 뜬 파일이다. (나)에서 `move.sql`만 운영 DB에 붓고, 운영 DB에 만든 정답 표와 견준다.

MySQL은 서버를 건너는 `INSERT … SELECT`가 없다. 새 서버에서 **표 일부만** 덤프해 운영 DB에 붓는다. 손으로 하는 절차는 [runbook 4절 새 서버에서 필요한 행만 옮기기](runbook.md#4-새-서버에서-필요한-행만-옮기기)에 있다.

```bash
# lab/s4-move.sh · (가)의 move.sql — $HI 자리에 10222
mysqldump -uroot --set-gtid-purged=OFF --no-create-info --insert-ignore \
  --where='id <= 10222' shop orders > /backup/move.sql
```

| 옵션 | 이 장면에서 보이는 것 |
| --- | --- |
| `--no-create-info` | 덤프에서 `DROP TABLE` · `CREATE TABLE`이 빠진다(빼지 않은 덤프는 `DROP TABLE` 1줄) |
| `--insert-ignore` | 첫 문장이 `INSERT  IGNORE INTO`가 된다. 이미 있는 id는 건너뛴다 |
| `--where` | 사고 직전 범위(id 1 ~ 10222)만 들어간다 |
| `--set-gtid-purged=OFF` | GTID 줄이 빠진다. 넣으면 운영 DB에서 `ERROR 3546`(기초 13 5-3 "복제는 백업이 아니다"에서 본 오류) |

**예측** — `--no-create-info` **없이** 뜬 덤프를 운영 DB에 부으면, 사고 뒤에 들어온 주문 178건은 어떻게 될까?

<details>
<summary>결과</summary>

```text
== (가) 옮길 덤프 두 가지 — DROP TABLE 이 들어 있나
  move-plain.sql: DROP TABLE 1줄, INSERT 문 1개, 첫 INSERT 는 'INSERT INTO'
  move.sql: DROP TABLE 0줄, INSERT 문 1개, 첫 INSERT 는 'INSERT  IGNORE INTO'
== (나) --no-create-info --insert-ignore 덤프를 운영 DB 에 붓는다
  운영 DB 주문 10400건
  정답에 있는데 없는 주문 0건
  상태가 다른 주문 5건 (id 10214,10216,10218,10220,10222)
  order_items 10400건 — DELETE 는 orders 만 지웠다
```

**사라진다.** `move-plain.sql`은 `DROP TABLE IF EXISTS` → `CREATE TABLE` → `INSERT`(id 10222까지)라서, 부으면 표가 다시 만들어지고 178건이 없는 표가 된다. 이 노트는 덤프에 `DROP TABLE`이 든 것까지만 확인했다(붓지는 않음). 덮어쓰는 장면은 [기초 13 5-3 실험 "복제는 백업이 아니다"](../basics/13-scale.md#5-3-실험--복제는-백업이-아니다)에 있다.

`--no-create-info --insert-ignore`로 부으면 주문 수는 정답과 같다(4회). 상태가 다른 5건은 3-3 위치로 이어 붙이기에서 본 그 주문이다. 운영 DB에 직접 옮겨도 사고 뒤 0행이 된 `UPDATE`는 돌아오지 않는다.

</details>

**`UPDATE` 사고라면** 행은 그대로 있고 값만 틀렸으니 `--insert-ignore`는 전부 건너뛰어 아무것도 안 고친다. 그때는 새 서버의 바른 값을 운영 DB의 임시 표로 옮긴 뒤 `UPDATE … JOIN`으로 고친다(이 노트는 해 보지 않았다).

---

## 5. binlog가 없으면 — 보관 기간

시점 복구는 **백업 위치부터 사고까지 binlog가 하나도 빠짐없이** 있어야 한다. 직접 운영하는 MySQL 8.0의 기본값은 이렇다(관리형 DB인 RDS는 binlog 보관 기본값이 다르다 — [6-3 관리형 DB(AWS RDS)라면](#6-3-관리형-dbaws-rds라면)).

```bash
# lab/s5-binlog.sh → sql/schema.sql · seed() · writer()
bash docs/notes/backup/lab/s5-binlog.sh
```

```text
== (가) 8.0 기본값
expire_s: 2592000          ← binlog_expire_logs_seconds = 30일
auto_purge: 1              ← binlog_expire_logs_auto_purge (8.0.29~)
max_size: 1073741824       ← max_binlog_size 1GB 마다 새 파일
```

**30일이 지난 binlog 파일은 지워진다.** 늘 지우는 것이 아니라 binlog가 다음 파일로 넘어갈 때와 서버가 다시 뜰 때 지난 것을 지운다([문서](https://dev.mysql.com/doc/refman/8.0/en/replication-options-binary-log.html#sysvar_binlog_expire_logs_seconds)). 파일은 1GB가 차거나, 서버가 다시 뜨거나, `FLUSH BINARY LOGS` 때 다음 번호로 넘어간다. 손으로 지우는 명령은 `PURGE BINARY LOGS TO '파일'`이다.

실험은 백업 → 사흘 동안 하루 100건씩 주문 → 날마다 binlog를 넘긴 뒤, 백업 위치가 든 파일과 그다음 파일이 지워졌다고 치고 `PURGE` 한다.

**실험 준비** — 이 스크립트도 DB를 새로 띄우므로 1절 실험 환경은 지워진다. 처음 주문 1만 건을 넣고 백업을 뜨면 백업 위치는 `binlog.000002`에 적힌다. 날마다 넣는 주문은 id 11000 · 12000 · 13000번부터 100건씩이고, 사흘 뒤 운영 DB는 10,300건이다. (라)의 "날마다 들어온 주문"은 되살린 주문을 id 1,000 단위로 묶어 센 줄이다(11000번대가 1일째).

**예측** — (1) 백업 위치부터 이어 붙이려 하면? (2) 그래도 남은 binlog만 새 서버에 이어 붙이면 오류가 날까?

<details>
<summary>결과 (3회 모두 같은 모양)</summary>

```text
== (다) 백업 위치부터 이어 붙이려 하면
mysqlbinlog: File '/var/lib/mysql/binlog.000002' not found (OS errno 2 - No
ERROR: Could not open log file
  mysqlbinlog 종료 코드 1
== (라) 그래도 남은 binlog 만 새 서버에 이어 붙이면
  mysql 종료 코드 0
  되살린 주문 10100건 (운영 DB 는 10300건)
  날마다 들어온 주문: 3일째 100건
```

(1)은 파일이 없다고 바로 멈춘다. **(2)가 무섭다.** 오류 없이(종료 코드 0) 3일째 주문만 들어가고, 1 · 2일째 200건은 **말없이 빠졌다**. 새 주문은 기존 행과 부딪치지 않으니 아무도 막지 않는다. 알아보는 법: `SHOW BINARY LOGS`에 백업의 `MASTER_LOG_FILE`이 아직 있는지 본다. GTID로 보는 법은 [runbook 5절 binlog 보관](runbook.md#5-binlog-보관).

</details>

그래서 binlog 보관은 백업 주기와 같이 정한다.

- 보관 기간 ≥ **백업 주기 + 되살릴 수 있어야 하는 기간**. 주 1회 백업에 binlog 3일이면 사흘 넘게 지난 백업에서는 이어 붙일 수 없다.
- binlog는 DB 서버의 디스크를 먹는다. 디스크가 차서 보관 기간을 줄이는 일이 흔하다([기초 09 3절 디스크가 꽉 차면](../basics/09-files-disk.md#3-디스크가-꽉-차면)). 3-2에서 찾은 사고 하나(1만 행 삭제)가 300KB였으니 1억 행 대량 작업이면 GB 단위다. 줄이기 전에 binlog를 **서버 밖으로 복사해 두는지**부터 본다(복사하는 명령은 [7절 "지웠다!" 직후 할 일](#7-지웠다-직후-할-일)의 3번).

---

## 6. 백업이 있다 ≠ 되살릴 수 있다

### 6-1. 잘린 백업

"새벽 백업이 매일 돌고 있다"는 cron 로그는 백업 파일이 **온전하다**는 뜻이 아니다. 100만 건(덤프 66MB)으로 두 장면을 만든다. 8MB짜리 작은 디스크에 덤프하기, gzip으로 줄이며 뜨다가 1초 만에 `mysqldump`를 죽이기(`timeout 1`).

```bash
# lab/s6-broken.sh → sql/schema.sql · seed()
bash docs/notes/backup/lab/s6-broken.sh
```

**실험 준비** — DB를 새로 띄워 두 표를 100만 건씩 채운다. 8MB 디스크는 운영 DB 컨테이너의 `/small`(compose의 `tmpfs`)이다. (다)는 (나)에서 잘린 gz 덤프를 빈 새 서버에 붓고, (라)는 온전한 덤프에서 마지막 `INSERT INTO orders` 문 앞까지만 남긴 파일을 붓는다. 출력의 `끝 줄:`은 파일 끝 60바이트 중 마지막 줄을 50자까지 찍은 것이다.

**예측** — (1) `mysqldump … | gzip > 파일` 중 `mysqldump`가 죽으면 그 줄의 종료 코드는? (2) 그렇게 덤프가 잘린 채 압축된 gz 파일을 `gzip -t`로 검사하면? (3) 잘린 덤프를 부으면 `mysql`이 오류를 낼까?

<details>
<summary>결과 (2회차. 3회 모두 모양이 같았다)</summary>

```text
== (가) 8MB 디스크에 덤프하면
  mysqldump 종료 코드 5
  mysqldump: Got errno 28 on write
  파일 8388608바이트
== (나) gzip 으로 줄이며 뜨다가 1초 만에 죽으면(timeout 1)
  파이프 종료 코드 0 (pipefail 없이)
  파이프 종료 코드 124 (set -o pipefail)
  gzip -t: 정상
  끝 줄: 600'),(308319,319,20000,'PAID','2026-12-26 17:21:1
  온전한 덤프의 끝 줄:
    -- Dump completed on 2026-12-26 17:21:34
== (다) 잘린 덤프를 새 서버에 부으면
  ERROR 1064 (42000) at line 97: You have an error in your SQL syntax; …
  mysql 종료 코드 1
  order_items 1000000건
  orders 297089건
== (라) 잘리는 자리가 문장 경계라면 — 마지막 INSERT 문 앞에서 자른 파일
  mysql 종료 코드 0
  order_items 1000000건, orders 985422건
```

1. **0이다.** 셸 파이프의 종료 코드는 **마지막 명령**(gzip)의 것이다. `set -o pipefail`을 켜야 `mysqldump`의 실패(124 = timeout)가 보인다. 디스크가 꽉 찬 (가)는 `mysqldump`가 직접 5를 냈지만, 스크립트가 종료 코드를 안 보면 똑같이 "백업 완료"다.
2. **정상이다.** 이 장면은 앞에서 `mysqldump`가 죽고 gzip은 입력 끝을 받아 **스스로 정상 종료**한 경우다. gzip은 받은 만큼을 온전히 압축했으니 압축 파일은 깨지지 않았다. 덤프가 끝까지 쓰인 것과는 다르다. gz 파일 **자체가** 잘리면(복사가 중간에 끊기거나 gzip이 죽으면) `gzip -t`가 종료 코드 1로 잡는다. 못 잡는 것은 온전한 gz에 담긴 잘린 덤프다.
3. **문장 중간에서 잘리면 오류(1064)지만, 이미 들어간 것은 남는다.** `order_items`는 다 들어갔고 `orders`는 들어가다 멈췄다(3회 29만 ~ 79만 건, 죽은 순간에 따라 다르다). 문장 경계에서 잘리면 (라)처럼 **오류도 없다**(3회 모두 98만 5,422건, 종료 코드 0).

온전한 덤프는 마지막 줄이 `-- Dump completed on …`이다(`--comments`가 기본으로 켜져 있을 때, [문서](https://dev.mysql.com/doc/refman/8.0/en/mysqldump.html#option_mysqldump_dump-date)). 백업 스크립트는 종료 코드(`pipefail`)와 이 끝 줄을 둘 다 본다. 그래도 "되살려지는가"는 **되살려 봐야** 안다.

</details>

### 6-2. 복원 연습과 두 가지 목표 — RPO · RTO

백업은 정기적으로 **새 서버에 실제로 되살려 본다**(복원 연습). 그때 두 숫자를 잰다.

| 용어 | 풀어 쓰면 | 이 노트에서 |
| --- | --- | --- |
| **RPO**(Recovery Point Objective, 복구 시점 목표) | 사고가 나면 **얼마만큼의 데이터를 잃어도 되나**. 시간으로 말한다 | 덤프만: 백업 주기만큼(하루). 덤프 + binlog: binlog를 서버 밖에 둔 곳까지 |
| **RTO**(Recovery Time Objective, 복구 시간 목표) | 사고가 나서 **다시 쓸 수 있게 되기까지 얼마나 걸려도 되나** | 새 서버 띄우기 + 덤프 붓기(100만 건 19 ~ 34초) + binlog 실행 + 확인 + 옮기기 |

RTO는 연습해 보기 전에는 모른다. 2-3 뜨는 시간과 되살리는 시간에서 본 것처럼 되살리기는 뜨기보다 훨씬 오래 걸리고, 사고 당일에는 위치 찾기 · 확인 · 옮기기가 더해진다.

### 6-3. 관리형 DB(AWS RDS)라면

RDS는 자동 백업과 5분마다 올리는 트랜잭션 로그로 시점 복구를 해 준다. 보관은 0 ~ 35일(콘솔로 만들면 기본 7일, API · CLI는 1일), 복구하면 원본을 고치지 않고 **새 DB 인스턴스**가 생긴다([보관](https://docs.aws.amazon.com/AmazonRDS/latest/UserGuide/USER_WorkingWithAutomatedBackups.BackupRetention.html) · [시점 복구](https://docs.aws.amazon.com/AmazonRDS/latest/UserGuide/USER_PIT.html)). 직접 운영할 때와 다른 점만 적는다(직접 해 보지 않음).

- **멈추는 기준은 시각뿐이다.** binlog 위치를 고를 수 없으니 3-4 (마) 시각으로 멈추기에서 본 "같은 초" 문제가 그대로 있다. 사고 직전 초로 되살리고, 모자란 몇 초는 4절처럼 필요한 행만 옮겨 맞춘다.
- **binlog 보관 기본값이 다르다.** RDS for MySQL의 `binlog retention hours` 기본은 NULL(= 보관 안 함, 가능한 한 빨리 지움, 최대 168시간)이다([문서](https://docs.aws.amazon.com/AmazonRDS/latest/UserGuide/mysql-stored-proc-configuring.html)). 5절 보관 기간에서 본 30일은 직접 운영할 때의 값이다.
- **시간대.** RDS CLI의 복구 시각(`--restore-time`)은 UTC로 적는다. 콘솔은 화면의 지역 시간으로 보여 준다. 9시간 차이를 섞지 않는다.
- **새 인스턴스의 설정.** 복구 화면에서 파라미터 그룹 · 옵션 그룹 · 보안 그룹을 원본과 같게 골랐는지 본다. 다르면 앱이 붙지 못하거나 다르게 동작한다.

---

## 7. "지웠다!" 직후 할 일

3 ~ 6절에서 한 것을 사고 당일의 순서로 놓았다.

0. **아직 커밋 전인가?** 트랜잭션 안에서 쳤다면(`START TRANSACTION` 뒤) `ROLLBACK` 한 줄로 끝난다. 창을 닫거나 다른 명령을 치기 전에 본다. `mysql` 클라이언트는 기본이 autocommit이라 그냥 친 `DELETE`는 이미 커밋됐다.
1. **멈추고 알린다.** 혼자 고치려 들지 않는다. 같은 명령을 다시 치지 않는다.
2. **쓰기를 멈출지 정한다.** 멈추면 3-3의 "사고 뒤 쓰기가 사고를 보고 한 일"이 더 쌓이지 않는다. 대신 서비스가 선다. 정하는 사람은 따로 있다.
3. **binlog를 지킨다.** `SHOW BINARY LOGS`로 백업 위치부터 지금까지 파일이 다 있는지 본다. 서버 밖으로 복사하는 방법은 `mysqlbinlog --read-from-remote-server --raw`(+ `--stop-never`로 계속 받기, [문서](https://dev.mysql.com/doc/refman/8.0/en/mysqlbinlog-backup.html)). 보관 기간을 늘리는 것은 서버 설정이라 DB 운영 담당에게 부탁한다.
4. **새 서버를 일찍 띄운다.** 백업 붓기가 가장 오래 걸린다(2-3). 사고를 찾는 동안 백업을 먼저 붓기 시작한다. 마지막 온전한 백업인지 끝 줄을 본다(6-1).
5. **사고 이벤트를 찾는다.** 대략의 시각으로 binlog를 좁히고 `mysqlbinlog --base64-output=decode-rows -v`로 시작 위치 · 끝 위치 · GTID를 적는다(3-2). `--start-datetime` · `--stop-datetime`과 출력의 시각은 **`mysqlbinlog`를 돌리는 기계의 지역 시간**이다([문서](https://dev.mysql.com/doc/refman/8.0/en/mysqlbinlog.html#option_mysqlbinlog_start-datetime)). 옵션과 출력은 같은 시간대라 서로는 맞지만, UTC로 찍힌 앱 로그 · 알림의 시각을 한국 시간 기계에 그대로 넣으면 9시간 어긋난다.
6. **사고 직전 위치까지 이어 붙이고 확인한다.** 지워진 행 수(binlog의 `### DELETE` 줄 수)와 되살린 행 수를 맞춘다. 외래 키 `ON DELETE CASCADE`로 같이 지워진 자식 행은 binlog에 남지 않는다([문서](https://dev.mysql.com/doc/refman/8.0/en/innodb-and-mysql-replication.html), 재지 않음). 자식 표도 새 서버에서 함께 확인한다.
7. **필요한 행만 옮긴다**(4절). 옮긴 뒤 운영 DB에서 행 수를 다시 센다. `--insert-ignore`는 겹치는 id를 **에러 없이** 건너뛰니, 기대한 수가 들어갔는지 수로 확인한다.
8. **사고 시각 이후를 맞춘다.** 0행이 된 `UPDATE` 같은, binlog에 없는 일을 앱 기록과 맞춰 본다(3-3).
9. **정리한다.** 새 서버 · 덤프 · binlog 사본에도 운영 데이터(개인정보)가 있다. 끝나면 지운다. 클라우드에서 띄운 새 인스턴스는 켜 둔 만큼 돈이 든다.

**막는 쪽에서** — `mysql --safe-updates`(또는 `SET sql_safe_updates = 1`)를 켜면 `WHERE`에 키 조건도 `LIMIT`도 없는 `UPDATE` · `DELETE`가 오류로 거부된다([문서](https://dev.mysql.com/doc/refman/8.0/en/mysql-tips.html#safe-updates), 재지 않음). 운영 DB에 손으로 붙는 접속에 켜 둔다.

---

## 8. 할 수 있다 · 물어볼 것

**할 수 있다** — 이 노트를 끝내면 손으로 할 수 있는 것. 명령과 확인할 출력은 runbook에 있다.

- [ ] `s1-scene.sh`를 돌린 뒤, **노트를 닫고** `full.sql`에서 binlog 위치를 찾는다. binlog를 글자로 풀어 `less`에서 `/### DELETE`로 찾고, 위로 올라가 사고 트랜잭션의 시작 위치 · GTID를, 아래로 내려가 끝 위치를 적는다. `s3-pitr.sh` 출력의 (나)와 맞춘다(3-2 · runbook 3-1 손으로 해 보기).
- [ ] 새 서버를 비우고 백업을 부은 뒤 `mysqlbinlog --start-position … --stop-position …` 두 번으로 사고 하나만 빼고 되살려, 주문 수가 정답 표와 같고 상태가 다른 주문이 5건인 것을 확인한다. 그 5건이 왜 생기는지 설명한다(3-3 · runbook 3-1 손으로 해 보기).
- [ ] `--stop-datetime`으로 멈춘 결과가 위치로 멈춘 결과보다 몇 건 모자란 것을 보이고, 시각은 찾는 데만 쓰는 이유를 말한다(3-4).
- [ ] 새 서버를 사고 직전까지만 되살리고, `--no-create-info --insert-ignore --where --set-gtid-purged=OFF`로 지워진 범위만 뽑아 운영 DB에 붓는다. `--no-create-info`를 빼면 덤프에 무엇이 들어가고, 부으면 사고 뒤 주문이 어떻게 되는지 말한다(4절 · runbook 4-1 손으로 해 보기).
- [ ] 백업 스크립트 한 줄(`mysqldump … | gzip > …`)을 보고 실패를 놓치는 곳 둘을 짚고 고친다(6-1).

<details>
<summary>마지막 항목의 고친 예</summary>

```bash
# 설명용 예시 (레포에 없음) — 잘리는 장면은 lab/s6-broken.sh · (나)
set -o pipefail
mysqldump --single-transaction --source-data=2 shop | gzip > shop.sql.gz \
  || { echo "백업 실패"; exit 1; }
zcat shop.sql.gz | tail -1 | grep -q '^-- Dump completed' \
  || { echo "백업 파일 끝이 없다"; exit 1; }
```

`pipefail`이 없으면 `mysqldump`가 죽어도 gzip의 0이 남는다. 끝 줄 확인은 종료 코드를 안 남기고 죽는 경우까지 잡는다. 실패하면 알림이 가게 이 두 줄을 cron 알림과 묶는다.

</details>

**PR · 운영 리뷰에서 물어볼 것** — 백업 · 운영 DB 작업을 리뷰할 때.

- [ ] 백업에 `--single-transaction`이 있나? 없으면 표 사이가 어긋나거나(`--skip-lock-tables`) 쓰기가 서고 때로 데드락이 난다(기본값) (2-2)
- [ ] `--source-data`(또는 GTID)로 binlog 위치가 남나? 없으면 시점 복구의 시작점을 모른다. 이때 잡는 짧은 전역 락과 겹치는 긴 쿼리는 없나? (2-2 · 3-1)
- [ ] binlog 보관 기간이 백업 주기보다 넉넉한가? binlog를 서버 밖에 복사하나? (5절 · 7절)
- [ ] 백업 스크립트가 종료 코드(`pipefail`)와 끝 줄을 확인하나? 실패하면 누가 알림을 받나? (6-1)
- [ ] 마지막 복원 연습은 언제였고 몇 분 걸렸나? 그 숫자가 RTO 안인가? (6-2)
- [ ] 운영 DB에서 손으로 `DELETE` · `UPDATE`를 칠 때, 먼저 같은 `WHERE`로 `SELECT COUNT(*)`를 보고 트랜잭션 안에서(`START TRANSACTION` → 행 수 확인 → `COMMIT`) 하나? 접속에 `--safe-updates`가 켜져 있나? (7절)
- [ ] 데이터 패치 · 마이그레이션 전에 바뀔 행을 떠 두나(`CREATE TABLE … AS SELECT`로 백업 표를 만들거나 스냅숏)? 그 백업 표는 언제 누가 지우나? (4절)

---

## 9. 핵심 정리 (복습용)

<details>
<summary>1절 답 맞춰 보기</summary>

| 1절 질문 (절) | 확인한 것 (회차는 절마다 다르다) |
| --- | --- |
| 1. 백업만 되살리면? (3-1) | **③ 백업을 뜬 순간까지.** 10,400건 중 10,082건(4회 10,079 ~ 10,085). 그 뒤의 주문과 상태 변경이 없다 |
| 2. 백업 뒤의 쓰기는? 완전히 같게? (3-3) | binlog에 있다. 사고 하나만 빼고 이어 붙이면 주문 수는 같지만, 사고 뒤 0행이 된 `UPDATE` 5건(4회 모두)은 돌아오지 않는다 |
| 3. 옵션 없이 뜨면? (2-2) | **③ 쓰기가 덤프 동안 선다**(4회 1.1 ~ 2.0초), 때로 앱 트랜잭션이 데드락(1213, 20번 중 0 ~ 6번). 락을 빼면 **② 상품 없는 주문 35 ~ 50건** |
| 4. 되살리는 시간은? (2-3) | **③ 훨씬 길다.** 100만 건 뜨기 1.7 ~ 6.8초, 되살리기 18.6 ~ 33.8초(3회) |
| 5. 잘렸거나 binlog가 빠지면 오류가? (5 · 6-1) | **안 날 수 있다.** 빠진 binlog를 건너 이어 붙여도, 문장 경계에서 잘린 덤프를 부어도 종료 코드 0(3회) |

</details>

```text
백업 = 그 순간의 사본       → 그 뒤는 binlog에 (위치 · GTID를 백업에 남긴다)
되살리기 = 새 서버에서      → 사고 직전까지 → 필요한 행만 운영으로
멈추는 기준 = 위치          → 시각은 찾는 데만 (같은 초가 잘린다)
있다 ≠ 되살릴 수 있다       → 종료 코드 · 끝 줄 · binlog 연속 · 복원 연습
```

## 지금은 건너뛰어도 되는 것

| 지금은 건너뛰어도 되는 것 | 언제 볼까 |
| --- | --- |
| 물리 백업 — Percona XtraBackup, MySQL Enterprise Backup, 디스크 스냅숏. 되살리기가 파일 복사라 빠르다 | 덤프 복원 시간이 RTO를 넘을 만큼 DB가 클 때 → [MySQL 문서 "Backup and Recovery Types"](https://dev.mysql.com/doc/refman/8.0/en/backup-types.html) |
| MySQL Shell 덤프(`util.dumpInstance` · `util.loadDump`) — 병렬로 뜨고 붓는다. `mysql:8.0` 이미지에 `mysqlsh`가 이미 들어 있다. `mysqlpump`는 8.0.34부터 deprecated | 큰 DB를 `mysqldump`보다 빨리 옮기거나 되살려야 할 때 |
| Clone 플러그인 — 살아 있는 서버를 통째로 복사해 새 서버를 만든다 | 레플리카를 새로 만들거나 큰 DB를 통째로 옮길 때 |
| 지연 레플리카(`SOURCE_DELAY`) — 일부러 몇 시간 늦게 따라오는 레플리카. 사고를 따라 하기 전에 멈추면 백업 없이 되돌린다 | "지운 지 10분"을 자주 겪어 RTO를 줄이고 싶을 때 → [복제 지연 노트 5-5 `SOURCE_DELAY`는 N초가 아니라 N+1초였다](../replication/concept.md#5-5-source_delay는-n초가-아니라-n1초였다) |
| flashback — binlog의 before image(3-2)로 `DELETE`를 `INSERT`로 뒤집어 운영 DB에서 바로 되돌리기(MariaDB `mysqlbinlog --flashback`, binlog를 읽는 오픈소스 도구). 보통 ROW 형식 + `binlog_row_image=FULL`을 요구한다 | 백업 없이 운영 DB에서 바로 되돌려야 할 때 |
| 외래 키 `CASCADE`와 binlog — 자식 표의 연쇄 삭제는 InnoDB 안에서 일어나 binlog에 남지 않는다 | 지운 표에 `ON DELETE CASCADE` 자식이 있을 때 → [MySQL 문서 "InnoDB and MySQL Replication"](https://dev.mysql.com/doc/refman/8.0/en/innodb-and-mysql-replication.html) |
| binlog 서버 · binlog를 객체 저장소로 계속 복사하기(`--read-from-remote-server --raw --stop-never`) · binlog를 읽어 다른 시스템으로 옮기는 [CDC](../basics/glossary.md#두-번-쓰기--중복) | RPO를 분 단위로 줄여야 할 때 |
| 백업 암호화 · 다른 지역에 사본 두기 · 보관 정책 | 백업에 개인정보가 있거나 지역 장애까지 대비해야 할 때 |
| 큰 DB의 병렬 덤프 · 표 단위 덤프 · `--quick`과 메모리 | 덤프 시간이 백업 창을 넘을 때 → [mysqldump 문서 "Performance and Scalability Considerations"](https://dev.mysql.com/doc/refman/8.0/en/mysqldump.html#mysqldump-performance) |

## 이 노트가 확인하지 못한 것

- **`--source-data`의 전역 락이 긴 쿼리 뒤에서 쓰기를 세우는 시간**(2-2). 문서로만 확인했다. (긴 `SELECT SLEEP(10)`을 띄워 둔 채 덤프하고, 그동안 쓰기의 응답 시간 재기)
- **데드락이 언제 일어나나**(2-2 · runbook 2-1 쓰는 중에 뜨기 · 2-2 기본값 덤프와 데드락). 같은 쓰기 부하로도 1만 건 · 매번 새로 켠 부하 · 2초 뒤에는 났고, 100만 건 · 이미 돌던 부하 · 3초 뒤에는 61번 동안 0번이었다. 무엇이 갈랐는지는 가르지 못했다.
- **덤프가 없을 때 쓰기 부하의 가장 긴 멈춤**(2-2). 대조를 재지 않아, (나) · (다)의 0.04 ~ 0.31초 중 얼마가 덤프 탓인지 모른다.
- **되살리는 시간이 회차마다 두 배 가까이 흔들린 이유**(2-3). 같은 Docker에서 다른 실험이 함께 돌았다. (다른 컨테이너를 모두 내리고 다시 재기)
- **binlog 실행 시간.** 이 노트의 binlog는 몇백 KB라 금방 끝났다. 하루치 binlog(수 GB)는 재지 않았다.
- **`sql_safe_updates`의 오류 · 8.4의 덤프 주석 · RDS 복구**는 문서로만 확인했다. 물리 백업과의 복원 시간 비교는 도구를 받지 않아 못 했다.

---

## 더 보기

- [runbook.md](runbook.md) — 실험 순서와 전체 출력
- 실험 장치: [docker-compose.yml](docker-compose.yml) · [Dockerfile](Dockerfile) · [lab/](lab/)
- 이전: [기초 13 5-3 복제는 백업이 아니다](../basics/13-scale.md#5-3-실험--복제는-백업이-아니다) · 관련: [복제 지연](../replication/concept.md) · [내구성](../durability/concept.md) · [커밋](../commit/concept.md) · [DDL](../ddl/concept.md)
