# 06. 처음 보는 테이블 파악하기

> SQL 파일: [`sql/06_know_your_table.sql`](../sql/06_know_your_table.sql)
>
> 튜닝 이전에 **결과가 맞는지**부터다. 처음 보는 테이블로 쿼리를 짤 때 가장 흔한 사고는 느린 쿼리가 아니다.
> **에러 없이 틀린 합계**다. 그 사고를 재현하고, 막는 순서를 정리한다.

## 이 실습에서 볼 것

```text
① SHOW CREATE TABLE   PK · 인덱스 · 타입 · NULL 여부
② 대략 크기            통계 추정치로 먼저 (COUNT(*)는 나중에)
③ 샘플                 실제 값 모양
④ 코드값 분포          상태·구분 컬럼에 어떤 값이 몇 개씩
⑤ 조인 키 중복         1:1인가 1:N인가   ← 사고는 여기서 난다
⑥ 날짜 범위            언제부터 언제까지, 월별로 얼마나
```

## 먼저 예측해 보기

| #   | 질문                                                                            |
| --- | ------------------------------------------------------------------------------- |
| Q1  | `customer_address`의 "한 행"은 고객 한 명일까?                                  |
| Q2  | `information_schema.tables`의 `table_rows`는 `COUNT(*)`와 정확히 같을까?        |
| Q3  | 12월 매출 합계에 고객 주소를 조인해 붙이면 합계가 달라질까? 달라진다면 몇 배쯤? |
| Q4  | 50만 건 테이블의 상태 분포를 전체로 볼 때와 한 달로 좁혀 볼 때 시간 차이는?     |

```bash
./mysql.sh < sql/06_know_your_table.sql
```

---

## ① 구조 — "한 행은 무엇인가"

```text
SHOW CREATE TABLE customer_address;

CREATE TABLE `customer_address` (
  `address_id` int NOT NULL AUTO_INCREMENT,
  `customer_id` int NOT NULL,
  `is_default` tinyint NOT NULL,
  `address` varchar(200) NOT NULL,
  PRIMARY KEY (`address_id`),
  KEY `idx_address_customer` (`customer_id`)
) ENGINE=InnoDB ...
```

읽는 순서:

1. **PRIMARY KEY가 무엇인가** → `address_id`. 한 행은 **주소 하나**다. 고객 하나가 아니다.
2. **조인할 컬럼에 UNIQUE가 있나** → `customer_id`는 그냥 `KEY`다. 같은 고객이 여러 행일 수 있다.
3. `SHOW INDEX`의 `Non_unique = 1`도 같은 뜻이다.

> FK가 선언돼 있지 않은 DB도 많다(이 실습 스키마도 일부러 FK가 없다). 그러면 관계는 **이름과 데이터로 추측**해야 한다. 그래서 ⑤가 필요하다.

## ② 크기 — 추정치부터

```text
TABLE_NAME        TABLE_ROWS  data_mb
customer               20091      2.5
customer_address       40109      2.5
orders                498023     36.6
product                 2000      0.1

SELECT COUNT(*) FROM orders;   → 500000  (0.09초)
```

- `table_rows`는 통계에서 나온 **추정치**다. orders는 실제 500,000건인데 498,023으로 나왔다. 조회할 때마다 조금씩 달라진다.
- 즉시 나오고 테이블을 읽지 않는다. 처음 보는 큰 테이블은 **이걸로 자릿수부터** 본다.
- `COUNT(*)`는 인덱스 하나를 통째로 읽는다. 수억 건이면 운영 DB에 부담이다.

## ③ 샘플과 ④ 분포

```text
SELECT * FROM customer_address ORDER BY address_id LIMIT 6;
address_id  customer_id  is_default  address
         1            1           1  주소-1-1
         2            2           1  주소-2-1
         3            3           1  주소-3-1
         4            3           0  주소-3-2    ← 고객 3이 두 번
         5            4           1  주소-4-1
         6            4           0  주소-4-2

SELECT is_default, COUNT(*) ... GROUP BY is_default;
is_default  COUNT(*)
         1     20000     ← 고객 수와 같다 → "고객당 기본 주소 1개"?
         0     20047
```

