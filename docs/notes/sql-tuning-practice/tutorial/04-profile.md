# 튜토리얼 04. 테이블 특성 분석 — 크기 · NULL · 분포 · 선택도 · 그레인 · 타입

> [README](../README.md) · [01 데이터셋](01-datasets.md) · [02 세팅](02-setup.md) · [03 엔티티 · 릴레이션](03-entities.md) · **04 테이블 특성**

03에서 지도를 그렸다면, 이 장에서는 테이블마다 **성격**을 봅니다. 얼마나 큰지, 빈 값이 어디 있는지, 값이 고르게 퍼졌는지 한쪽에 몰렸는지, 타입이 맞는지를 봐요. 튜닝은 대부분 이 숫자들에서 출발합니다. "이 조건은 몇 행을 남길까", "이 조인은 행을 몇 배로 불릴까"를 짐작할 수 있어야 옵티마이저(실행 방법을 고르는 MySQL 안의 부품)가 고른 계획이 맞는지도 판단할 수 있어요.

> **기초:** 인덱스 · 선택도 · `EXPLAIN`은 [MySQL 튜닝 노트](../../mysql-query-tuning/README.md)에서 자세히 다룹니다. 이 장은 그 숫자를 **이 데이터에서** 직접 뽑아 보는 연습이에요.

## 이 장에서 할 것

- 테이블 크기를 실제 행 수와 추정치로 나눠 봅니다.
- NULL이 들어갈 수 있는 열을 찾고, 얼마나 들어 있는지 셉니다.
- 값의 분포와 치우침, 열끼리 함께 움직이는 관계를 봅니다.
- 열마다 선택도를 재고, 옵티마이저의 추정과 실제를 비교합니다.
- 그레인이 다른 테이블을 조인해 합계가 부푸는 것을 직접 잽니다.
- 타입과 문자셋이 어긋난 곳을 찾습니다.
- 마지막에 테이블 프로필 한 장을 채웁니다.

## 먼저 예측해 보기

1. 주문 상태(`o_orderstatus`)는 F · O · P 세 가지입니다. P(처리 중)는 전체 주문의 몇 %일까요? 33% / 10% / 3% 중에서 골라 보세요.
2. 1998년 7월 이후 주문의 금액 합계를 구할 때, `orders`만 쓰지 않고 `lineitem`과 조인한 뒤 `SUM(o_totalprice)`를 하면 합계는 몇 배가 될까요? 주문 한 건에 줄은 평균 4개입니다.
3. 옵티마이저는 `o_orderstatus = 'P'`인 행이 몇 개라고 추정할까요? 실제(19,336)보다 많을까요, 적을까요?

## 1. 크기 — 실제 행 수와 추정치

```bash
bash docs/notes/sql-tuning-practice/lab/lab.sh q "
SELECT table_name, table_rows AS est_rows,
       ROUND(data_length/1024/1024) AS data_mb,
       ROUND(index_length/1024/1024) AS index_mb,
       ROUND(avg_row_length) AS avg_row_b
  FROM information_schema.tables
 WHERE table_schema = 'tpch' ORDER BY data_length DESC"
```

```text
+--------------+----------+---------+----------+-----------+
| TABLE_NAME   | est_rows | data_mb | index_mb | avg_row_b |
+--------------+----------+---------+----------+-----------+
| lineitem     |  2899642 |     434 |       59 |       156 |
| orders       |   744112 |     121 |       55 |       169 |
| partsupp     |   354896 |     100 |        0 |       294 |
| part         |    99122 |      20 |        5 |       206 |
| customer     |    74548 |      19 |        6 |       260 |
| legacy_stock |    60282 |       3 |        2 |        43 |
| supplier     |     4841 |       2 |        0 |       328 |
| nation       |       25 |       0 |        0 |       655 |
| region       |        5 |       0 |        0 |      3276 |
+--------------+----------+---------+----------+-----------+
```

`table_rows`는 **추정치**입니다. InnoDB가 페이지 몇 개를 표본으로 읽어 짐작한 값이라, 실제 행 수(`lab.sh counts`)와 다릅니다.

```bash
bash docs/notes/sql-tuning-practice/lab/lab.sh counts
```

