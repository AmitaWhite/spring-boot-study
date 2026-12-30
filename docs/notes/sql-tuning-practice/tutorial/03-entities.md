# 튜토리얼 03. 엔티티 · 릴레이션 분석 — 키와 관계를 찾아 ERD 그리기

> [README](../README.md) · [01 데이터셋](01-datasets.md) · [02 세팅](02-setup.md) · **03 엔티티 · 릴레이션** · [04 테이블 특성](04-profile.md)

처음 보는 DB를 받으면 쿼리를 쓰기 전에 지도부터 그립니다. 테이블이 무엇을 담는지(엔티티), 테이블끼리 어떻게 이어지는지(릴레이션)를 모르면 조인 조건을 틀리고, 결과가 부풀거나 빠져도 알아채지 못해요. 이 장에서는 TPC-H 여덟 테이블과 손본 테이블 하나로 지도를 그립니다.

> **기초:** 기본 키 · 외래 키 · 조인이 낯설다면 [기초 05 데이터베이스](../../basics/05-database.md)를 먼저 보세요. 1:N 조인으로 합계가 부푸는 사고는 [MySQL 튜닝 labs/06](../../mysql-query-tuning/labs/06-know-your-table.md)에도 있습니다.

## 이 장에서 할 것

- 기본 키 · 유일 키 · 인덱스를 `information_schema`에서 찾습니다.
- 외래 키 제약이 없는 DB에서 관계를 **이름으로 추측하고, 값으로 확인**합니다.
- 관계마다 1:1 · 1:N · N:M을 숫자로 판별합니다.
- ERD를 직접 그리고 답과 맞춰 봅니다.
- 테이블마다 "한 행은 무엇인가"를 한 문장으로 씁니다.

## 먼저 예측해 보기

1. TPC-H에는 외래 키 제약이 몇 개 있을까요? (이 노트의 `01_schema.sql`을 아직 열지 말고 짐작해 보세요.)
2. `lineitem`(주문 줄)은 공급사를 어떻게 가리킬까요? `l_suppkey` 하나로 `supplier`를 가리킬까요, 다른 방법이 있을까요?
3. 고객 7만 5천 명 중 주문이 하나도 없는 고객은 몇 명쯤일까요? 0 / 수백 / 수만 중에서 골라 보세요.

## 1. 테이블과 키 보기

먼저 테이블 목록입니다.

```bash
bash docs/notes/sql-tuning-practice/lab/lab.sh q "SHOW TABLES"
```

```text
+----------------+
| Tables_in_tpch |
+----------------+
| customer       |
| legacy_stock   |
| lineitem       |
| nation         |
| orders         |
| part           |
| partsupp       |
| region         |
| supplier       |
+----------------+
```

테이블 하나를 자세히 볼 때는 `SHOW CREATE TABLE`이 가장 빠릅니다. 열 · 타입 · 키 · 문자셋이 한 번에 나와요.

```bash
bash docs/notes/sql-tuning-practice/lab/lab.sh q "SHOW CREATE TABLE orders\G"
```

```text
*************************** 1. row ***************************
       Table: orders
Create Table: CREATE TABLE `orders` (
  `o_orderkey` int NOT NULL,
  `o_orderno` varchar(12) NOT NULL,
  `o_custkey` int DEFAULT NULL,
  `o_orderstatus` char(1) NOT NULL,
  `o_totalprice` decimal(15,2) NOT NULL,
  `o_orderdate` date NOT NULL,
  `o_orderpriority` char(15) NOT NULL,
  `o_clerk` char(15) NOT NULL,
  `o_shippriority` int NOT NULL,
  `o_comment` varchar(79) NOT NULL,
  PRIMARY KEY (`o_orderkey`),
  UNIQUE KEY `uk_orders_no` (`o_orderno`),
  KEY `idx_orders_cust_date` (`o_custkey`,`o_orderdate`),
  KEY `idx_orders_date` (`o_orderdate`),
  KEY `idx_orders_status_date` (`o_orderstatus`,`o_orderdate`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
```

테이블이 많으면 하나씩 보기 힘듭니다. `information_schema`(DB가 자기 구조를 담아 두는 테이블들)에서 한 번에 모아 볼 수 있어요.

**기본 키**

