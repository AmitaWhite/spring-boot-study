# 백업과 시점 복구 — 지운 지 10분 된 데이터를 되살리기

백업은 새벽 3시에 돈다. 오후 2시 50분, 누군가 운영 DB에서 `DELETE FROM orders WHERE status = 'CANCELLED'`를 치려다 `WHERE`를 빠뜨렸다. 주문이 전부 지워졌고, 그 뒤에도 주문은 계속 들어온다.
새벽 백업을 되살리면 끝일까? 새벽 3시부터 오후 2시 50분까지 들어온 주문, 사고 뒤에 들어온 주문은 어디서 오나?

[기초 13 5-3](../basics/13-scale.md#5-3-실험--복제는-백업이-아니다)은 "복제는 백업이 아니다"와, `mysqldump`로 뜬 백업을 되살리는 장면까지 보였다. 이 노트는 그다음을 MySQL 한 대로 직접 해 본다.

- 백업만 되살리면 무엇을 잃나. 쓰기가 들어오는 중에 뜬 백업은 표끼리 맞나
- 백업 뒤의 쓰기는 어디에 남아 있고, 사고 하나만 빼고 다시 실행할 수 있나 — **시점 복구**
- 되살린 것을 **어디에** 붓나. 운영 DB에 바로? 새 서버에?
- binlog가 지워졌거나 백업 파일이 잘렸다면 — "백업이 있다"와 "되살릴 수 있다"는 어떻게 다른가

1년 차의 목표는 하나다. `WHERE` 없는 `DELETE`를 쳤을 때 **무엇을 묻고, 무엇으로, 어디에 되살리나**를 손으로 한 번 해 본 적이 있는 것.

> **먼저 읽으면 좋은 것**
>
> - [기초 13 5-3 "복제는 백업이 아니다"](../basics/13-scale.md#5-3-실험--복제는-백업이-아니다) **(가장 중요)** — `mysqldump`, `--set-gtid-purged`, 덤프를 운영 원본에 바로 붓지 않는 이유. 이 노트는 다시 설명하지 않는다
> - [복제 지연 2-2](../replication/concept.md#2-2-한-줄이-건너가는-길) — binlog가 무엇이고 GTID가 무엇인지
> - (막히면) [트랜잭션 노트 5절 MVCC](../transactions/concept.md#5-db는-어떻게-떼어-놓나--mvcc와-락) · [DDL 노트 3절 메타데이터 락](../ddl/concept.md#3-006초짜리-alter가-서비스를-20초-세운다--메타데이터-락-대기열) · [기초 09 3절 디스크가 꽉 차면](../basics/09-files-disk.md#3-디스크가-꽉-차면) · [용어집](../basics/glossary.md)

> 측정: MacBook Pro 2018(Intel i5-8259U, RAM 8GB) · macOS 15 · Docker(OrbStack) · MySQL 8.0.46(기본 설정에 GTID만 켬: binlog 켜짐, ROW 형식, `sync_binlog=1`), 2026-12-26. 실험마다 **세 번** 돌렸다(1 · 3 · 4절의 무대는 네 번). 회차마다 다른 값은 범위로, 나머지는 매번 같았다. 같은 Docker에서 다른 실험이 함께 돌아 시간 값은 흔들린다. 모양과 비율을 본다.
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

무대는 주문 표 `orders`와 주문 상품 표 `order_items`다. 처음 주문 10,000건이 있고, 쓰기 부하가 주문을 한 건씩(0.07초쯤에 한 건) 400건 넣는다. 짝수 번째마다 10건 전 주문을 결제(`PAID`)로 바꾼다. 하루를 몇십 초로 줄였다.

```text
쓰기 부하  ─────────────────────────────────────────────▶ (주문 10001 ~ 10400)
             ▲ 5초 뒤                ▲ 다시 8초 뒤
             새벽 백업(mysqldump)    사고: DELETE FROM orders  (WHERE 빠짐)
```

```bash
bash docs/notes/backup/lab/s1-scene.sh
```

**예측** — 답을 적은 다음 읽는다.

1. 새벽 백업 파일 하나만 새 서버에 되살린다. 주문 10,400건 중 몇 건이 돌아올까? (가) 10,400건 전부 (나) 사고 직전까지 (다) 백업을 뜬 순간까지
2. 백업 뒤의 쓰기는 어디에 남아 있을까? 그것을 이어 붙여 "사고가 없었던 세상"과 **완전히** 같게 만들 수 있을까?
3. 쓰기가 들어오는 중에 아무 옵션 없이 `mysqldump`로 뜨면 무슨 일이 생길까? (가) 아무 일 없다 (나) 표끼리 어긋난다 (다) 앱의 쓰기가 멈춘다
4. 백업 시간이 2초라면 되살리는 시간은? (가) 2초쯤 (나) 그보다 짧다 (다) 그보다 훨씬 길다
5. binlog를 30일 보관한다. 백업 파일이 잘렸거나, 백업 이후 binlog 파일 하나가 없으면 되살릴 때 오류가 날까?

1번의 답은 3-1에서, 나머지는 각 절에서 맞춰 본다. 답을 모은 표는 [9절](#9-핵심-정리-복습용)에 있다.

---

## 2. 백업의 종류 — 그리고 쓰는 중에 뜨면

### 2-1. 무엇을 복사하나, 얼마나 복사하나

| 나누는 기준 | 종류 | 무엇 | 예 |
| --- | --- | --- | --- |
| 무엇을 | **논리 백업**(logical) | 데이터를 SQL 문(`CREATE TABLE` · `INSERT`)이나 텍스트로 뽑는다. 서버에 질의해서 만든다 | `mysqldump`, MySQL Shell 덤프 |
| | **물리 백업**(physical) | 데이터 파일 자체를 복사한다 | 디스크 스냅숏, Percona XtraBackup, MySQL Enterprise Backup |
| 얼마나 | **전체 백업**(full) | 그 시점의 데이터 전부 | 새벽 덤프 |
| | **증분**(incremental) | 그 뒤의 변경분만. MySQL에서는 **binlog**가 그 변경분이다 | binlog 파일들 |

[MySQL 문서 "Backup and Recovery Types"](https://dev.mysql.com/doc/refman/8.0/en/backup-types.html)가 이렇게 나누고, 논리 백업은 물리보다 느리지만 다른 버전 · 다른 기계로 옮기기 쉽다고 적는다. 이 노트는 논리 백업(`mysqldump`) + binlog만 쓴다. 물리 백업 도구는 받지 않았다([건너뛰기 표](#지금은-건너뛰어도-되는-것)). `mysqlpump`는 8.0.34부터 deprecated다([문서](https://dev.mysql.com/doc/refman/8.0/en/mysqlpump.html)).

**전체 백업 + 그 뒤의 binlog**가 있으면 백업 시점 이후의 아무 순간으로 돌아갈 수 있다. 이것이 **시점 복구**(PITR, point-in-time recovery)이고, 3절에서 한다.

### 2-2. 쓰기가 들어오는 중에 뜨면

`mysqldump`는 표를 **하나씩 차례로** 읽는다(이름 순서라 `order_items` → `orders`). 그 사이에도 주문이 들어온다면? 주문 · 주문 상품 각 100만 건에, 주문 + 상품을 한 트랜잭션으로 쉬지 않고 넣는 부하를 켜 두고 세 가지로 떠 본다.

| | 옵션 | 하는 일 |
| --- | --- | --- |
| (가) | 없음(기본값) | 기본으로 켜진 `--opt` 안의 `--lock-tables`. DB 하나의 표 전부에 읽기 락을 걸고 뜬다 |
| (나) | `--skip-lock-tables` | 락 없이 표마다 그냥 읽는다 |
| (다) | `--single-transaction` | `BEGIN` 하나 안에서 뜬다. InnoDB의 MVCC 스냅숏이라 락 없이 한 시점이다 |

**예측** — 셋 각각에서 (1) 되살린 백업에 "상품 없는 주문"이 생길까? (2) 덤프하는 동안 앱의 쓰기는 멈출까?

```bash
bash docs/notes/backup/lab/s2-consistency.sh
bash docs/notes/backup/lab/s2-deadlock.sh
```

<details>
<summary>결과 (100만 건, 덤프 2초 안팎)</summary>

```text
                        (가) 기본값     (나) 락 없이    (다) single-transaction
쓰기가 가장 오래 멈춤   1.14 ~ 2.01초   0.04 ~ 0.31초   0.13 ~ 0.23초
되살린 상품 없는 주문   0건             35 ~ 50건       0건
```

(4회. 덤프 한 번에 1.2 ~ 2.1초. 회차별 출력은 runbook 2-1.)

- **(나)는 표 사이가 어긋났다.** `order_items`를 다 읽은 뒤 `orders`를 읽는 사이에 들어온 주문 35 ~ 50건은 주문만 있고 상품이 없다. 오류는 없다. 되살린 뒤에야 알 수 있다.
- **(가)는 맞지만 쓰기가 덤프 시간만큼 섰다.** 그리고 하나 더 있다. 주문 트랜잭션이 `orders`를 잡은 채 `order_items`를 기다리고, 덤프의 `LOCK TABLES`가 `order_items`를 잡은 채 `orders`를 기다리면 **메타데이터 락 데드락**이다. 쓰기 부하를 켜 두고 기본값으로 20번씩 떠 보니(`s2-deadlock.sh`) 세 번 모두 20번 중 3번, 쓰기 부하 쪽 트랜잭션이 `ERROR 1213 (Deadlock found …)`으로 실패했다. 백업이 앱 요청을 실패시킨다([DDL 노트 3절](../ddl/concept.md#3-006초짜리-alter가-서비스를-20초-세운다--메타데이터-락-대기열)의 메타데이터 락과 같은 줄).
- **(다)만 맞고 쓰기도 안 막았다.** 트랜잭션 하나의 스냅숏으로 읽으니 덤프가 끝날 때까지 들어온 주문은 아예 안 보인다([트랜잭션 노트 5절](../transactions/concept.md#5-db는-어떻게-떼어-놓나--mvcc와-락)).

`--single-transaction`의 조건([mysqldump 문서](https://dev.mysql.com/doc/refman/8.0/en/mysqldump.html#option_mysqldump_single-transaction)): InnoDB 표에만 일관된다. 덤프 도중 다른 연결이 `ALTER` · `DROP` · `RENAME` · `TRUNCATE TABLE`을 하면 안 된다. 백업 시간에 배치성 DDL을 겹치지 않는다.

</details>

### 2-3. 뜨는 시간과 되살리는 시간

쓰기 없이 주문 수만 바꿔 `--single-transaction`으로 뜨고, 새 서버에 붓는다. 3회.

```bash
bash docs/notes/backup/lab/s2-size.sh 100000
bash docs/notes/backup/lab/s2-size.sh 1000000
```

<details>
<summary>결과</summary>

| 주문 · 상품 각 | 덤프 파일 | 뜨는 시간 | 되살리는 시간 |
| --- | --- | --- | --- |
| 10만 건 | 7MB | 0.12 ~ 0.81초 | 2.7 ~ 8.1초 |
| 100만 건 | 66MB | 1.7 ~ 6.8초 | 18.6 ~ 33.8초 |

**되살리는 데 5 ~ 20배 걸렸다.** 뜨기는 읽어서 글자로 쓰는 일이고, 되살리기는 `INSERT`를 다시 실행해 인덱스를 다시 만들고 redo · binlog에 쓰는 일이다. [mysqldump 문서](https://dev.mysql.com/doc/refman/8.0/en/mysqldump.html#mysqldump-performance)도 되살리기가 "매우 느릴 수 있다"고, 큰 데이터에는 빠르거나 확장되는 방법이 아니라고 적는다. 100만 건에 30초면 1억 건은 단순 계산으로 한 시간이 넘는다. 이 시간이 6-2의 RTO다.

</details>

---

## 3. 시점 복구 — 백업 + binlog

1절의 무대(`s1-scene.sh`)를 띄운 상태에서 이어 한다. 새 서버(`backup-lab-restore`)를 따로 띄워 거기에 되살린다. 스크립트 하나가 3절의 (가) ~ (바)를 차례로 한다.

```bash
bash docs/notes/backup/lab/s3-pitr.sh
```

### 3-1. 백업 파일에 적힌 "어디서부터"

`--source-data=2`(8.0.26 전에는 `--master-data`)를 주면 덤프가 **뜬 순간의 binlog 위치**를 주석으로 남긴다. GTID를 켠 서버면 기본값(`--set-gtid-purged=AUTO`)이 그 순간까지의 GTID 집합도 남긴다.

```bash
mysqldump -uroot --single-transaction --source-data=2 shop orders order_items \
  > /backup/full.sql
```

```text
SET @@GLOBAL.GTID_PURGED=/*!80000 '+'*/ 'fc2836da-…:1-…';
-- CHANGE MASTER TO MASTER_LOG_FILE='binlog.000003', MASTER_LOG_POS=49500;
```

- **binlog 위치**는 "파일 이름 + 그 파일 안의 바이트 위치"다. 이 백업에는 `binlog.000003`의 49500번째 바이트까지가 들어 있다. 이어 붙일 곳은 그다음이다.
- 옵션 이름은 8.0.26에 바뀌었지만 8.0.46이 쓰는 주석은 여전히 `CHANGE MASTER TO`였다.
- 표 몇 개만 뜨면 경고가 하나 나온다. "GTID 집합은 뺀 표의 트랜잭션까지 포함한다"는 뜻이다. 되살린 서버를 레플리카로 쓸 게 아니면 신경 쓰지 않아도 된다.

**1번 답** — 백업만 되살리면:

```text
== (가) 백업 파일만 되살리면
  주문 10082건 / 정답 10400건
  정답에 있는데 없는 주문 318건
  있는데 상태가 다른 주문 5건 (id 10074,10076,10078,10080,10082)
```

"정답"은 쓰기 부하의 규칙으로 계산해 만든 표 `answer.orders`다(사고가 없었다면 있어야 할 주문). **(다) 백업을 뜬 순간까지**다. 덤프가 끝났을 때(운영 10,090건)가 아니라 **시작한 순간의 스냅숏**(10,082건)이다. 그 뒤의 주문 318건과, 그 뒤에 결제로 바뀐 5건의 상태가 없다.

### 3-2. 사고 이벤트 찾기

binlog는 그냥 읽으면 바이너리다. `mysqlbinlog`로 글자로 풀고, ROW 형식의 행 이벤트를 `--base64-output=decode-rows -v`로 SQL처럼 보이게 한다(`-vv`는 열 타입 주석까지).

```bash
mysqlbinlog --base64-output=decode-rows -v /var/lib/mysql/binlog.000003 \
  | grep -n 'DELETE FROM `shop`.`orders`' | head -3
```

사고 트랜잭션은 `-vv`로 풀면 이렇게 생겼다(사이의 이벤트 줄을 빼고, 긴 줄은 `...`로 줄였다).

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
###   @4='PAID' /* VARSTRING(40) meta=40 nullable=0 is_null= ...
###   @5='2026-12-26 17:40:33.417' /* DATETIME(3) meta=3 ...
### DELETE FROM `shop`.`orders`
...                                        (### DELETE 10,222번)
COMMIT/*!*/;
# at 439637                                ← 사고 다음 트랜잭션의 위치
```

- `DELETE FROM orders` 한 문장이 binlog에서는 **지운 행 하나하나**다(ROW 형식). 10,222행이 302,867바이트, 한 행에 약 30바이트였다.
- `@1 ~ @5`는 지우기 **전** 값이다. 이것을 **before image**라고 한다. `binlog_row_image`가 기본값 `FULL`이라 모든 열이 남는다. 4절 끝의 flashback이 이것을 쓴다.
- 찾을 것은 셋이다. 사고 트랜잭션이 **시작하는 위치**(136770), **끝난 뒤 위치**(439637), **GTID**(`…:353`). 스크립트는 이것을 awk로 뽑는다(runbook 3절).

### 3-3. 위치로 이어 붙이기 — 사고 하나만 빼고

```bash
# ① 백업 위치 ~ 사고 직전
mysqlbinlog --start-position=49500 --stop-position=136770 binlog.000003 \
  | mysql -h restore -uroot
# ② 사고 직후 ~ 끝
mysqlbinlog --start-position=439637 binlog.000003 | mysql -h restore -uroot
```

`--stop-position=N`은 "시작 위치가 N 이상인 첫 이벤트에서 멈춘다"는 뜻이다([mysqlbinlog 문서](https://dev.mysql.com/doc/refman/8.0/en/mysqlbinlog.html#option_mysqlbinlog_stop-position)). 사고 트랜잭션은 그 자리에서 시작하므로 빠진다.

**예측 2의 뒷부분** — 사고 하나만 빼고 다 다시 실행했다. 정답 표와 완전히 같을까?

<details>
<summary>결과</summary>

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

### 3-4. GTID로, 시각으로 — 그리고 GTID를 떼면

같은 일을 다른 기준으로 해 본다. 매번 새 서버를 비우고 백업부터 다시 붓는다.

```bash
# (라) 파일 처음부터, 사고 GTID만 빼고
mysqlbinlog --exclude-gtids='fc2836da-…:353' binlog.000003 | mysql -h restore …
# (마) 시각으로 멈추기 — 사고가 일어난 초
mysqlbinlog --start-position=49500 --stop-datetime='2026-12-26 17:40:47' …
# (바) (라)와 같되 GTID를 떼고
mysqlbinlog --skip-gtids --exclude-gtids='…:353' binlog.000003 | mysql …
```

**예측** — (라)는 백업에 이미 든 트랜잭션까지 파일 처음부터 다시 붓는다. 괜찮을까? (마)는 (다)의 "사고 직전까지 10,222건"과 같을까?

<details>
<summary>결과</summary>

```text
== (라) GTID 로: binlog.000003 을 파일 처음부터, 사고 GTID 만 빼고
  주문 10400건 / 정답 10400건        (상태가 다른 주문 5건 — (다)와 같다)
== (마) 시각으로: --stop-datetime='2026-12-26 17:40:47' (사고가 일어난 초)
  부은 뒤 주문 10206건 (위치로 멈춘 (다)는 10222건)
== (바) 같은 일을 GTID 를 떼고(--skip-gtids) 하면
  ERROR 1062 (23000) at line 37: Duplicate entry '10001' for key 'orders.PRI
  mysql 종료 코드 1
  주문 10082건
```

- **(라)는 (다)와 같은 결과다.** 백업이 남긴 `GTID_PURGED` 덕에 새 서버는 "이 GTID들은 이미 했다"를 안다. 이미 한 GTID의 트랜잭션은 **조용히 건너뛴다**. 그래서 시작 위치를 정확히 몰라도 된다.
- **(바)는 GTID를 떼자 그 안전장치가 사라졌다.** 백업에 이미 든 주문 10001을 다시 넣다가 1062로 멈췄다. `mysql`은 첫 오류에서 멈추므로 뒤의 쓰기도 하나도 안 들어갔다. GTID를 끈 서버라면 시작 위치를 틀리는 순간 이렇게 된다.
- **(마)는 16건(4회 2 ~ 17건) 모자랐다.** `--stop-datetime`은 "시각이 그 값 **이상**인 첫 이벤트에서 멈춘다"이고 binlog 시각은 **초 단위**다. 사고와 같은 초의 앞부분에 커밋된 주문까지 잘렸다. [MySQL 문서](https://dev.mysql.com/doc/refman/8.0/en/point-in-time-recovery-positions.html)도 시각 범위로 멈추면 이벤트를 놓칠 위험이 더 크다며 **시각은 사고를 찾는 데만 쓰고, 멈추는 것은 위치로** 하라고 한다.

</details>

---

## 4. 어디에 되살리나 — 새 서버에서 필요한 행만

운영 DB에 백업을 바로 붓지 않는 이유는 [기초 13 5-3](../basics/13-scale.md#5-3-실험--복제는-백업이-아니다)에 있다(덤프의 `DROP TABLE`이 사고 뒤에 들어온 행까지 덮는다). 이 노트의 순서는 이렇다.

1. **새 서버**에 백업을 붓고 binlog를 **사고 직전까지만** 이어 붙인다(3-3의 ①).
2. 거기서 **지워진 행만** 뽑는다. 운영 DB에는 사고 뒤에 들어온 주문이 살아 있으니 그대로 둔다.
3. 운영 DB에 넣는다.

```bash
bash docs/notes/backup/lab/s4-move.sh     # s1-scene.sh 다음에
```

MySQL은 서버를 건너는 `INSERT … SELECT`가 없다. 새 서버에서 **표 일부만** 덤프해 운영 DB에 붓는다.

```bash
mysqldump -uroot --set-gtid-purged=OFF --no-create-info --insert-ignore \
  --where='id <= 10222' shop orders > /backup/move.sql
```

| 옵션 | 왜 |
| --- | --- |
| `--no-create-info` | `DROP TABLE` · `CREATE TABLE`을 빼고 `INSERT`만. 빼먹으면 운영 표가 통째로 바뀐다 |
| `--insert-ignore` | 이미 있는 id는 건너뛴다(`INSERT IGNORE`) |
| `--where` | 지워진 범위만 |
| `--set-gtid-purged=OFF` | GTID 줄을 뺀다. 넣으면 운영 DB에서 `ERROR 3546`([기초 13 5-3](../basics/13-scale.md#5-3-실험--복제는-백업이-아니다)) |

**예측** — 이렇게 옮기면 운영 DB의 주문은 정답과 같아질까?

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

주문 수는 정답과 같다. 상태가 다른 5건은 3-3의 그 주문이다. 운영 DB에 직접 옮겨도, 사고 뒤 0행이 된 `UPDATE`는 돌아오지 않는다. 옮긴 다음 할 일은 "사고 시각 ~ 복구 시각 사이에 이 주문들에 무슨 일이 있었어야 하나"를 앱 쪽에서 맞추는 것이다.

</details>

**flashback 방식** — binlog의 `DELETE` 이벤트에는 before image(3-2의 `@1 ~ @5`)가 있다. 이것을 `INSERT`로 뒤집어 운영 DB에 바로 실행하면 백업 없이도 지운 행을 되돌릴 수 있다. MariaDB의 `mysqlbinlog --flashback`이나 binlog를 읽는 오픈소스 도구들이 이 원리다. before image가 온전해야 하니 이런 도구들은 ROW 형식 + `binlog_row_image=FULL`을 요구한다. 이 노트는 도구를 받지 않았다.

---

## 5. binlog가 없으면 — 보관 기간

시점 복구는 **백업 위치부터 사고까지 binlog가 하나도 빠짐없이** 있어야 한다. binlog는 얼마나 남아 있나?

```bash
bash docs/notes/backup/lab/s5-binlog.sh
```

```text
== (가) 8.0 기본값
expire_s: 2592000          ← binlog_expire_logs_seconds = 30일
auto_purge: 1              ← binlog_expire_logs_auto_purge (8.0.29~)
max_size: 1073741824       ← max_binlog_size 1GB 마다 새 파일
sync_binlog: 1
format: ROW
row_image: FULL
```

8.0의 기본은 **30일이 지난 binlog 파일을 저절로 지운다**([문서](https://dev.mysql.com/doc/refman/8.0/en/replication-options-binary-log.html#sysvar_binlog_expire_logs_seconds)). 파일은 1GB가 차거나, 서버가 다시 뜨거나, `FLUSH BINARY LOGS` 때 다음 번호로 넘어간다. 손으로 지우는 명령은 `PURGE BINARY LOGS TO '파일'`이다.

실험은 백업 → 사흘 동안 하루 100건씩 주문 → 날마다 binlog를 넘긴 뒤, 백업 위치가 든 파일과 그다음 파일이 보관 기간이 지나 지워졌다고 치고 `PURGE` 한다.

**예측** — (1) 백업 위치부터 이어 붙이려 하면? (2) 그래도 남은 binlog만 새 서버에 이어 붙이면 오류가 날까?

<details>
<summary>결과</summary>

```text
== (다) 백업 위치부터 이어 붙이려 하면
mysqlbinlog: File '/var/lib/mysql/binlog.000002' not found (OS errno 2 - No
ERROR: Could not open log file
  mysqlbinlog 종료 코드 1
  백업에 적힌 GTID  = …:1-24
  gtid_purged   = …5a:1-314
== (라) 그래도 남은 binlog 만 새 서버에 이어 붙이면
  mysql 종료 코드 0
  되살린 주문 10100건 (운영 DB 는 10300건)
  날마다 들어온 주문: 3일째 100건
```

(1)은 파일이 없다고 바로 멈춘다. **(2)가 무섭다.** 오류 없이(종료 코드 0) 3일째 주문만 들어가고, 1 · 2일째 200건은 **조용히 빠졌다**. 새 주문은 기존 행과 부딪치지 않으니 아무도 막지 않는다.

알아보는 법: 원본의 `gtid_purged`(binlog에서 이미 지워진 GTID)에 **백업에 적힌 GTID 집합에 없는 번호**가 들어 있으면(여기서는 25 ~ 314) 이어 붙일 binlog가 끊긴 것이다. GTID가 없으면 `SHOW BINARY LOGS`에 백업의 `MASTER_LOG_FILE`이 아직 있는지 본다.

</details>

그래서 binlog 보관은 백업 주기와 같이 정한다.

- 보관 기간 ≥ **백업 주기 + 되살릴 수 있어야 하는 기간**. 주 1회 백업에 binlog 3일이면 사흘 넘게 지난 백업에서는 이어 붙일 수 없다.
- binlog는 DB 서버의 디스크를 먹는다. 디스크가 차서 보관 기간을 줄이는 일이 흔하다([기초 09 3절](../basics/09-files-disk.md#3-디스크가-꽉-차면)). 3-2의 사고 하나(1만 행 삭제)가 300KB였으니 1억 행 대량 작업이면 GB 단위다. 줄이기 전에 binlog를 **서버 밖으로 복사해 두는지**부터 본다.
- `sync_binlog=1`(기본)이 커밋마다 binlog를 디스크에 내린다. 서버가 죽어도 커밋된 것은 binlog에 있다는 약속이다([내구성 노트 9-3](../durability/concept.md#9-3-실측--mysql)).

---

## 6. 백업이 있다 ≠ 되살릴 수 있다

### 6-1. 잘린 백업

"새벽 백업이 매일 돌고 있다"는 cron 로그는 백업 파일이 **온전하다**는 뜻이 아니다. 100만 건(덤프 66MB)으로 두 장면을 만든다. 8MB짜리 작은 디스크에 덤프하기, gzip으로 줄이며 뜨다가 1초 만에 죽이기(`timeout 1`).

```bash
bash docs/notes/backup/lab/s6-broken.sh
```

**예측** — (1) `mysqldump … | gzip > 파일` 중 `mysqldump`가 죽으면 그 줄의 종료 코드는? (2) 잘린 gz 파일을 `gzip -t`로 검사하면? (3) 잘린 덤프를 부으면 `mysql`이 오류를 낼까?

<details>
<summary>결과 (2회차. 나머지 두 번도 모양이 같았다)</summary>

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
2. **정상이다.** gzip은 받은 만큼을 온전히 압축했을 뿐이다. 압축 파일이 깨지지 않은 것과 덤프가 끝까지 쓰인 것은 다르다.
3. **문장 중간에서 잘리면 오류(1064)지만, 이미 들어간 것은 남는다.** `order_items`는 다 들어갔고 `orders`는 들어가다 멈췄다(3회 29만 ~ 79만 건, 죽은 순간에 따라 다르다). 문장 경계에서 잘리면 (라)처럼 **오류도 없다**(3회 모두 98만 5,422건, 종료 코드 0).

온전한 덤프는 마지막 줄이 `-- Dump completed on …`이다(`--comments`가 기본으로 켜져 있을 때, [문서](https://dev.mysql.com/doc/refman/8.0/en/mysqldump.html#option_mysqldump_dump-date)). 백업 스크립트는 종료 코드(`pipefail`)와 이 끝 줄을 둘 다 본다. 그래도 "되살려지는가"는 **되살려 봐야** 안다.

</details>

### 6-2. 복원 연습과 두 가지 목표 — RPO · RTO

백업은 정기적으로 **새 서버에 실제로 되살려 본다**(복원 연습). 그때 두 숫자를 잰다.

| 용어 | 풀어 쓰면 | 이 노트에서 |
| --- | --- | --- |
| **RPO**(Recovery Point Objective, 복구 시점 목표) | 사고가 나면 **얼마만큼의 데이터를 잃어도 되나**. 시간으로 말한다 | 덤프만: 백업 주기만큼(하루). 덤프 + binlog: binlog를 서버 밖에 둔 곳까지 |
| **RTO**(Recovery Time Objective, 복구 시간 목표) | 사고가 나서 **다시 쓸 수 있게 되기까지 얼마나 걸려도 되나** | 새 서버 띄우기 + 덤프 붓기(100만 건 19 ~ 34초) + binlog 실행 + 확인 + 옮기기 |

RTO는 연습해 보기 전에는 모른다. 2-3처럼 되살리기는 뜨기보다 훨씬 오래 걸리고, 사고 당일에는 위치 찾기 · 확인 · 옮기기가 더해진다.

**클라우드 관리형 DB** — AWS RDS는 자동 백업을 0 ~ 35일 보관하고(0이면 끔, 콘솔로 만들면 기본 7일, API · CLI는 1일), 트랜잭션 로그를 5분마다 S3에 올려 그 범위 안의 시점으로 복구한다. 시점 복구는 원본을 고치지 않고 **새 DB 인스턴스**를 만든다([자동 백업 보관](https://docs.aws.amazon.com/AmazonRDS/latest/UserGuide/USER_WorkingWithAutomatedBackups.BackupRetention.html) · [시점 복구](https://docs.aws.amazon.com/AmazonRDS/latest/UserGuide/USER_PIT.html)). 4절의 "새 서버에 되살려 필요한 행만 옮기기"가 그대로 남는다.

---

## 7. "지웠다!" 직후 할 일

순서가 중요하다. 3 ~ 5절에서 한 것을 사고 당일의 순서로 놓았다.

1. **멈추고 알린다.** 혼자 고치려 들지 않는다. 같은 명령을 다시 치지 않는다.
2. **쓰기를 멈출지 정한다.** 멈추면 3-3의 "사고 뒤 쓰기가 사고를 보고 한 일"이 더 쌓이지 않는다. 대신 서비스가 선다. 정하는 사람은 따로 있다.
3. **binlog를 지킨다.** `SHOW BINARY LOGS`로 백업 위치부터 지금까지 파일이 다 있는지 보고, 서버 밖으로 복사한다. 보관 기간이 곧 끝나는 파일이 있으면 그것부터(5절).
4. **사고 이벤트를 찾는다.** 대략의 시각으로 binlog를 좁히고 `mysqlbinlog --base64-output=decode-rows -v`로 사고 트랜잭션의 시작 위치 · 끝 위치 · GTID를 적는다(3-2).
5. **새 서버에 되살린다.** 마지막 온전한 백업(끝 줄 확인, 6-1) → 사고 직전 위치까지 binlog(3-3 ①). 운영 DB에 바로 붓지 않는다.
6. **확인한다.** 지워진 행 수(binlog의 `### DELETE` 줄 수)와 되살린 행 수를 맞춘다.
7. **필요한 행만 옮긴다.** `--no-create-info --insert-ignore --where --set-gtid-purged=OFF`(4절).
8. **사고 시각 이후를 맞춘다.** 0행이 된 `UPDATE` 같은, binlog에 없는 일을 앱 기록과 맞춰 본다(3-3).

---

## 8. 할 수 있다 · 물어볼 것

**할 수 있다** — 이 노트를 끝내면 손으로 할 수 있는 것. 명령과 확인할 출력은 runbook에 있다.

- [ ] `s1-scene.sh`를 돌린 뒤, **노트를 닫고** `full.sql`에서 binlog 위치를 찾아 `mysqlbinlog --base64-output=decode-rows -v`로 사고 트랜잭션의 시작 위치 · 끝 위치 · GTID를 손으로 적는다. 스크립트 (나)의 값과 맞춘다(3-2 · runbook 3절).
- [ ] 새 서버를 비우고 백업을 부은 뒤 `mysqlbinlog --start-position … --stop-position …` 두 번으로 사고 하나만 빼고 되살려, 주문 수가 정답 표와 같고 상태가 다른 주문이 5건 안팎인 것을 확인한다. 그 5건이 왜 생기는지 설명한다(3-3 · runbook 3절).
- [ ] `--stop-datetime`으로 멈춘 결과가 위치로 멈춘 결과보다 몇 건 모자란 것을 보이고, 시각은 찾는 데만 쓰는 이유를 말한다(3-4).
- [ ] 새 서버에서 `--no-create-info --insert-ignore --where --set-gtid-purged=OFF`로 지워진 범위만 뽑아 운영 DB에 붓고, 옵션 하나하나를 빼면 무슨 일이 생기는지 말한다(4절 · runbook 4절).
- [ ] 백업 스크립트 한 줄(`mysqldump … | gzip > …`)을 보고 실패를 놓치는 곳 둘(`pipefail` · `-- Dump completed` 끝 줄)을 짚고 고친다(6-1).

**PR · 운영 리뷰에서 물어볼 것** — 백업 · 운영 DB 작업을 리뷰할 때.

- [ ] 백업에 `--single-transaction`이 있나? 없으면 표 사이가 어긋나거나(`--skip-lock-tables`) 쓰기가 서고 데드락이 난다(기본값) (2-2)
- [ ] `--source-data`(또는 GTID)로 binlog 위치가 남나? 없으면 시점 복구의 시작점을 모른다 (3-1)
- [ ] binlog 보관 기간이 백업 주기보다 넉넉한가? binlog를 서버 밖에 복사하나? (5절)
- [ ] 백업 스크립트가 종료 코드(`pipefail`)와 끝 줄을 확인하나? 실패하면 누가 알림을 받나? (6-1)
- [ ] 마지막 복원 연습은 언제였고 몇 분 걸렸나? 그 숫자가 RTO 안인가? (6-2)
- [ ] 운영 DB에서 손으로 `DELETE` · `UPDATE`를 칠 때, 먼저 같은 `WHERE`로 `SELECT COUNT(*)`를 보고 트랜잭션 안에서(`START TRANSACTION` → 행 수 확인 → `COMMIT`) 하나? (1절의 사고)

---

## 9. 핵심 정리 (복습용)

<details>
<summary>1절 답 맞춰 보기</summary>

| 1절 질문 (절) | 확인한 것 (3회) |
| --- | --- |
| 1. 백업만 되살리면? (3-1) | **(다) 백업을 뜬 순간까지.** 10,400건 중 10,082건(4회 10,079 ~ 10,085). 그 뒤의 주문과 상태 변경이 없다 |
| 2. 백업 뒤의 쓰기는? 완전히 같게? (3-3) | binlog에 있다. 사고 하나만 빼고 이어 붙이면 주문 수는 같지만, 사고 뒤 0행이 된 `UPDATE` 5건(4회 모두)은 돌아오지 않는다 |
| 3. 옵션 없이 뜨면? (2-2) | **(다) 쓰기가 덤프 동안 선다**(1.1 ~ 2.0초), 때로 앱 트랜잭션이 데드락(1213). 락을 빼면 **(나) 상품 없는 주문 35 ~ 50건** |
| 4. 되살리는 시간은? (2-3) | **(다) 훨씬 길다.** 100만 건 뜨기 1.7 ~ 6.8초, 되살리기 18.6 ~ 33.8초 |
| 5. 잘렸거나 binlog가 빠지면 오류가? (5 · 6-1) | **안 날 수 있다.** 빠진 binlog를 건너 이어 붙여도, 문장 경계에서 잘린 덤프를 부어도 종료 코드 0 |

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
| MySQL Shell 덤프(`util.dumpInstance` · `util.loadDump`) — 병렬로 뜨고 붓는다. `mysql:8.0` 이미지에 `mysqlsh`가 이미 들어 있다 | 큰 DB를 `mysqldump`보다 빨리 옮기거나 되살려야 할 때 |
| Clone 플러그인 — 살아 있는 서버를 통째로 복사해 새 서버를 만든다 | 레플리카를 새로 만들거나 큰 DB를 통째로 옮길 때 |
| 지연 레플리카(`SOURCE_DELAY`) — 일부러 몇 시간 늦게 따라오는 레플리카. 사고를 따라 하기 전에 멈추면 백업 없이 되돌린다 | "지운 지 10분"을 자주 겪어 RTO를 줄이고 싶을 때 → [복제 지연 노트 5-5](../replication/concept.md#5-5-source_delay는-n초가-아니라-n1초였다) |
| flashback 도구 — before image로 `DELETE`를 `INSERT`로 뒤집기(4절 끝) | 백업 없이 운영 DB에서 바로 되돌려야 할 때. 도구가 ROW · FULL을 요구하는지 먼저 확인 |
| binlog 서버 · binlog를 객체 저장소로 계속 복사하기(`mysqlbinlog --read-from-remote-server --raw --stop-never`) | RPO를 분 단위로 줄여야 할 때 |
| 백업 암호화 · 다른 지역에 사본 두기 · 보관 정책 | 백업에 개인정보가 있거나 지역 장애까지 대비해야 할 때 |
| 큰 DB의 병렬 덤프 · 표 단위 덤프 · `--quick`과 메모리 | 덤프 시간이 백업 창을 넘을 때 → [mysqldump 문서 "Performance and Scalability Considerations"](https://dev.mysql.com/doc/refman/8.0/en/mysqldump.html#mysqldump-performance) |
| RDS의 binlog 보관(`mysql.rds_set_configuration('binlog retention hours', …)`, 기본 NULL = 가능한 한 빨리 지움, 최대 168시간) | RDS에서 binlog로 직접 무언가(외부 복제 · CDC)를 할 때 → [RDS 문서](https://docs.aws.amazon.com/AmazonRDS/latest/UserGuide/mysql-stored-proc-configuring.html) |

## 이 노트가 확인하지 못한 것

- **데드락이 쓰기 부하의 모양에 따라 사라진 이유.** 실패를 받아 주는 핸들러와 멈춤 깃발을 넣은 쓰기 부하(`writer`)로는 기본값 덤프 61번 동안 1213이 한 번도 없었다(`s2-consistency.sh` 4회 포함). 같은 쓰기를 핸들러 없이 하는 `writer_plain`으로만 재현됐다. 락을 잡는 순서는 같아 보이는데 왜 다른지 모른다. (`performance_schema.metadata_locks`로 덤프 순간 두 연결이 쥔 락을 찍어 비교하기)
- **되살리는 시간이 회차마다 두 배 가까이 흔들린 이유**(2-3). 같은 Docker에서 다른 실험이 함께 돌았다. (다른 컨테이너를 모두 내리고, 버퍼 풀 · 로그 설정을 고정해 다시 재기)
- **binlog 실행 시간.** 이 노트의 binlog는 몇백 KB라 금방 끝났다. 하루치 binlog(수 GB)를 실행하는 시간은 재지 않았다.
- **물리 백업과의 복원 시간 비교.** 도구를 받지 않았다.

---

## 더 보기

- [runbook.md](runbook.md) — 실험 순서와 전체 출력
- 실험 장치: [docker-compose.yml](docker-compose.yml) · [Dockerfile](Dockerfile) · [lab/](lab/)
- 이전: [기초 13 5-3](../basics/13-scale.md#5-3-실험--복제는-백업이-아니다) · 관련: [복제 지연](../replication/concept.md) · [내구성](../durability/concept.md) · [커밋](../commit/concept.md) · [DDL](../ddl/concept.md)
