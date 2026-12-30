# MySQL 8 쿼리 튜닝 실습

**예측하고 → 돌려 보고 → 실행 계획을 읽고 → 해석한다.**
인덱스를 만들 권한은 없고, 쿼리를 고쳐 쓰거나 근거를 들어 인덱스를 제안할 수 있는 입장을 전제로 한다.

모든 출력과 시간은 이 환경에서 실제로 돌려 받은 값이다.

> 측정 환경: MacBook (Intel i5-8259U) · macOS 15 · OrbStack · **MySQL 8.0.46** (Docker `mysql:8.0`) ·
> 버퍼 풀 256MB · `performance_schema` OFF · 고객 2만 / 주문 50만 건.
> 시간은 머신마다 다르다. **건수와 실행 계획의 모양**이 같으면 된다.

<!-- 인용 블록 구분 -->

> **처음이라면** — 인덱스 · 페이지 · 실행 계획이 낯설면 [기초 05. 데이터베이스](../basics/05-database.md)(4~6절)와
> [01. 컴퓨터 구조 5절 순차 vs 무작위](../basics/01-computer.md#5-순차-읽기-vs-무작위-읽기--이-레포를-관통하는-원리)를 먼저 보자.
> 용어는 [용어집](../basics/glossary.md)과 [concept 11절](concept.md#11-용어집)에 있다.

## 보는 순서

| 순서 | 무엇을                                                        | 어디서                                                          | 시간 |
| ---- | ------------------------------------------------------------- | --------------------------------------------------------------- | ---- |
| 0    | 환경 띄우고 데이터 넣기                                       | 이 문서 [시작하기](#시작하기)                                   | 5분  |
| 1    | 먼저 찍어 보기 — 질문 열하나에 답만 적기                      | [concept 1절](concept.md#1-먼저-찍어-보기)                      | 5분  |
| 2    | 그림으로 감 잡기 — B+Tree, LATERAL 루프, 1:N 뻥튀기           | `visual.html` (브라우저로 열기)                                 | 10분 |
| 3    | 배경 2~6절: 덜 읽기, 엔진 두 층, 페이지, B+Tree               | [concept.md](concept.md)                                        | 20분 |
| 4    | **01** 실행 계획 읽기                                         | [labs/01-explain.md](labs/01-explain.md)                        | 30분 |
| 5    | **02** InnoDB 인덱스 구조                                     | [labs/02-innodb-index.md](labs/02-innodb-index.md)              | 30분 |
| 6    | **03** 인덱스를 못 타는 패턴과 고쳐 쓰기                      | [labs/03-index-killers.md](labs/03-index-killers.md)            | 40분 |
| 7    | **04** LATERAL과 건수 비례 지연 — 실제 증상 재현              | [labs/04-lateral.md](labs/04-lateral.md)                        | 40분 |
| 8    | **05** CTE 병합과 구체화                                      | [labs/05-cte.md](labs/05-cte.md)                                | 30분 |
| 9    | **06** 처음 보는 테이블 파악, 1:N 조인 사고                   | [labs/06-know-your-table.md](labs/06-know-your-table.md)        | 20분 |
| 10   | **07** 데이터 타입 — 글자 수 · 바이트 · key_len · 문자셋      | [labs/07-datatypes.md](labs/07-datatypes.md)                    | 30분 |
| 11   | **08** 통계와 힌트 (보충)                                     | [labs/08-stats-hints.md](labs/08-stats-hints.md)                | 30분 |
| 12   | 배경 7~9절: 조인 알고리즘, 옵티마이저, **Impala · 하둡 지도** | [concept.md](concept.md)                                        | 20분 |
| 13   | 할 수 있다 · PR에서 물어볼 것, 핵심 정리로 1절 답 맞춰 보기   | [concept 12 · 13절](concept.md#12-할-수-있다--pr에서-물어볼-것) | 15분 |
| 14   | 실무 체크리스트 — 인쇄해서 옆에                               | [checklist.md](checklist.md)                                    | 10분 |
| 15   | 다음 연습 — TPC-H 데이터로 고쳐 쓰기 패턴을 직접              | [SQL 튜닝 연습](../sql-tuning-practice/README.md)               | 따로 |

시간이 없다면 **concept 1절(답 적기) → 01 → 04 → 06 → concept 12 · 13절(답 맞춰 보기)** 순서로 보면 된다. 실제 증상(04)과 결과가 틀리는 사고(06)가 가장 먼저 볼 것이다.

### 실습 문서 읽는 법

각 `labs/NN-*.md`는 같은 틀로 되어 있다.

1. **먼저 예측해 보기** — 질문 표. 답을 적은 뒤 실행한다
2. 실행 → 결과와 해석 (실행 계획은 필요한 칸만 잘라서 실음)
3. **예측 채점** — 질문별 답
4. **다른 엔진에서는** — Oracle · PostgreSQL · Impala 비교
5. **실제로 쓸 때** — 체크 항목

SQL 파일(`sql/NN_*.sql`) 머리 주석에도 같은 질문이 있다. 파일만 열어 놓고 해도 된다.

---

## 시작하기

아래 명령은 전부 **이 폴더**(`docs/notes/mysql-query-tuning/`)에서 실행한다. fish와 zsh 모두에서 그대로 동작한다.

### 1. 띄우기

```bash
docker compose up -d
```

처음에는 `mysql:8.0` 이미지(약 800MB)를 받는다. 준비됐는지 확인:

```bash
docker compose exec mysql mysqladmin ping -uroot -ptuning
```

`mysqld is alive`가 나오면 된다. 처음 띄울 때는 초기화에 20~30초 걸린다.

### 2. 데이터 넣기 (처음 한 번, 약 40초)

```bash
./mysql.sh < sql/00_schema_data.sql
```

끝에 이렇게 나오면 성공이다.

```text
| product          |   2000 |
| customer         |  20000 |
| customer_address |  40047 |
| orders           | 500000 |
```

### 3. 실습

```bash
./mysql.sh < sql/01_explain.sql      # 파일 통째로 (쿼리·시간 함께 출력)
```

```bash
./mysql.sh                           # 대화형 접속, 블록 하나씩 붙여 넣기
```

출력이 길면 파일로 받아서 본다.

```bash
./mysql.sh < sql/04_lateral.sql > /tmp/04.out 2>&1
```

> **`--force`로 돌아간다.** 실습 파일에는 일부러 에러를 내 보는 문장이 있다(`ERROR 1267`, `1071` 등).
> 파일 통째 실행 시 에러가 나도 다음 문장으로 계속 간다. 에러 메시지는 출력 중간에 섞여 나온다.

### 4. 정리

```bash
docker compose down        # 내리기 (데이터는 볼륨에 남음, 다음엔 2번 생략)
```

```bash
docker compose down -v     # 데이터까지 지우기
```

### 재현성

- 데이터는 `RAND()` 대신 `CRC32(문자열)`로 만든다. 그래서 **건수 · 분포 · 금액은 누가 만들어도 같다.**
- `order_id`(AUTO_INCREMENT) 번호는 배치 INSERT의 번호 예약 방식 때문에 빈 번호가 생기고, 실행할 때마다 조금 다를 수 있다. 실습은 `order_id` 값이 아니라 `order_no`·`customer_id` 같은 결정적인 값으로 조회하도록 짰다.
- 통계 추정치(`rows`, `table_rows`)는 샘플링이라 실행마다 조금씩 다르다(예: 497,908 / 498,138).

---

## 환경 설정 해설

### 왜 MySQL 8.0이고 MariaDB가 아닌가

`LATERAL`(8.0.14+), `EXPLAIN FORMAT=TREE`(8.0.16+), `EXPLAIN ANALYZE`·해시 조인(8.0.18+)의 동작이 운영에서 쓰는 MySQL과 같아야 하기 때문이다.
MariaDB는 MySQL에서 갈라졌지만 옵티마이저와 실행 계획 형식이 다르다.

> MySQL 8.0은 2026년 4월에 지원이 끝났다(EOL). 다음 장기 지원판은 8.4 LTS다.
> 쓰는 서버 버전을 먼저 확인하자(`SELECT VERSION();`). 실습 내용은 8.4에서도 대부분 같다.

### 저메모리 설정 — [`my.cnf`](my.cnf)

원래 목표 환경(RAM 4GB 노트북)에서도 돌도록 메모리를 줄였다. 값마다 이유를 파일 주석에 달아 두었다. 요약:

| 설정                                        | 값      | 이유                                                      |
| ------------------------------------------- | ------- | --------------------------------------------------------- |
| `innodb_buffer_pool_size`                   | 256M    | 실습 데이터(약 120MB)는 다 들어가고, 4GB 머신에 부담 없음 |
| `performance_schema`                        | OFF     | 그것만으로 수백 MB. 대신 `Handler_*`·트레이스로 측정      |
| `max_connections`                           | 20      | 연결마다 버퍼를 잡으므로 혼자 쓰는 실습에 맞게            |
| `temptable_max_ram` 등                      | 32~64M  | 임시 테이블 · 정렬 메모리 상한                            |
| `character-set-server`                      | utf8mb4 | 8.0 기본과 같게 명시                                      |
| `[client] default-character-set`            | utf8mb4 | 한글 깨짐 방지 ([07 실습 §8](labs/07-datatypes.md))       |
| `skip-log-bin`, `flush_log_at_trx_commit=2` | -       | **실습 전용.** 적재 속도용. 운영 금지                     |

컨테이너에는 `mem_limit: 768m`을 걸었다([`docker-compose.yml`](docker-compose.yml)).

`performance_schema`가 꺼져 있어서 `sys` 스키마의 뷰 대부분과 `events_statements_*`는 쓸 수 없다. 이 실습에서는 대신 이것들을 쓴다.

| 알고 싶은 것          | 도구                                                               |
| --------------------- | ------------------------------------------------------------------ |
| 읽은 행 수            | `FLUSH STATUS` → 쿼리 → `SHOW SESSION STATUS LIKE 'Handler_read%'` |
| 노드별 실제 행 · 시간 | `EXPLAIN ANALYZE`                                                  |
| 비용, 후보 비교       | `Last_query_cost`, `optimizer_trace`                               |
| 락                    | `information_schema.innodb_trx`                                    |

### CachyOS(Arch 계열) / Linux에서 띄우기

원래 목표 환경이다. Docker 설치만 다르고 나머지 명령은 같다.

```bash
sudo pacman -S docker docker-compose
```

```bash
sudo systemctl enable --now docker.service
```

```bash
sudo usermod -aG docker $USER
```

마지막 명령 뒤에는 **로그아웃 후 다시 로그인**해야 `sudo` 없이 `docker`를 쓸 수 있다. 확인:

```bash
docker compose version
```

메모리가 빠듯하면 다음을 확인한다.

- `free -h`에서 사용 가능 메모리가 1GB 이상인지. 브라우저 탭을 줄인다
- 이미지는 x86_64 · arm64 모두 있다
- 3307 포트가 이미 쓰이고 있다면 `docker-compose.yml`의 `"3307:3306"` 왼쪽 숫자를 바꾼다. `./mysql.sh`는 컨테이너 안에서 접속하므로 영향이 없다

### Mac에서

OrbStack 또는 Docker Desktop이면 된다. 이 실습은 OrbStack으로 측정했다.
OrbStack을 평소에 꺼 두는 편이라면 실습 전에 켜고, 끝나면 `orb stop`으로 끈다.

---

## 파일 지도

```text
mysql-query-tuning/
├── README.md              ← 지금 이 문서 (시작점)
├── concept.md             먼저 찍어 보기 · 배경 개념 · 하둡 지도 · 할 수 있다
├── checklist.md           실무 체크리스트 (인쇄용)
├── visual.html            그림으로 보기 (탭 6개)
├── docker-compose.yml     MySQL 8.0 컨테이너 (포트 3307)
├── my.cnf                 저메모리 설정 (값마다 주석)
├── mysql.sh               접속 스크립트 (대화형 / 파일 실행 자동 구분)
├── sql/
│   ├── 00_schema_data.sql   테이블 4개 + 데이터 생성 (재귀 CTE, 프로시저)
│   ├── 01_explain.sql       실행 계획 읽기, EXPLAIN ANALYZE의 위험
│   ├── 02_innodb_index.sql  클러스터드·커버링·복합 인덱스·전환점
│   ├── 03_index_killers.sql 함수·형 변환·문자셋·LIKE·OR
│   ├── 04_lateral.sql       LATERAL 건수 비례 지연, 진단 절차
│   ├── 05_cte.sql           CTE 병합 vs 구체화
│   ├── 06_know_your_table.sql  테이블 파악 순서, 1:N 뻥튀기
│   ├── 07_datatypes.sql     CHAR/VARCHAR, key_len, 767/3072, 문자셋
│   └── 08_stats_hints.sql   히스토그램, 비용, 힌트 (보충)
└── labs/
    └── 01-explain.md ~ 08-stats-hints.md   실습별 해설
```

### 실습 데이터

```text
product           2,000   상품 (카테고리 10종)
customer         20,000   고객 (지역 8곳, 서울 쏠림 / 등급 N 85%·G 12%·V 3%)
customer_address 40,047   배송지 (고객당 1~3개, 기본 배송지 1개) → 1:N
orders          500,000   주문 2023-01 ~ 2025-12
                          (고객당 평균 25건, 상품당 평균 250건,
                           상태 DONE 80% · SHIPPED 10% · PAID 5% ·
                                CANCEL 4% · REFUND 1%)
```

인덱스는 "운영 테이블에 이미 있을 법한 것"(PK, 코드 UNIQUE, FK 성격 컬럼, 날짜)만 있다. FK 제약은 일부러 없다.
실습에서 필요한 인덱스는 각 파일이 **"제안 인덱스"로 만들어 보고 끝에서 지운다.** 그래서 어느 실습부터 다시 돌려도 상태가 같다.

## 원래 요청과 달라진 점

| 요청                        | 이 문서                                                              |
| --------------------------- | -------------------------------------------------------------------- |
| CachyOS, RAM 4GB            | Mac + OrbStack에서 측정. 저메모리 설정은 그대로, CachyOS 절차는 위에 |
| 실습 01~07                  | 01~07 + **08 통계 · 힌트**(보충), `concept.md`, `visual.html` 추가   |
| 예측 질문                   | 질문을 먼저 두고, 실측 결과 뒤에 "예측 채점"으로 답                  |
| 실무 체크리스트             | 실습마다 끝에 + [checklist.md](checklist.md)에 모음                  |
| 인쇄 (코드 80칸, 짧은 그림) | 코드 블록 · ASCII 그림 80칸 이내, 실행 계획은 필요한 칸만            |