```sql
SELECT table_name,
       GROUP_CONCAT(column_name ORDER BY ordinal_position) AS pk
  FROM information_schema.key_column_usage
 WHERE table_schema = 'tpch' AND constraint_name = 'PRIMARY'
 GROUP BY table_name ORDER BY table_name;
```

```text
+--------------+-------------------------+
| TABLE_NAME   | pk                      |
+--------------+-------------------------+
| customer     | c_custkey               |
| legacy_stock | ls_id                   |
| lineitem     | l_orderkey,l_linenumber |
| nation       | n_nationkey             |
| orders       | o_orderkey              |
| part         | p_partkey               |
| partsupp     | ps_partkey,ps_suppkey   |
| region       | r_regionkey             |
| supplier     | s_suppkey               |
+--------------+-------------------------+
```

기본 키가 열 두 개인 테이블이 둘 있습니다. `lineitem`은 "주문 번호 + 몇 번째 줄", `partsupp`은 "부품 + 공급사"예요. 기본 키가 여러 열이면 그 테이블은 대개 **다른 두 엔티티를 잇거나, 부모 아래에 붙은 자식**입니다.

**보조 인덱스와 유일 키**

```sql
SELECT table_name AS tbl, index_name AS idx, non_unique AS nu,
       GROUP_CONCAT(column_name ORDER BY seq_in_index) AS cols
  FROM information_schema.statistics
 WHERE table_schema = 'tpch' AND index_name <> 'PRIMARY'
 GROUP BY table_name, index_name, non_unique
 ORDER BY table_name, index_name;
```

```text
+--------------+------------------------+----+---------------------------+
| tbl          | idx                    | nu | cols                      |
+--------------+------------------------+----+---------------------------+
| customer     | idx_customer_phone     |  1 | c_phone                   |
| customer     | uk_customer_email      |  0 | c_email                   |
| legacy_stock | idx_stock_code         |  1 | ls_p_code                 |
| lineitem     | idx_lineitem_part      |  1 | l_partkey                 |
| orders       | idx_orders_cust_date   |  1 | o_custkey,o_orderdate     |
| orders       | idx_orders_date        |  1 | o_orderdate               |
| orders       | idx_orders_status_date |  1 | o_orderstatus,o_orderdate |
| orders       | uk_orders_no           |  0 | o_orderno                 |
| part         | idx_part_brand         |  1 | p_brand                   |
| part         | uk_part_code           |  0 | p_code                    |
+--------------+------------------------+----+---------------------------+
```

