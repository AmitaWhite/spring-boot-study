# 런북 — 백업과 시점 복구

[concept.md](concept.md)의 숫자를 다시 얻는 절차와 원본 출력이다. 명령은 레포 루트(클론한 폴더, `build.gradle`이 있는 곳)에서 친다. fish · zsh 둘 다 그대로 된다. 스크립트는 `bash 스크립트.sh`로 부른다.

## 목차

0. [준비](#0-준비)
1. [실험 환경 — 백업 · 사고 · 쓰기 계속](#1-실험-환경--백업--사고--쓰기-계속)
2. [백업의 종류 — 쓰는 중에 뜨기 · 데드락 · 시간과 크기](#2-백업의-종류--쓰는-중에-뜨기--데드락--시간과-크기)
3. [시점 복구](#3-시점-복구)
4. [새 서버에서 필요한 행만 옮기기](#4-새-서버에서-필요한-행만-옮기기)
5. [binlog 보관](#5-binlog-보관)
6. [잘린 백업](#6-잘린-백업)
7. [정리](#7-정리)

## 0. 준비

| 무엇 | 값 |
| --- | --- |
| 컨테이너 | `backup-lab-db`(운영 DB 역할, 포트 18400) · `backup-lab-restore`(되살릴 새 서버, 18401) |
| 이미지 | db는 `backup-lab-mysql:8.0`(= `mysql:8.0` + `mysqlbinlog`, [Dockerfile](Dockerfile)), restore는 `mysql:8.0` |
| 설정 | 8.0 기본값 + GTID(`--gtid-mode=ON --enforce-gtid-consistency=ON`). binlog ROW · FULL, `sync_binlog=1` |
| 백업 파일 | 두 컨테이너가 같이 보는 named volume `/backup` |
| 메모리 | 컨테이너마다 900MB 한도. 두 대를 함께 띄우는 때가 있다 |

스크립트가 필요한 컨테이너를 알아서 띄우고(처음이면 db 이미지를 만든다), 대부분은 **처음에 데이터까지 지우고 새로 띄운다**. 손으로 띄우려면:

```bash
docker compose -f docs/notes/backup/docker-compose.yml up -d --wait db
```

처음 한 번은 db 이미지를 만들며 MySQL 공식 저장소에서 클라이언트 RPM(`mysql-community-client-8.0.46-1.el9.x86_64.rpm`, 3,667,789바이트)을 받는다. 이미지에 들어 있는 MySQL 서명 키로 확인한 뒤(`rpm -K` → `digests signatures OK`) 설치한다. `mysql:8.0` 이미지에는 서버 최소 패키지만 있어 `mysqlbinlog`가 없기 때문이다(`mysqldump` · `mysqlpump` · `mysqlsh`는 있다).

```bash
docker exec backup-lab-db mysqlbinlog --version
```

```text
mysqlbinlog  Ver 8.0.46 for Linux on x86_64 (MySQL Community Server - GPL)
```

스크립트 목록 (`docs/notes/backup/lab/`)

| 스크립트 | 절 | 하는 일 | 걸린 시간(대략) |
| --- | --- | --- | --- |
| `s1-scene.sh` | 1 · 3 · 4 | 처음 주문 1만 건 → 쓰기 부하 400건 → 5초 뒤 백업 → 8초 뒤 사고. db를 띄워 둔 채 끝난다 | 1분 |
| `s3-pitr.sh` | 1 · 3 | (가) 백업만 (나) 사고 찾기 (다) 위치 (라) GTID (마) 시각 (바) GTID 떼고. s1 다음에 | 3분 |
| `s4-move.sh` | 4 | 새 서버에 사고 직전까지 → 지운 행만 운영으로. s1 다음에(s3 뒤여도 된다) | 1분 |
| `s2-consistency.sh` | 2-2 | 100만 건 + 쓰기 부하 중 덤프 세 가지 | 4분 |
| `s2-deadlock.sh` | 2-2 | 쓰기 부하(`writer_plain`) 중 기본값 덤프 20번 → 1213 세기 | 2분 |
| `s2-deadlock-writer.sh` | 2-2 대조군 | 같은 일을 `writer`(핸들러 있음)로 | 2분 |
| `s2-size.sh N` | 2-3 | N건 덤프 · 되살리기 3회 | 10만 1분, 100만 4분 |
| `s5-binlog.sh` | 5 | 기본값 · `PURGE` 뒤 이어 붙이기 | 2분 |
| `s6-broken.sh` | 6-1 | 8MB 디스크 · 중간에 죽은 gzip 덤프 · 잘린 덤프 붓기 | 3분 |

`sql/schema.sql`은 표 둘과 프로시저 `seed`(처음 데이터) · `writer`(쓰기 부하) · `writer_plain`(2-2 데드락용, 핸들러 없음), `sql/answer.sql`은 정답 표를 만드는 `make_answer`다.

- **쓰기 부하** `writer(from_id, n, pause)`: 주문 + 주문 상품을 한 트랜잭션으로 넣고, 짝수 번째마다 10건 전 주문을 `PAID`로 바꾼다. 데드락(1213)으로 실패한 건은 `lab.writer_errors`에 적고 다음으로 간다. `lab.ctl.stop = 1`이면 멈춘다.
- **정답 표** `answer.orders`: 사고가 없었다면 있어야 할 주문을 쓰기 부하의 규칙으로 **계산해서** 만든다(처음 데이터는 열에 하나 `CANCELLED`, 나머지 `PAID` / 쓰기 부하는 짝수이고 마지막보다 10 이상 앞이면 `PAID`, 아니면 `NEW`). binlog에는 남기지 않는다.

## 1. 실험 환경 — 백업 · 사고 · 쓰기 계속

```bash
bash docs/notes/backup/lab/s1-scene.sh
```

4회차 출력. 표 몇 개만 뜨면 `mysqldump`가 GTID 경고 한 줄을 낸다("GTID 집합은 뺀 표의 트랜잭션까지 포함한다"는 뜻). 되살린 서버를 레플리카로 쓸 게 아니면 신경 쓰지 않아도 돼서 출력에서 뺐다.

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

`FLUSH BINARY LOGS`로 처음 데이터 뒤에 binlog를 새 파일(`binlog.000003`)로 넘겼다. 자정에 파일이 넘어간 것처럼, 이 파일의 앞부분에는 백업에 이미 든 트랜잭션이 있다(3-4 (라) · (바)가 이것을 쓴다).

회차마다 다른 값 (4회. 1 ~ 3회차는 로그 글자만 더 길었다)

| 회차 | 백업 위치 | 백업 직후 운영 | 지운 주문 | 사고 뒤 주문 |
| --- | --- | --- | --- | --- |
| 1 | 51189 | 10,089 | 10,221 | 179 |
| 2 | 49942 | 10,090 | 10,220 | 180 |
| 3 | 47448 | 10,087 | 10,217 | 183 |
| 4 | 49500 | 10,090 | 10,222 | 178 |

## 2. 백업의 종류 — 쓰는 중에 뜨기 · 데드락 · 시간과 크기

### 2-1. 쓰는 중에 뜨기

```bash
bash docs/notes/backup/lab/s2-consistency.sh
```

4회차 출력 (1 ~ 3회차는 첫 줄 글자만 더 길었다)

```text
주문 · 상품 각 1000000건, 쓰기 부하를 켠 채로 덤프 세 가지
== (가) mysqldump 
  백업 1.416초, 그동안 들어온 주문 38건
  그동안 데드락(1213)으로 실패한 주문 트랜잭션 0건
  그동안 쓰기가 가장 오래 멈춘 시간 1.25초
  되살린 주문 1000360건, 주문 상품 1000360건
  상품 없는 주문 0건
  주문 없는 상품 0건
== (나) mysqldump --skip-lock-tables
  백업 1.254초, 그동안 들어온 주문 170건
  그동안 데드락(1213)으로 실패한 주문 트랜잭션 0건
  그동안 쓰기가 가장 오래 멈춘 시간 0.1초
  되살린 주문 1002813건, 주문 상품 1002764건
  상품 없는 주문 49건
  주문 없는 상품 0건
== (다) mysqldump --single-transaction
  백업 1.248초, 그동안 들어온 주문 141건
  그동안 데드락(1213)으로 실패한 주문 트랜잭션 0건
  그동안 쓰기가 가장 오래 멈춘 시간 0.23초
  되살린 주문 1005538건, 주문 상품 1005538건
  상품 없는 주문 0건
  주문 없는 상품 0건
쓰기 부하 멈춤
```

- "쓰기가 가장 오래 멈춘 시간"은 덤프 동안 들어온 주문들의 `created_at` 사이 간격 중 가장 큰 값이다. 막힌 `INSERT`는 막히기 전 시각이 찍히므로, 다음 주문과의 간격이 막힌 시간이다.
- 처음 판의 쓰기 부하는 1213을 받으면 그 자리에서 끝났다. 그래서 데드락을 따로 재는 2-2를 만들었다.

회차마다 다른 값 (4회)

| 회차 | (가) 백업 · 멈춤 · 1213 | (나) 백업 · 멈춤 · 상품 없는 주문 | (다) 백업 · 멈춤 · 상품 없는 주문 |
| --- | --- | --- | --- |
| 1 | 2.142초 · 2.01초 · 0건 | 2.005초 · 0.31초 · 46건 | 1.859초 · 0.15초 · 0건 |
| 2 | 1.295초 · 1.14초 · 0건 | 1.351초 · 0.11초 · 35건 | 1.526초 · 0.13초 · 0건 |
| 3 | 1.499초 · 1.31초 · 0건 | 1.304초 · 0.04초 · 50건 | 1.300초 · 0.13초 · 0건 |
| 4 | 1.416초 · 1.25초 · 0건 | 1.254초 · 0.1초 · 49건 | 1.248초 · 0.23초 · 0건 |

(가)의 1213이 이 실험에서는 0건이다. 이 실험의 쓰기 부하(`writer`)는 1213을 받으면 적고 넘어가는 핸들러와 멈춤 깃발을 넣은 것이다. 이 조건 — 주문 100만 건, 쓰기 부하가 이미 돌고 있고, 켠 지 3초 뒤, 기본값 덤프는 한 번 돌릴 때 한 번 — 으로는 모두 61번 떠도 데드락이 없었다. 처음에는 핸들러 유무로 갈린다고 봤지만, 같은 `writer`로 2-2의 조건(1만 건 · 매번 새로 켬 · 2초 뒤 · 20번)을 돌리자 1213이 났다(아래 2-2 대조군). 무엇이 갈랐는지는 가르지 못했다. 다음에 볼 곳: `performance_schema.metadata_locks`로 덤프 순간 두 연결이 쥔 락을 찍어 비교하기.

### 2-2. 기본값 덤프와 데드락

```bash
bash docs/notes/backup/lab/s2-deadlock.sh
```

처음 주문 1만 건에서, 매번 `writer_plain`(핸들러 없는 쓰기 부하)을 켜고 2초 뒤 기본값으로 덤프한 다음 쓰기 부하를 `KILL`로 멈춘다. 20번.

```text
  14번째: ERROR 1213 (40001) at line 1: Deadlock found when trying to 
  16번째: ERROR 1213 (40001) at line 1: Deadlock found when trying to 
  20번째: ERROR 1213 (40001) at line 1: Deadlock found when trying to 
기본값 덤프 20번 중 쓰기 부하가 데드락(1213)으로 실패한 것 3번
```

| 회차 | 20번 중 1213 | 몇 번째 |
| --- | --- | --- |
| 1 | 3번 | 14 · 16 · 20 |
| 2 | 3번 | 1 · 5 · 20 |
| 3 | 3번 | 6 · 8 · 15 |
| 4 (다시 돌려 확인) | 0번 | — |
| 5 (다시 돌려 확인) | 6번 | 2 · 7 · 10 · 12 · 14 · 16 |
| 6 | 4번 | 6 · 7 · 10 · 20 |
| 7 | 2번 | 13 · 20 |

**대조군** — 같은 조건에서 쓰기 부하만 `writer`(1213을 받아 `lab.writer_errors`에 적고 다음 건으로 감)로 바꾼다. 쓰기 부하는 `KILL` 대신 멈춤 깃발로 멈춘다.

```bash
bash docs/notes/backup/lab/s2-deadlock-writer.sh
```

1회차 출력

```text
  18번째: 1213 누적 1건
writer(핸들러) 덤프 20번 동안 1213 1건
```

2회차는 8 · 16 · 17번째에 하나씩, 20번 동안 3건이었다. 핸들러가 있어도 데드락은 난다. 다른 것은 쓰기 부하가 끝나지 않고 다음 건으로 간다는 점뿐이다.

### 2-3. 시간과 크기

```bash
bash docs/notes/backup/lab/s2-size.sh 100000
bash docs/notes/backup/lab/s2-size.sh 1000000
```

같은 새 서버에 세 번 붓느라 덤프에서 GTID 줄을 뺐다(`--set-gtid-purged=OFF`). 빼지 않으면 둘째 붓기가 `ERROR 3546`으로 멈춘다(기초 13 5-3과 같은 오류).

```text
주문 · 주문 상품 각 100000건
  회차 백업     파일       되살리기
  1    0.151초   7MB          2.695초
  2    0.124초   7MB          8.078초
  3    0.810초   7MB          7.251초
  되살린 주문 100000건
주문 · 주문 상품 각 1000000건
  회차 백업     파일       되살리기
  1    2.436초   66MB         33.835초
  2    6.766초   66MB         22.993초
  3    1.654초   66MB         18.629초
  되살린 주문 1000000건
```

## 3. 시점 복구

`s1-scene.sh` 다음에 돌린다. 새 서버를 매번 비우고(`backup-lab-restore`를 볼륨까지 지우고 다시 띄운다) 백업을 붓고 정답 표를 만든 뒤 시작한다.

```bash
bash docs/notes/backup/lab/s3-pitr.sh
```

4회차 출력

```text
== (가) 백업 파일만 되살리면
  주문 10082건 / 정답 10400건
  정답에 있는데 없는 주문 318건
  있는데 상태가 다른 주문 5건 (id 10074,10076,10078,10080,10082)
  정답에 없는 주문 0건

== (나) 사고 이벤트 찾기
  백업에 적힌 binlog 위치: binlog.000003 의 49500
  사고 트랜잭션 GTID fc2836da-0107-11f2-946c-32c90203ed7b:353
  binlog 위치 136770 ~ 439637, 시각 #261226 17:40:47
  지운 행(### DELETE 줄 수): 10222
  첫 행의 before image(지우기 전 값):
    ### DELETE FROM `shop`.`orders`
    ### WHERE
    ###   @1=1 /* LONGINT meta=0 nullable=0 is_null=0 */
    ###   @2=1 /* INT meta=0 nullable=0 is_null=0 */
    ###   @3=2000 /* INT meta=0 nullable=0 is_null=0 */
    ###   @4='PAID' /* VARSTRING(40) meta=40 nullable=0 is_null=
    ###   @5='2026-12-26 17:40:33.417' /* DATETIME(3) meta=3 nul
    ### DELETE FROM `shop`.`orders`

== (다) 위치로: 백업 위치 ~ 사고 직전, 사고 직후 ~ 끝
  사고 직전까지 부은 뒤 주문 10222건
  주문 10400건 / 정답 10400건
  정답에 있는데 없는 주문 0건
  있는데 상태가 다른 주문 5건 (id 10214,10216,10218,10220,10222)
  정답에 없는 주문 0건

== (라) GTID 로: binlog.000003 을 파일 처음부터, 사고 GTID 만 빼고
  주문 10400건 / 정답 10400건
  정답에 있는데 없는 주문 0건
  있는데 상태가 다른 주문 5건 (id 10214,10216,10218,10220,10222)
  정답에 없는 주문 0건

== (마) 시각으로: --stop-datetime='2026-12-26 17:40:47' (사고가 일어난 초)
  부은 뒤 주문 10206건 (위치로 멈춘 (다)는 10222건)

== (바) 같은 일을 GTID 를 떼고(--skip-gtids) 하면
  ERROR 1062 (23000) at line 37: Duplicate entry '10001' for key 'orders.PRI
  mysql 종료 코드 1
  주문 10082건
```

사고 트랜잭션은 스크립트가 awk로 찾는다(`lab/common.sh`의 `find_accident`). 첫 `### DELETE FROM shop.orders`가 든 트랜잭션의 GTID 이벤트 위치가 시작, 그 트랜잭션의 `COMMIT` 다음 `# at`이 끝이다.

회차마다 다른 값 (4회)

| 회차 | (가) 백업만 | 사고 위치 · 바이트 | (다) · (라) 상태가 다른 주문 | (마) 시각으로 / 위치로 |
| --- | --- | --- | --- | --- |
| 1 | 10,085건 | 135965 ~ 438803 · 302,838 | 5건 | 10,219 / 10,221 (2건 모자람) |
| 2 | 10,083건 | 135523 ~ 438333 · 302,810 | 5건 | 10,203 / 10,220 (17건) |
| 3 | 10,079건 | 133471 ~ 436195 · 302,724 | 5건 | 10,206 / 10,217 (11건) |
| 4 | 10,082건 | 136770 ~ 439637 · 302,867 | 5건 | 10,206 / 10,222 (16건) |

(바)는 4회 모두 `ERROR 1062 … Duplicate entry '10001'`, 종료 코드 1, 주문은 (가)와 같은 수. GTID를 떼면 "이미 한 트랜잭션은 건너뛴다"는 안전장치가 사라져, 백업에 이미 든 주문 10001을 다시 넣다가 멈춘다. `mysql`은 첫 오류에서 멈추므로 뒤의 쓰기도 하나도 안 들어갔다. GTID를 끈 서버라면 시작 위치를 틀리는 순간 이렇게 된다.

### 3-1. 손으로 해 보기 (할 수 있다 1 · 2)

`s1-scene.sh`를 돌린 직후에 한다. 아래의 줄 번호 · 위치 · GTID는 4회차 값이니 **자기 출력의 값으로 바꿔** 친다. 출력은 4회차에 실제로 친 것이다.

① 백업에 적힌 위치

```bash
docker exec backup-lab-db \
  grep -E "^-- CHANGE MASTER|GTID_PURGED" /backup/full.sql
```

```text
SET @@GLOBAL.GTID_PURGED=/*!80000 '+'*/ 'fc2836da-0107-11f2-946c-32c90203ed7b:1-
-- CHANGE MASTER TO MASTER_LOG_FILE='binlog.000003', MASTER_LOG_POS=49500;
```

(첫 줄은 80칸에서 잘랐다.)

② binlog를 글자로 풀어 파일로 두고, 첫 `### DELETE`의 줄 번호를 찾는다. 실제로는 `less /backup/b.txt`에서 `/### DELETE`로 찾고 위로 올라가 보는 것과 같다.

```bash
docker exec backup-lab-db sh -c 'mysqlbinlog --base64-output=decode-rows -v \
  /var/lib/mysql/binlog.000003 > /backup/b.txt'
docker exec backup-lab-db grep -n -m1 '^### DELETE' /backup/b.txt
```

```text
12481:### DELETE FROM `shop`.`orders`
```

그 줄 위에서 가장 가까운 `GTID_NEXT`와 그 앞의 `# at`이 사고 트랜잭션의 GTID와 시작 위치다. 그 줄 아래 첫 `COMMIT` 다음의 `# at`이 끝난 뒤 위치다.

```bash
docker exec backup-lab-db sh -c "head -n 12481 /backup/b.txt \
  | grep -E '^# at|GTID_NEXT' | grep -B1 GTID_NEXT | tail -2"
docker exec backup-lab-db sh -c "tail -n +12481 /backup/b.txt \
  | grep -m1 -A1 '^COMMIT'"
```

```text
# at 136770
SET @@SESSION.GTID_NEXT= 'fc2836da-0107-11f2-946c-32c90203ed7b:353'/*!*/;
COMMIT/*!*/;
# at 439637
```

지운 행 수(사고 트랜잭션 안의 `### DELETE` 줄 수)도 센다.

```bash
docker exec backup-lab-db sh -c "tail -n +12481 /backup/b.txt \
  | grep -m1 -B100000 '^COMMIT' | grep -c '^### DELETE'"
```

```text
10222
```

③ 새 서버를 비우고 백업을 붓는다. 볼륨이 아직 없으면 둘째 줄은 이름만 찍고 넘어간다.

```bash
docker compose -f docs/notes/backup/docker-compose.yml rm -sfv restore
docker volume rm -f backup-lab_restoredata
docker compose -f docs/notes/backup/docker-compose.yml up -d --wait restore
docker exec -e MYSQL_PWD=bk backup-lab-restore \
  mysql -uroot -e "CREATE DATABASE shop"
docker exec -e MYSQL_PWD=bk backup-lab-restore \
  sh -c 'mysql -uroot shop < /backup/full.sql'
```

④ 사고만 빼고 두 번 이어 붙인다.

```bash
docker exec -e MYSQL_PWD=bk backup-lab-db sh -c 'mysqlbinlog \
  --start-position=49500 --stop-position=136770 \
  /var/lib/mysql/binlog.000003 | mysql -h restore -uroot'
docker exec -e MYSQL_PWD=bk backup-lab-db sh -c 'mysqlbinlog \
  --start-position=439637 /var/lib/mysql/binlog.000003 \
  | mysql -h restore -uroot'
```

⑤ 정답 표와 견준다. `scene.env`의 두 값이 `make_answer`의 인자다.

```bash
docker exec -i -e MYSQL_PWD=bk backup-lab-restore mysql -uroot \
  < docs/notes/backup/lab/sql/answer.sql
docker exec backup-lab-db cat /backup/scene.env
docker exec -e MYSQL_PWD=bk backup-lab-restore mysql -uroot -e "
  CALL answer.make_answer(10000, 10400);
  SELECT COUNT(*) FROM shop.orders;
  SELECT a.id, a.status AS answer, o.status AS restored FROM answer.orders a
    JOIN shop.orders o USING (id) WHERE o.status <> a.status;"
```

```text
N_SEED=10000 LAST=10400
COUNT(*)
10400
id	answer	restored
10214	PAID	NEW
10216	PAID	NEW
10218	PAID	NEW
10220	PAID	NEW
10222	PAID	NEW
```

별칭을 한글로 쓰면(`AS 정답`) 컨테이너 안 `mysql` 클라이언트의 문자 집합 때문에 `ERROR 1064`가 난다(쳐 보다 만났다). 별칭은 영어로 쓴다.

## 4. 새 서버에서 필요한 행만 옮기기

```bash
bash docs/notes/backup/lab/s4-move.sh
```

4회차 출력

```text
== 새 서버: 사고 직전 상태 주문 id 1 ~ 10222
== 운영 DB: 지금 주문 178건 (id 10223 ~ 10400) — 사고 뒤에 들어온 것

== (가) 옮길 덤프 두 가지 — DROP TABLE 이 들어 있나
  move-plain.sql: DROP TABLE 1줄, INSERT 문 1개, 첫 INSERT 는 'INSERT INTO'
  move.sql: DROP TABLE 0줄, INSERT 문 1개, 첫 INSERT 는 'INSERT  IGNORE INTO'

== (나) --no-create-info --insert-ignore 덤프를 운영 DB 에 붓는다
  운영 DB 주문 10400건
  정답에 있는데 없는 주문 0건
  상태가 다른 주문 5건 (id 10214,10216,10218,10220,10222)
  order_items 10400건 — DELETE 는 orders 만 지웠다
```

4회 모두 "정답에 있는데 없는 주문 0건", 상태가 다른 주문 5건이었다. `INSERT  IGNORE`의 공백 두 칸은 `mysqldump`가 찍은 그대로다.

### 4-1. 손으로 해 보기 (할 수 있다 4)

`s1-scene.sh`를 돌린 직후, 3-1의 ① · ②로 위치를 찾고 ③으로 새 서버를 비우고 백업을 부은 상태에서 한다. 아래 값과 출력은 `s1-scene.sh`를 한 번 더 돌린 5회차에 실제로 친 것이다(백업 위치 49942, 사고 135965 ~ 438803, 지운 주문 10221건, 사고 뒤 주문 179건). 자기 값으로 바꿔 친다.

① 새 서버에 사고 **직전까지만** 이어 붙인다(3-1 ④의 첫 명령만).

```bash
docker exec -e MYSQL_PWD=bk backup-lab-db sh -c 'mysqlbinlog \
  --start-position=49942 --stop-position=135965 \
  /var/lib/mysql/binlog.000003 | mysql -h restore -uroot'
```

② 옮길 범위를 본다.

```bash
docker exec -e MYSQL_PWD=bk backup-lab-restore mysql -uroot -N \
  -e "SELECT MIN(id), MAX(id) FROM shop.orders"
```

```text
1	10221
```

③ 그 범위만 뜬다. `/backup`은 두 컨테이너가 함께 쓰는 볼륨이다. `DROP TABLE` 줄이 0인지 본다.

```bash
docker exec -e MYSQL_PWD=bk backup-lab-restore sh -c 'mysqldump -uroot \
  --set-gtid-purged=OFF --no-create-info --insert-ignore \
  --where="id <= 10221" shop orders > /backup/move.sql'
docker exec backup-lab-db grep -c '^DROP TABLE' /backup/move.sql
```

```text
0
```

④ 운영 DB에서 붓기 전후로 센다.

```bash
docker exec -e MYSQL_PWD=bk backup-lab-db mysql -uroot -N \
  -e "SELECT COUNT(*) FROM shop.orders"
docker exec -e MYSQL_PWD=bk backup-lab-db \
  sh -c 'mysql -uroot shop < /backup/move.sql'
docker exec -e MYSQL_PWD=bk backup-lab-db mysql -uroot -N \
  -e "SELECT COUNT(*) FROM shop.orders"
```

```text
179
10400
```

사고 뒤 주문 179건 + 옮긴 10221건 = 10400건, 정답과 같다. ③에서 `--no-create-info`만 지우고 뜬 파일은 `grep -c '^DROP TABLE'`이 `1`이었다. 그 파일은 운영 DB에 붓지 않는다.

## 5. binlog 보관

```bash
bash docs/notes/backup/lab/s5-binlog.sh
```

7회차 출력. "운영 DB 는 …건"을 계산식에서 실제 `COUNT(*)`로 고친 뒤 5 ~ 7회차를 돌렸다(세 번 모두 10300건, 고치기 전 2 ~ 4회차와 같은 모양)

```text
== (가) 8.0 기본값
expire_s: 2592000
days: 30.0000
auto_purge: 1
max_size: 1073741824
sync_binlog: 1
format: ROW
row_image: FULL

== (나) 백업 → 쓰기 → (며칠 지나) binlog 가 넘어가고 → 오래된 것이 지워지면
MASTER_LOG_FILE='binlog.000002', MASTER_LOG_POS=472338;
  binlog.000001 2998143바이트
  binlog.000002 532907바이트
  binlog.000003 60766바이트
  binlog.000004 60766바이트
  binlog.000005 197바이트
  -- 보관 기간이 지나 백업 위치(binlog.000002)와 다음 파일이 지워졌다고 치고:
  binlog.000004 60766바이트
  binlog.000005 197바이트

== (다) 백업 위치부터 이어 붙이려 하면
mysqlbinlog: File '/var/lib/mysql/binlog.000002' not found (OS errno 2 - No 
ERROR: Could not open log file
  mysqlbinlog 종료 코드 1
  백업에 적힌 GTID  = …:1-24
  gtid_purged   = …60:1-314
  gtid_executed = …60:1-459

== (라) 그래도 남은 binlog 만 새 서버에 이어 붙이면
  mysql 종료 코드 0
  되살린 주문 10100건 (운영 DB 는 10300건)
  날마다 들어온 주문: 3일째 100건
```

`PURGE BINARY LOGS TO 'binlog.000004'`는 그 파일 **앞의** 것을 지운다. 3회 모두 같은 모양이었다(GTID 번호와 바이트 수만 다르다).

**GTID로 끊긴 것을 알아보는 법** — (다)의 세 줄을 읽는다. 원본의 `gtid_purged`(binlog에서 이미 지워진 GTID)에 **백업에 적힌 GTID 집합에 없는 번호**가 들어 있으면 이어 붙일 binlog가 끊긴 것이다. 여기서는 백업이 `1-24`, `gtid_purged`가 `1-314`라 25 ~ 314번이 백업에도 남은 binlog에도 없다. GTID가 없으면 `SHOW BINARY LOGS`에 백업의 `MASTER_LOG_FILE`이 아직 있는지 본다.

## 6. 잘린 백업

```bash
bash docs/notes/backup/lab/s6-broken.sh
```

2회차 출력 (1회차는 (가)의 줄 순서만 달랐다. 값은 표에 넣었다)

```text
주문 · 주문 상품 각 1000000건(덤프 약 66MB). /small 은 8MB 짜리 디스크다

== (가) 8MB 디스크에 덤프하면
  mysqldump 종료 코드 5
  mysqldump: Got errno 28 on write
  파일 8388608바이트
  끝 줄: ,(502840,'p40',2),(502841,'p41',3),(502842,'p42',1

== (나) gzip 으로 줄이며 뜨다가 1초 만에 죽으면(timeout 1)
  파이프 종료 코드 0 (pipefail 없이)
  파이프 종료 코드 124 (set -o pipefail)
  gzip -t: 정상
  끝 줄: 600'),(308319,319,20000,'PAID','2026-12-26 17:21:1
  온전한 덤프의 끝 줄:
    -- Dump completed on 2026-12-26 17:21:34

== (다) 잘린 덤프를 새 서버에 부으면
ERROR 1064 (42000) at line 97: You have an error in your SQL syntax; check t
  mysql 종료 코드 1
  표: order_items,orders
  order_items 1000000건
  orders 297089건

== (라) 잘리는 자리가 문장 경계라면 — 마지막 INSERT 문 앞에서 자른 파일
  mysql 종료 코드 0
  order_items 1000000건, orders 985422건
```

- `/small`은 compose의 `tmpfs`(8MB)다. errno 28은 `ENOSPC`(디스크에 공간 없음, [기초 09 3절](../basics/09-files-disk.md#3-디스크가-꽉-차면)).
- (라)는 온전한 덤프 `ok.sql`에서 마지막 `INSERT INTO orders` 문 앞까지만 남긴 파일이다. 디스크가 차거나 프로세스가 죽는 자리가 우연히 문장 경계면 이렇게 된다.

회차마다 다른 값 (3회)

| 회차 | (가) 종료 코드 · 파일 | (나) 파이프 종료 코드 | (다) 오류 줄 · orders | (라) orders |
| --- | --- | --- | --- | --- |
| 1 | 5 · 8,388,608바이트 | 0 / 124 | 117 · 690,422건 | 985,422건 |
| 2 | 5 · 8,388,608바이트 | 0 / 124 | 97 · 297,089건 | 985,422건 |
| 3 | 5 · 8,388,608바이트 | 0 / 124 | 122 · 788,755건 | 985,422건 |

`gzip -t`는 3회 모두 "정상", `order_items`는 3회 모두 1,000,000건.

## 7. 정리

```bash
docker compose -f docs/notes/backup/docker-compose.yml down -v
docker ps -a --filter name=backup-lab --format '{{.Names}}'
```

둘째 명령이 아무것도 안 찍으면 다 내려갔다. 만든 이미지 `backup-lab-mysql:8.0`까지 지우려면 `docker rmi backup-lab-mysql:8.0`(`mysql:8.0` 이미지는 남는다).