샘플 6줄만 봐도 1:N이 보인다. `is_default = 1`이 고객 수(20,000)와 정확히 같다는 것도 단서다.

## ⑤ 조인 키 중복 — 1:1인가 1:N인가

```sql
-- 키 하나에 몇 행씩 붙어 있나
SELECT per_customer, COUNT(*) AS customers
FROM (SELECT customer_id, COUNT(*) AS per_customer
      FROM customer_address GROUP BY customer_id) x
GROUP BY per_customer;
```

```text
per_customer  customers
           1       6613
           2       6727
           3       6660
```

한 줄 요약 버전:

```text
                          row_cnt  key_cnt
전체                        40047    20000   ← 다르다 = 1:N
WHERE is_default = 1        20000    20000   ← 같다   = 1:1
```

**`COUNT(*)`와 `COUNT(DISTINCT 조인키)`가 다르면 1:N이다.** 조인하기 전에 이 쿼리 하나를 돌리는 습관이 사고를 막는다.

## 사고 재현 — 1:N 조인으로 SUM이 부푼다

요청: "12월 매출 합계와 주문 건수. 고객 주소도 같이 보고 싶다."

```text
                                         건수       매출 합계
──────────────────────────────────────  ───────  ──────────────
기준: orders만                          13,733   1,384,932,800
주소를 조인                             27,451   2,771,839,700  ← 2.0배
```

```text
주문 1건 (고객 3, 50,000원)
     │ JOIN customer_address ON customer_id
     ▼
┌────────────────┬──────────┐
│ 주문 · 50,000  │ 주소-3-1 │
│ 주문 · 50,000  │ 주소-3-2 │  ← 같은 주문이 주소 수만큼 복제
└────────────────┴──────────┘
SUM = 100,000  (두 배)
```

에러도 경고도 없다. 결과는 그럴듯한 숫자다. 고객당 주소가 평균 2개라서 거의 정확히 2배가 됐다.

### 알아채는 법

```text
SELECT COUNT(*) AS joined_rows, COUNT(DISTINCT o.order_id) AS orders ...
joined_rows  orders
      27451   13733     ← 다르면 어딘가에서 행이 복제됐다
```

**조인 후 `COUNT(*)`와 `COUNT(DISTINCT 기준 테이블의 PK)`를 나란히 본다.**

### 고침

| 방법                                               | 건수    | 매출 합계         |
| -------------------------------------------------- | ------- | ----------------- |
| ① 조인을 1:1로 만드는 조건: `AND a.is_default = 1` | 13,733  | 1,384,932,800 ✓   |
| ② 양쪽을 같은 단위(고객 1행)로 먼저 집계한 뒤 조인 | 9,876명 | 1,384,932,800 ✓   |
| ③ 주소는 "있는지"만 필요 → `EXISTS`                | 13,733  | 1,384,932,800 ✓   |
| ✗ `SUM(DISTINCT o.amount)`로 때우기                | -       | **199,922,300** ✗ |

- ①은 업무 규칙("고객당 기본 주소는 하나")이 **데이터로 보장될 때만** 맞다. ⑤에서 `is_default = 1`의 row_cnt와 key_cnt가 같다는 것을 확인했기 때문에 쓸 수 있다.
- ②가 가장 일반적인 해법이다. "주소가 여러 개인 고객의 매출"처럼 **양쪽 정보가 다 필요한 질문**에 맞다.

```sql
SELECT COUNT(*) AS customers, SUM(t.revenue) AS revenue,
       SUM(CASE WHEN a.addr_cnt > 1 THEN t.revenue END) AS multi_addr_rev
FROM (SELECT customer_id, SUM(amount) AS revenue FROM orders
      WHERE order_date >= '2025-12-01' AND order_date < '2026-01-01'
      GROUP BY customer_id) t
JOIN (SELECT customer_id, COUNT(*) AS addr_cnt
      FROM customer_address GROUP BY customer_id) a
  ON a.customer_id = t.customer_id;
-- customers 9876, revenue 1384932800, multi_addr_rev 927608200
```