`nu`(`non_unique`) 가 0이면 유일 키입니다. 유일 키는 "이 값으로 한 행을 집을 수 있다"는 약속이라, 관계의 반대쪽 끝이 되기 쉬워요. 보조 인덱스는 [02 세팅의 손본 것 ⑥](02-setup.md#4-손본-것)에서 더한 것입니다.

## 2. 관계 찾기 — 이름으로 추측하고, 값으로 확인하기

**외래 키 제약부터 봅니다.**

```sql
SELECT COUNT(*) AS fk_count
  FROM information_schema.referential_constraints
 WHERE constraint_schema = 'tpch';
```

```text
+----------+
| fk_count |
+----------+
|        0 |
+----------+
```

하나도 없습니다. 이 노트가 외래 키 없이 테이블을 만들었기 때문이에요. 실무 DB도 쓰기 속도나 운영 편의 때문에 외래 키 제약을 두지 않는 경우가 흔합니다. 그럴 때는 관계를 스스로 찾아야 해요.

**① 이름으로 추측합니다.** TPC-H는 열 이름 끝에 가리키는 키의 이름을 붙입니다. `_custkey`, `_orderkey`처럼 끝나는 열을 모아 봐요.

```sql
SELECT table_name, column_name
  FROM information_schema.columns
 WHERE table_schema = 'tpch'
   AND column_name REGEXP
       '_(custkey|orderkey|partkey|suppkey|nationkey|regionkey)$'
 ORDER BY column_name, table_name;
```

```text
+------------+-------------+
| TABLE_NAME | COLUMN_NAME |
+------------+-------------+
| customer   | c_custkey   |
| customer   | c_nationkey |
| lineitem   | l_orderkey  |
| lineitem   | l_partkey   |
| lineitem   | l_suppkey   |
| nation     | n_nationkey |
| nation     | n_regionkey |
| orders     | o_custkey   |
| orders     | o_orderkey  |
| part       | p_partkey   |
| partsupp   | ps_partkey  |
| partsupp   | ps_suppkey  |
| region     | r_regionkey |
| supplier   | s_nationkey |
| supplier   | s_suppkey   |
+------------+-------------+
```

자기 테이블의 기본 키(`c_custkey` 등)를 빼면 남는 열이 "다른 테이블을 가리키는 후보"입니다. `o_custkey → customer`, `c_nationkey → nation`처럼 짝을 지을 수 있어요.

**② 값으로 확인합니다.** 이름이 같아도 정말 이어져 있는지는 값을 봐야 압니다. 가리키는 값이 저쪽에 없는 행, 즉 **고아 행**을 셉니다. 아래는 그중 하나예요.

```sql
-- 주문이 가리키는 고객이 customer에 다 있나
SELECT COUNT(*) AS orphans
  FROM orders o LEFT JOIN customer c ON c.c_custkey = o.o_custkey
 WHERE o.o_custkey IS NOT NULL AND c.c_custkey IS NULL;
```

`LEFT JOIN`은 왼쪽 행을 모두 남기고, 오른쪽에 짝이 없으면 오른쪽 열을 NULL로 채웁니다. 그래서 `c.c_custkey IS NULL`인 행이 고아예요. `o_custkey IS NOT NULL`은 비회원 주문(손본 것 ②)을 빼려고 넣었습니다.

관계 일곱 개를 한 번에 세는 파일이 있어요. 이 맥에서 약 19초 걸렸습니다.

```bash
bash docs/notes/sql-tuning-practice/lab/lab.sh run 03_orphans
```

```text
+---------------------+---------+
| rel                 | orphans |
+---------------------+---------+
| orders→customer     |       0 |
| lineitem→orders     |       0 |
| lineitem→partsupp   |       0 |
| partsupp→part       |       0 |
| partsupp→supplier   |       0 |
| customer→nation     |       0 |
| legacy_stock→part   |       0 |
+---------------------+---------+
```

모두 0이에요. 생성기가 만든 데이터라 깨끗합니다. 실무 DB에서는 여기서 0이 아닌 숫자가 자주 나와요. 지워진 고객의 주문, 이관하다 빠진 행 같은 것들입니다. 그런 행은 `INNER JOIN`을 하면 오류 없이 결과에서 빠지니, 숫자가 0이 아니면 "왜 있나"부터 확인해야 합니다.

**`lineitem → partsupp`은 열 두 개로 이어집니다.** 위 파일에서 이 줄의 조인 조건은 이렇습니다.

```sql
ON ps.ps_partkey = l.l_partkey AND ps.ps_suppkey = l.l_suppkey
```

주문 줄은 "어떤 부품을 어느 공급사에서" 샀는지를 담아요. 그 쌍이 `partsupp`(공급사가 부품을 얼마에 대는지)의 기본 키와 똑같습니다. 그래서 `l_suppkey`만 떼어 `supplier`에 바로 붙일 수도 있지만, 공급 단가(`ps_supplycost`)가 필요하면 두 열로 `partsupp`에 붙여야 해요.

**손본 테이블도 같은 방법으로 봅니다.** `legacy_stock.ls_p_code`는 이름에 `key`가 없지만, `part.p_code`와 값이 같은 형식(`P0000001`)입니다. 이름 규칙이 안 맞을 때는 **값의 모양**(길이 · 앞글자 · 자릿수)이 단서예요. 이 둘은 문자셋이 달라서(utf8mb3 대 utf8mb4) 조인할 때 문제가 생기는데, 그건 2부 패턴 3에서 다룹니다.

## 3. 관계의 종류 — 1:1인가, 1:N인가, N:M인가

관계가 있다는 것만으로는 부족합니다. "부모 한 행에 자식이 몇 개 붙나"를 알아야 조인 결과의 행 수를 짐작할 수 있어요.

```sql
-- 고객 1명에 주문이 몇 개 붙나 (주문 없는 고객은 0)
SELECT MIN(n), ROUND(AVG(n), 1), MAX(n), SUM(n = 0) AS zero_parents
  FROM (SELECT c.c_custkey, COUNT(o.o_orderkey) AS n
          FROM customer c LEFT JOIN orders o ON o.o_custkey = c.c_custkey
         GROUP BY c.c_custkey) t;
```

`COUNT(o.o_orderkey)`는 NULL을 세지 않아서, 주문이 없는 고객은 0이 됩니다. `COUNT(*)`로 쓰면 LEFT JOIN이 남긴 빈 행까지 세어 1이 돼요. 실제로 바꿔 돌려 보니 0인 고객이 25,002명에서 0명이 되고, 그 25,002명이 모두 1로 나왔습니다. 작지만 자주 하는 실수입니다.

관계 일곱 개를 한 번에 봅니다(약 5초).

```bash
bash docs/notes/sql-tuning-practice/lab/lab.sh run 03_cardinality
```

```text
+-------------------------------------+------+--------+------+--------------+
| what                                | mn   | avg_n  | mx   | zero_parents |
+-------------------------------------+------+--------+------+--------------+
| 고객 1명의 주문                     |    0 |    9.7 |   41 |        25002 |
| 주문 1건의 주문 줄                  |    1 |    4.0 |    7 |            0 |
| 부품 1개의 공급사                   |    4 |    4.0 |    4 |            0 |
| 공급사 1곳의 부품                   |   80 |   80.0 |   80 |            0 |
| 나라 1곳의 고객                     | 2926 | 3000.0 | 3088 |            0 |
| 지역 1곳의 나라                     |    5 |    5.0 |    5 |            0 |
| 부품 1개의 레거시 재고 행           |    0 |    0.6 |    1 |        40000 |
+-------------------------------------+------+--------+------+--------------+
```

읽는 법은 이렇습니다.

| 관계                     | 숫자                                      | 종류                           |
| ------------------------ | ----------------------------------------- | ------------------------------ |
| 고객 → 주문              | 0 ~ 41개, 주문 없는 고객 25,002명         | 1:N (0개도 됨)                 |
| 주문 → 주문 줄           | 1 ~ 7개, 없는 주문 0                      | 1:N (1개 이상)                 |
| 부품 ↔ 공급사            | 부품마다 공급사 4곳, 공급사마다 부품 80개 | **N:M**, `partsupp`가 잇습니다 |
| 나라 → 고객, 지역 → 나라 | 고르게 붙음                               | 1:N                            |
| 부품 → 레거시 재고       | 0 또는 1개                                | 1:0..1 (있을 수도, 없을 수도)  |

**주문 없는 고객 25,002명**은 비회원 주문을 만들어서 생긴 숫자가 아닙니다. TPC-H는 원래 고객 번호가 3의 배수인 고객에게 주문을 만들지 않아서, 원본에서도 고객 3명 중 1명은 주문이 없어요. "주문 없는 고객 찾기"는 2부 패턴 6에서 이 고객들로 합니다.

**N:M은 가운데 테이블로 풉니다.** 부품과 공급사는 서로 여러 개씩 이어지니, 둘 사이에 `partsupp`을 두고 1:N 두 개로 나눴어요. 이런 테이블을 연결 테이블(junction table)이라고 부릅니다. 기본 키가 양쪽 키 두 열인 것이 특징이에요.

## 4. ERD 그리기

여기까지 찾은 것으로 ERD(엔티티 관계도)를 그려 봅니다. 종이에 상자 아홉 개를 그리고, 1:N이면 N 쪽에 갈래(까마귀 발)를 그리면 돼요. 다 그린 뒤 답을 펼칩니다.

<details><summary>답 — TPC-H + 손본 테이블 ERD</summary>

GitHub에서는 아래 코드가 그림으로 보입니다. `||`는 "정확히 하나", `o{`는 "0개 이상", `|{`는 "1개 이상", `o|`는 "0 또는 1"이에요.

```mermaid
erDiagram
    region   ||--|{ nation       : "r_regionkey = n_regionkey"
    nation   ||--|{ customer     : "n_nationkey = c_nationkey"
    nation   ||--|{ supplier     : "n_nationkey = s_nationkey"
    customer |o--o{ orders       : "c_custkey = o_custkey (비회원은 NULL)"
    orders   ||--|{ lineitem     : "o_orderkey = l_orderkey"
    part     ||--|{ partsupp     : "p_partkey = ps_partkey"
    supplier ||--|{ partsupp     : "s_suppkey = ps_suppkey"
    partsupp ||--o{ lineitem     : "partkey와 suppkey 두 열로"
    part     ||--o| legacy_stock : "p_code = ls_p_code (문자셋 다름)"
```

그릴 때 자주 틀리는 곳이 세 군데 있습니다.

- `lineitem`을 `part`와 `supplier`에 따로 잇는 것. 틀린 것은 아니지만, 실제 키는 `partsupp`의 두 열 쌍입니다.
- `nation`이 고객과 공급사 **양쪽**에 이어진 것을 놓치는 것. "고객과 같은 나라의 공급사" 같은 질문은 이 두 길을 함께 씁니다.
- 고객 → 주문을 "1개 이상"으로 그리는 것. 주문 없는 고객이 있으니 "0개 이상"이에요. 주문 쪽에서도 비회원 주문은 고객이 없으니, 고객 쪽 끝도 "0 또는 1"입니다.

</details>

## 5. 한 행은 무엇인가

마지막으로 테이블마다 "이 테이블의 한 행은 ___ 하나다"를 써 봅니다. 이것을 **그레인**(grain, 행의 단위)이라고 해요. 그레인이 다른 테이블을 조인하면 행 수가 바뀌고, 그 위에서 `SUM`을 하면 합계가 부풉니다.

빈칸을 먼저 채워 보세요.

| 테이블         | 한 행은 |
| -------------- | ------- |
| `orders`       |         |
| `lineitem`     |         |
| `partsupp`     |         |
| `legacy_stock` |         |

<details><summary>답</summary>

| 테이블         | 한 행은                                                    |
| -------------- | ---------------------------------------------------------- |
| `orders`       | 주문 한 건                                                 |
| `lineitem`     | 주문 한 건 안의 줄 하나(부품 하나를 어느 공급사에서 몇 개) |
| `partsupp`     | 공급사 한 곳이 부품 하나를 대는 조건(재고 · 단가)          |
| `legacy_stock` | 부품 하나의 예전 시스템 재고 기록                          |

그래서 `orders`와 `lineitem`을 조인한 뒤 `o_totalprice`를 `SUM`하면, 주문 한 건의 금액이 그 주문의 줄 수(평균 4)만큼 여러 번 더해집니다. 이 사고를 직접 재 보는 것은 [04 테이블 특성](04-profile.md)에서 해요.

</details>

<details><summary>"먼저 예측해 보기" 답</summary>

1. **0개**입니다. 이 노트의 `01_schema.sql`은 기본 키만 만들었어요. TPC-H 명세에는 키 관계가 정의돼 있지만, 제약을 실제로 만들지는 DB마다 고릅니다.
2. **(`l_partkey`, `l_suppkey`) 두 열로 `partsupp`을 가리킵니다.** `l_suppkey`만으로 `supplier`에 붙일 수도 있어요.
3. **수만 명(25,002명)**입니다. TPC-H는 고객 번호가 3의 배수인 고객에게 주문을 만들지 않습니다.

</details>

## 할 수 있다

- [ ] `information_schema`로 기본 키 · 유일 키 · 보조 인덱스를 한 번에 뽑을 수 있다.
- [ ] 외래 키 제약이 없는 DB에서 이름으로 관계를 추측하고, 고아 행 수로 확인할 수 있다.
- [ ] `LEFT JOIN … GROUP BY`로 부모 한 행에 붙는 자식 수(최소 · 평균 · 최대 · 0개)를 셀 수 있고, `COUNT(*)`와 `COUNT(열)`의 차이를 말할 수 있다.
- [ ] TPC-H ERD를 보지 않고 그리고, N:M을 잇는 테이블을 짚을 수 있다.
- [ ] 테이블마다 한 행이 무엇인지 한 문장으로 쓸 수 있다.

## 다음

[04 테이블 특성 분석](04-profile.md)에서 크기 · 분포 · NULL · 타입을 보고, 그레인이 다른 조인으로 합계가 부푸는 것을 직접 잽니다.