```text
+--------------+---------+
| t            | n       |
+--------------+---------+
| region       |       5 |
| nation       |      25 |
| supplier     |    5000 |
| customer     |   75000 |
| part         |  100000 |
| partsupp     |  400000 |
| orders       |  750000 |
| lineitem     | 2999671 |
| legacy_stock |   60000 |
+--------------+---------+
```

`partsupp`는 추정이 실제보다 11% 적고, `lineitem`은 3% 적어요. 이 정도 차이는 흔합니다. 크기를 대략 볼 때는 `table_rows`로 충분하지만, 문서나 보고에 쓸 숫자는 `COUNT(*)`로 셉니다. 같은 데이터를 다시 넣었을 때 추정치가 바뀐 것은 [02 세팅 5절](02-setup.md#5-넣은-뒤-확인)에서 봤어요.

`avg_row_b`(행 평균 바이트)도 봐 둡니다. `nation` · `region`처럼 행이 아주 적으면 페이지 하나(16KB)를 행 수로 나눈 값이 나와서 크게 보입니다. 의미 있는 숫자는 큰 테이블 쪽이에요. `lineitem` 한 행이 약 156바이트라는 것은 "300만 행을 다 읽으면 434MB를 훑는다"는 뜻입니다.

## 2. NULL — 비어 있을 수 있는 열

```sql
SELECT table_name, column_name
  FROM information_schema.columns
 WHERE table_schema = 'tpch' AND is_nullable = 'YES';
```

```text
+------------+-------------+
| TABLE_NAME | COLUMN_NAME |
+------------+-------------+
| nation     | n_comment   |
| orders     | o_custkey   |
| region     | r_comment   |
+------------+-------------+
```

설명 열 둘을 빼면 `o_custkey` 하나입니다. 실제로 얼마나 비어 있는지 셉니다.

```sql
SELECT COUNT(*) AS total, SUM(o_custkey IS NULL) AS null_cust,
       ROUND(100 * SUM(o_custkey IS NULL) / COUNT(*), 2) AS pct
  FROM orders;
```

```text
+--------+-----------+------+
| total  | null_cust | pct  |
+--------+-----------+------+
| 750000 |     22172 | 2.96 |
+--------+-----------+------+
```

비회원 주문 22,172건(약 3%)입니다([손본 것 ②](02-setup.md#4-손본-것)). 비율은 작지만, NULL이 하나라도 있으면 바뀌는 쿼리가 있어요. 대표가 `NOT IN`입니다. 서브쿼리 결과에 NULL이 섞이면 `NOT IN`은 한 행도 돌려주지 않아요. 2부 패턴 6에서 이 22,172건 때문에 결과가 0행이 되는 것을 직접 봅니다.

`is_nullable`은 "넣을 수 있다"만 알려 줍니다. NULL이 될 수 있는 열을 찾으면 **실제로 몇 개인지 꼭 세어 보세요.** 0개여도 제약이 없으면 언젠가 들어옵니다.

## 3. 분포 — 고르게 퍼졌나, 몰렸나

**값 종류가 적은 열은 하나씩 셉니다.**

```sql
SELECT o_orderstatus, COUNT(*) AS n,
       ROUND(100 * COUNT(*) / SUM(COUNT(*)) OVER (), 1) AS pct
  FROM orders GROUP BY o_orderstatus ORDER BY n DESC;
```

`SUM(COUNT(*)) OVER ()`는 그룹별 건수를 전부 더한 값, 즉 전체 행 수입니다. 그래서 `pct`는 전체에서 차지하는 비율이에요.

```text
+---------------+--------+------+
| o_orderstatus | n      | pct  |
+---------------+--------+------+
| O             | 365884 | 48.8 |
| F             | 364780 | 48.6 |
| P             |  19336 |  2.6 |
+---------------+--------+------+
```

같은 방법으로 우선순위(`o_orderpriority`)와 고객 업종(`c_mktsegment`)을 보면 다섯 값이 각각 약 20%로 고르게 나뉩니다. 숫자만 옮겨 둡니다.

| 열                | 값                                                        | 비율              |
| ----------------- | --------------------------------------------------------- | ----------------- |
| `o_orderpriority` | 1-URGENT · 2-HIGH · 3-MEDIUM · 4-NOT SPECIFIED · 5-LOW    | 각각 19.9 ~ 20.1% |
| `c_mktsegment`    | HOUSEHOLD · BUILDING · FURNITURE · MACHINERY · AUTOMOBILE | 각각 19.8 ~ 20.3% |

상태는 **치우쳐 있고**(P가 2.6%), 우선순위와 업종은 **고릅니다**. 같은 "값 종류가 적은 열"이라도 이 차이가 중요해요. `WHERE o_orderstatus = 'P'`는 2.6%만 남기니 인덱스가 도움이 되지만, `= 'F'`는 절반을 남기니 인덱스로 하나씩 찾아가는 것보다 통째로 읽는 편이 나을 수 있습니다.

**날짜는 범위와 해마다의 양을 봅니다.**

```sql
SELECT YEAR(o_orderdate) AS y, COUNT(*) AS n,
       MIN(o_orderdate) AS first_d, MAX(o_orderdate) AS last_d
  FROM orders GROUP BY y ORDER BY y;
```

```text
+------+--------+------------+------------+
| y    | n      | first_d    | last_d     |
+------+--------+------------+------------+
| 1992 | 113692 | 1992-01-01 | 1992-12-31 |
| 1993 | 112985 | 1993-01-01 | 1993-12-31 |
| 1994 | 113997 | 1994-01-01 | 1994-12-31 |
| 1995 | 114234 | 1995-01-01 | 1995-12-31 |
| 1996 | 114407 | 1996-01-01 | 1996-12-31 |
| 1997 | 113451 | 1997-01-01 | 1997-12-31 |
| 1998 |  67234 | 1998-01-01 | 1998-08-02 |
+------+--------+------------+------------+
```

해마다 약 11만 건으로 고르고, 1998년은 8월 2일에서 끝나요. "최근 한 달" 같은 조건을 쓸 때 기준일을 `CURDATE()`로 두면 이 데이터에서는 0행이 나옵니다. 연습에서는 데이터의 마지막 날짜를 기준으로 삼아요.

**열끼리 함께 움직이는지도 봅니다.** 상태별 날짜 범위를 보면 상태와 날짜가 강하게 묶여 있습니다.

```sql
SELECT o_orderstatus, MIN(o_orderdate) AS first_d,
       MAX(o_orderdate) AS last_d, COUNT(*) AS n
  FROM orders GROUP BY o_orderstatus ORDER BY first_d;
```

```text
+---------------+------------+------------+--------+
| o_orderstatus | first_d    | last_d     | n      |
+---------------+------------+------------+--------+
| F             | 1992-01-01 | 1995-06-13 | 364780 |
| O             | 1995-02-17 | 1998-08-02 | 365884 |
| P             | 1995-02-17 | 1995-06-16 |  19336 |
+---------------+------------+------------+--------+
```

P는 1995년 2 ~ 6월에만 있어요. 그래서 `o_orderstatus = 'P' AND o_orderdate >= '1997-01-01'`은 0행입니다. 옵티마이저가 이것을 알아챌까요? 두 열을 함께 담은 인덱스 `idx_orders_status_date`를 쓰지 못하게 하고 계획을 봅니다.

```sql
EXPLAIN SELECT * FROM orders IGNORE INDEX (idx_orders_status_date)
 WHERE o_orderstatus = 'P' AND o_orderdate >= '1997-01-01'\G
```

끝의 `\G`는 결과를 세로로 한 칸씩 보여 줍니다. `EXPLAIN`처럼 열이 많은 결과를 볼 때 편해요.

```text
*************************** 1. row ***************************
           id: 1
  select_type: SIMPLE
        table: orders
   partitions: NULL
         type: ALL
possible_keys: idx_orders_date
          key: NULL
      key_len: NULL
          ref: NULL
         rows: 744112
     filtered: 24.08
        Extra: Using where
```

`rows × filtered`가 남을 행의 추정이에요. 744,112 × 24.08%로 약 18만 행이 남는다고 봤는데, 실제는 0행입니다. 옵티마이저는 열마다 따로 통계를 보고, 두 열이 함께 움직인다는 것은 모릅니다. 두 열을 함께 담은 인덱스가 있으면 사정이 달라요. `IGNORE INDEX`를 빼고 `EXPLAIN`을 다시 보면 그 인덱스로 범위를 직접 세어 보고 `rows`를 1로 추정합니다. 함께 움직이는 열이 있으면 추정이 크게 빗나갈 수 있고, 복합 인덱스가 그 빈틈을 메우기도 한다는 것을 기억해 두세요.

**고객 한 명의 주문 수를 구간으로 나누면 치우침이 보입니다.**

```sql
SELECT bucket, COUNT(*) AS customers
  FROM (SELECT CASE WHEN n = 0 THEN '0' WHEN n <= 5 THEN '1-5'
                    WHEN n <= 10 THEN '6-10' WHEN n <= 20 THEN '11-20'
                    WHEN n <= 30 THEN '21-30' ELSE '31+' END AS bucket,
               n
          FROM (SELECT c.c_custkey, COUNT(o.o_orderkey) AS n
                  FROM customer c
                  LEFT JOIN orders o ON o.o_custkey = c.c_custkey
                 GROUP BY c.c_custkey) t) u
 GROUP BY bucket ORDER BY MIN(n);
```

```text
+--------+-----------+
| bucket | customers |
+--------+-----------+
| 0      |     25002 |
| 1-5    |      2043 |
| 6-10   |     13848 |
| 11-20  |     24365 |
| 21-30  |      9478 |
| 31+    |       264 |
+--------+-----------+
```

주문이 없는 고객 25,002명이 한 덩어리로 있고, 나머지는 11 ~ 20건에 가장 많이 몰려요. 평균(9.7건)만 보면 이 모양이 보이지 않습니다. 평균 아래에 0건 고객이 3분의 1이나 깔려 있기 때문이에요. 평균만 믿지 말고 **구간을 나눠 보는 습관**이 필요합니다.

**키 값이 촘촘한지도 확인합니다.**

```sql
SELECT MIN(o_orderkey) AS mn, MAX(o_orderkey) AS mx, COUNT(*) AS n FROM orders;
```

```text
+------+---------+--------+
| mn   | mx      | n      |
+------+---------+--------+
|    1 | 3000000 | 750000 |
+------+---------+--------+
```

주문 번호는 1부터 300만까지인데 행은 75만 개입니다. 처음 열두 개가 `1,2,3,4,5,6,7,32,33,34,35,36`이에요. TPC-H는 주문 번호를 8개 묶음마다 앞 7개만 쓰고, 그 뒤로 큰 간격을 둡니다. 그래서 "번호 1000번부터 1100번까지가 100건"이라고 가정한 페이징은 틀립니다. 2부 패턴 10에서 다시 만나요.

## 4. 선택도 — 조건 하나가 얼마나 걸러 내나

**선택도**는 여기서 "값 종류 수 ÷ 전체 행 수"로 씁니다. 1에 가까울수록 값마다 행이 적어서, 그 열로 찾으면 금방 좁혀져요.

```bash
bash docs/notes/sql-tuning-practice/lab/lab.sh run 04_selectivity
```

```text
+-----------------+------------+--------+
| col             | distinct_n | ratio  |
+-----------------+------------+--------+
| o_orderstatus   |          3 | 0.0000 |
| o_orderpriority |          5 | 0.0000 |
| o_clerk         |       1000 | 0.0013 |
| o_orderdate     |       2406 | 0.0032 |
| o_custkey       |      49998 | 0.0667 |
| o_orderno       |     750000 | 1.0000 |
+-----------------+------------+--------+
```

`o_orderno`는 1이라 한 번에 한 행을 집습니다. `o_custkey`는 값 하나에 평균 약 14.6행이에요(NULL을 뺀 727,828 ÷ 49,998). 상태는 값이 3개뿐이라 선택도로는 가장 나쁘지만, 3절에서 봤듯이 **어떤 값이냐**에 따라 2.6%가 될 수도, 48%가 될 수도 있습니다. 선택도 하나로는 이 차이가 보이지 않아요.

**옵티마이저는 이 숫자를 어떻게 알고 있을까요?** 인덱스마다 통계로 들고 있습니다.

```sql
SELECT index_name, column_name, seq_in_index, cardinality
  FROM information_schema.statistics
 WHERE table_schema = 'tpch' AND table_name = 'orders'
 ORDER BY index_name, seq_in_index;
```

```text
+------------------------+---------------+--------------+-------------+
| INDEX_NAME             | COLUMN_NAME   | SEQ_IN_INDEX | CARDINALITY |
+------------------------+---------------+--------------+-------------+
| idx_orders_cust_date   | o_custkey     |            1 |       50068 |
| idx_orders_cust_date   | o_orderdate   |            2 |      710373 |
| idx_orders_date        | o_orderdate   |            1 |        2394 |
| idx_orders_status_date | o_orderstatus |            1 |           2 |
| idx_orders_status_date | o_orderdate   |            2 |         2378 |
| PRIMARY                | o_orderkey    |            1 |      744112 |
| uk_orders_no           | o_orderno     |            1 |      744112 |
+------------------------+---------------+--------------+-------------+
```

`cardinality`는 "이 열까지 묶었을 때 값 종류 수"의 **추정치**입니다. 실제 상태 값은 3개인데 2로 나와요. P가 2.6%뿐이라 표본에 잘 안 잡혔기 때문입니다. 두 번째 열의 숫자는 첫 열과 묶은 조합의 종류 수예요. `(o_custkey, o_orderdate)`는 710,373가지로 거의 행마다 다릅니다.

**실제 조건에서 추정과 실제를 비교합니다.**

```bash
bash docs/notes/sql-tuning-practice/lab/lab.sh q "
EXPLAIN ANALYZE
SELECT COUNT(*) FROM orders WHERE o_orderstatus = 'P'"
```

결과는 칸 하나에 세 줄로 나옵니다. 표 테두리를 빼고, 긴 줄은 괄호 앞에서 나눠 옮겼어요. `actual time`은 돌릴 때마다 조금씩 다릅니다.

```text
-> Aggregate: count(0)
   (cost=7369 rows=1)
   (actual time=6.71..6.71 rows=1 loops=1)
    -> Filter: (orders.o_orderstatus = 'P')
       (cost=3691 rows=36784)
       (actual time=0.309..6 rows=19336 loops=1)
        -> Covering index lookup on orders
           using idx_orders_status_date (o_orderstatus='P')
           (cost=3691 rows=36784)
           (actual time=0.297..4.19 rows=19336 loops=1)
```

`rows=36784`가 추정, `actual … rows=19336`이 실제입니다. 추정이 약 1.9배 많아요. 같은 방법으로 `'F'`를 보면 추정 372,056행, 실제 364,780행으로 거의 맞습니다. 많은 값은 잘 맞고 **드문 값일수록 빗나가기 쉽다**는 것을 기억해 두세요. 2부 패턴 13에서는 이런 추정 오차 때문에 옵티마이저가 나쁜 계획을 고르는 경우를 다룹니다.

`EXPLAIN ANALYZE`는 쿼리를 **실제로 실행**하고 단계마다 걸린 시간과 행 수를 보여 줍니다. `EXPLAIN`은 실행하지 않고 계획만 보여 줘요. 쓰기 쿼리(`UPDATE` · `DELETE`)에 `EXPLAIN ANALYZE`를 쓰면 실제로 바뀌니 주의합니다.

## 5. 그레인 — 조인하면 행이 불어납니다

03에서 테이블마다 "한 행은 무엇인가"를 적었습니다. `orders`는 주문 한 건, `lineitem`은 주문 안의 줄 하나였어요. 그레인이 다른 두 테이블을 조인하면 행이 큰 쪽 기준으로 불어납니다. 그 위에서 작은 쪽의 금액을 `SUM`하면 같은 금액을 여러 번 더하게 돼요.

1998년 7월 이후 주문의 금액 합계를 세 가지로 구해 봅니다.

```bash
bash docs/notes/sql-tuning-practice/lab/lab.sh run 04_fanout
```

```text
+-------------------------------------+--------+---------------+
| how                                 | rows_n | total         |
+-------------------------------------+--------+---------------+
| ① orders만                          |  10315 | 1512965420.73 |
| ② lineitem과 조인                   |  41504 | 7591031829.53 |
| ③ 줄 수를 먼저 세고 조인            |  10315 | 1512965420.73 |
+-------------------------------------+--------+---------------+
```

②는 행이 4.0배, 합계가 **5.0배**로 늘었습니다. 합계가 행보다 더 많이 부푼 이유는 큰 주문일수록 줄이 많아서예요. 줄 수별 평균 금액을 보면 줄이 1개인 주문은 약 3.7만, 7개인 주문은 약 25.6만입니다. 금액이 큰 주문이 더 많이 복제되니 합계가 평균 줄 수(4)보다 더 커집니다.

③은 `lineitem`을 주문 번호마다 한 행으로 먼저 줄인 뒤 조인해서, 그레인이 `orders`와 같아졌어요. 그래서 합계가 ①과 같습니다. 이렇게 **먼저 모으고 나중에 조인**하는 방법은 결과를 바로잡을 뿐 아니라 빠르게 만드는 데도 쓰여요. 2부 패턴 13에서 시간까지 잽니다.

이 실수는 오류가 나지 않아서 찾기 어렵습니다. 조인을 넣은 뒤 합계를 낼 때는 **조인 전과 후의 행 수를 한 번 비교**하는 습관을 들이세요. 다른 데이터로 같은 사고를 재현하고 알아채는 쿼리까지 정리한 것은 [MySQL 튜닝 labs/06](../../mysql-query-tuning/labs/06-know-your-table.md)에 있습니다.

## 6. 타입과 문자셋 — 같은 값인데 모양이 다른 곳

조인하거나 비교하는 열끼리 타입과 문자셋이 같은지 봅니다.

```sql
SELECT table_name, column_name, column_type, character_set_name
  FROM information_schema.columns
 WHERE table_schema = 'tpch'
   AND column_name IN ('o_orderkey', 'o_orderno', 'p_code', 'ls_p_code',
                       'c_phone');
```

```text
+--------------+-------------+-------------+--------------------+
| TABLE_NAME   | COLUMN_NAME | COLUMN_TYPE | CHARACTER_SET_NAME |
+--------------+-------------+-------------+--------------------+
| customer     | c_phone     | char(15)    | utf8mb4            |
| legacy_stock | ls_p_code   | varchar(10) | utf8mb3            |
| orders       | o_orderkey  | int         | NULL               |
| orders       | o_orderno   | varchar(12) | utf8mb4            |
| part         | p_code      | varchar(10) | utf8mb4            |
+--------------+-------------+-------------+--------------------+
```

숫자 열(`o_orderkey`)은 문자셋이 없어서 NULL로 나옵니다. 문자셋은 이렇게 **열마다** 봐야 합니다. 테이블 기본값만 보면 열 하나만 다르게 만든 경우를 놓칩니다.

이 데이터에서 눈여겨볼 곳은 세 군데입니다. 값의 예는 `lab.sh q`로 직접 꺼내 본 것이에요.

| 열                                       | 값의 예           | 문제가 되는 곳                                                                                        |
| ---------------------------------------- | ----------------- | ----------------------------------------------------------------------------------------------------- |
| `orders.o_orderno`                       | `0000000001`      | 숫자처럼 보이지만 문자열입니다. `WHERE o_orderno = 1`처럼 숫자로 비교하면 인덱스를 못 탑니다 (패턴 2) |
| `part.p_code` ↔ `legacy_stock.ls_p_code` | `P0000001`        | 값은 같아도 문자셋이 utf8mb4 ↔ utf8mb3로 달라, 조인할 때 변환이 끼어듭니다 (패턴 3)                   |
| `customer.c_phone`                       | `25-989-741-2988` | 앞 두 자리가 나라 번호입니다. `LEFT(c_phone, 2) = '25'`처럼 열을 가공하면 인덱스를 못 탑니다 (패턴 1) |

## 7. 테이블 프로필 한 장 채우기

여기까지 본 것을 한 장으로 모읍니다. 2부의 패턴을 풀 때 이 표를 옆에 두고 보면, "이 조건이 몇 행을 남길지"를 바로 짐작할 수 있어요. `orders`는 예시로 채워 두었습니다. `customer`와 `lineitem`은 직접 채워 보세요.

| 항목                  | `orders`                  | `customer` | `lineitem` |
| --------------------- | ------------------------- | ---------- | ---------- |
| 한 행은               | 주문 한 건                |            |            |
| 실제 행 수            | 750,000                   |            |            |
| 크기(데이터 · 인덱스) | 121MB · 55MB              |            |            |
| NULL이 있는 열        | `o_custkey` 22,172건 (3%) |            |            |
| 치우친 열             | `o_orderstatus` (P 2.6%)  |            |            |
| 함께 움직이는 열      | 상태 ↔ 날짜               |            |            |
| 조심할 타입           | `o_orderno` 문자열        |            |            |
| 키의 모양             | 1 ~ 300만, 8개마다 7개    |            |            |

<details><summary>답 — customer와 lineitem</summary>

| 항목                  | `customer`                                               | `lineitem`                                           |
| --------------------- | -------------------------------------------------------- | ---------------------------------------------------- |
| 한 행은               | 고객 한 명                                               | 주문 안의 줄 하나                                    |
| 실제 행 수            | 75,000                                                   | 2,999,671                                            |
| 크기(데이터 · 인덱스) | 19MB · 6MB                                               | 434MB · 59MB                                         |
| NULL이 있는 열        | 없음                                                     | 없음                                                 |
| 치우친 열             | 주문 수 (0건 고객이 1/3)                                 | 반품 표시 · 줄 상태 (N · F 조합은 19,544행으로 적음) |
| 함께 움직이는 열      | 전화번호 앞 두 자리 = `c_nationkey` + 10 (75,000명 모두) | 반품 표시 ↔ 줄 상태                                  |
| 조심할 타입           | `c_phone` 문자열(가공하면 인덱스 못 탐)                  | 없음                                                 |
| 키의 모양             | 1 ~ 75,000 빈틈 없음                                     | (주문 번호, 1 ~ 7)                                   |

`lineitem`의 반품 표시(`l_returnflag`)와 줄 상태(`l_linestatus`)는 이렇게 나옵니다.

```text
+--------------+--------------+---------+
| l_returnflag | l_linestatus | n       |
+--------------+--------------+---------+
| A            | F            |  739276 |
| N            | F            |   19544 |
| N            | O            | 1501288 |
| R            | F            |  739563 |
+--------------+--------------+---------+
```

네 가지 조합만 있고, 줄 상태 O는 반품 표시 N과만 함께 나와요. 두 열이 함께 움직입니다.

</details>

<details><summary>"먼저 예측해 보기" 답</summary>

1. **3%**에 가장 가깝습니다(실제 2.6%). F와 O가 거의 반씩 나눠 가집니다.
2. **약 5배**입니다. 행은 4.0배지만, 줄이 많은 주문이 금액도 커서 합계는 5.0배가 됐어요.
3. **많게(36,784)** 추정했습니다. 실제의 약 1.9배예요. 드문 값은 표본에 덜 잡혀 추정이 빗나가기 쉽습니다.

</details>

## 할 수 있다

- [ ] `table_rows`가 추정치라는 것을 알고, 보고할 숫자는 `COUNT(*)`로 셀 수 있다.
- [ ] NULL이 될 수 있는 열을 찾고 실제 개수를 셀 수 있다.
- [ ] `COUNT(*) … OVER ()`로 값마다의 비율을 내고, 치우친 열과 고른 열을 구분할 수 있다.
- [ ] 평균만 보지 않고 구간을 나눠 분포 모양을 볼 수 있다.
- [ ] 함께 움직이는 두 열이 추정을 빗나가게 하는 이유를 말할 수 있다.
- [ ] `EXPLAIN ANALYZE`에서 추정 행과 실제 행을 찾아 비교할 수 있다.
- [ ] 그레인이 다른 조인으로 합계가 부푸는 것을 알아채고, 먼저 모아서 조인하는 방법으로 바로잡을 수 있다.
- [ ] 조인 · 비교하는 열의 타입과 문자셋이 같은지 열 단위로 확인할 수 있다.

## 다음

1부는 여기까지입니다. 2부에서는 이 데이터로 15가지 패턴을 하나씩 풉니다. [패턴 01](../patterns/01-function-on-column.md)부터 시작하세요.