- `SUM(DISTINCT amount)`는 **금액이 같은 다른 주문까지 하나로 합친다.** 1억 9천만으로 7분의 1이 됐다. 뻥튀기를 "고쳤다"고 착각하기 쉬운 오답이다.

## ⑥ 날짜 범위와 "기간부터 좁히기"

```text
SELECT MIN(order_date), MAX(order_date) FROM orders;
→ 2023-01-01 00:02:00 / 2025-12-30 23:58:00
EXPLAIN → Select tables optimized away  (인덱스 양 끝만 보고 즉시)

월별 (최근 3개월): 2025-10 14,108 / 2025-11 13,778 / 2025-12 13,733
```

```text
상태 분포                 시간
전체 50만 건              0.32초
12월 한 달 (13,733건)     0.03초
```

- 날짜 컬럼에 인덱스가 있으면 `MIN`/`MAX`는 비용이 거의 없다. **처음 보는 테이블의 시간 범위는 이걸로** 본다.
- 분포를 보는 쿼리도 **좁은 기간부터**. 이 실습은 50만 건이라 0.3초지만, 5억 건이면 5분이다.

---

## 예측 채점

| #   | 답                                                            |
| --- | ------------------------------------------------------------- |
| Q1  | 아니다. PK가 `address_id` → 한 행 = 주소 하나. 고객당 1~3개   |
| Q2  | 아니다. 추정치(orders 498,023 vs 실제 500,000)                |
| Q3  | 달라진다. 13,733건 → 27,451행, 합계 2.0배. 에러는 나지 않는다 |
| Q4  | 0.32초 vs 0.03초. 이 규모에서도 10배                          |

## 다른 엔진에서는

- **Oracle**: `DESC 테이블`, `DBMS_METADATA.GET_DDL`, 통계는 `USER_TABLES.NUM_ROWS`(마지막 통계 수집 시점 값), `USER_TAB_COL_STATISTICS.NUM_DISTINCT`.
- **PostgreSQL**: `\d+ 테이블`, 추정 건수는 `pg_class.reltuples`, 컬럼 분포는 `pg_stats`(`n_distinct`, `most_common_vals`). 분포를 쿼리 없이 볼 수 있어 편하다.
- **Impala / Hive**: `DESCRIBE FORMATTED`, `SHOW PARTITIONS`(파티션별 행 수 · 파일 수), `SHOW TABLE STATS`, `SHOW COLUMN STATS`.
  **파티션 컬럼이 무엇인지**가 가장 중요하다. 파티션 조건 없이 조회하면 테이블 전체(수 TB일 수 있음)를 읽는다. `COMPUTE STATS`를 하지 않은 테이블은 행 수가 `-1`로 나온다.
- 1:N 뻥튀기는 **엔진과 상관없이** 똑같이 난다. SQL의 조인 의미 자체이기 때문이다. SQLD에서 배운 "카티션 곱"의 부분 버전이다.

## 실제로 쓸 때

- [ ] 처음 보는 테이블: `SHOW CREATE TABLE` → `table_rows` → 샘플 → 분포 → **조인 키 중복** → 날짜 범위
- [ ] 조인하기 전에 `COUNT(*)` vs `COUNT(DISTINCT 조인키)`
- [ ] 조인한 다음에 `COUNT(*)` vs `COUNT(DISTINCT 기준 PK)`. 다르면 합계를 믿지 않는다
- [ ] 합계가 이상할 때 `SUM(DISTINCT)`로 때우지 않는다. **먼저 집계하고 조인**한다
- [ ] 큰 테이블은 **기간 조건부터**. 운영에서는 하루 → 한 주 → 한 달로 늘려 간다
